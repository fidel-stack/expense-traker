package com.xyrospace.expensetracker.sms

import com.xyrospace.expensetracker.BuildConfig
import com.xyrospace.expensetracker.data.categorization.MerchantCategory
import com.xyrospace.expensetracker.data.categorization.MerchantCategoryResolver
import com.xyrospace.expensetracker.data.categorization.MerchantKeywords
import com.xyrospace.expensetracker.data.local.CategoryDao
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordDao
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordEntity
import com.xyrospace.expensetracker.data.local.PendingReferenceDao
import com.xyrospace.expensetracker.data.local.PendingReferenceEntity
import com.xyrospace.expensetracker.data.local.PendingReversalDao
import com.xyrospace.expensetracker.data.local.PendingReversalEntity
import com.xyrospace.expensetracker.data.local.RecipientRuleDao
import com.xyrospace.expensetracker.data.local.RecipientRuleEntity
import com.xyrospace.expensetracker.data.local.ReferenceEventTypes
import com.xyrospace.expensetracker.data.local.ReferenceTypes
import com.xyrospace.expensetracker.data.local.ReviewReason
import com.xyrospace.expensetracker.data.local.ReviewRecordIdentity
import com.xyrospace.expensetracker.data.local.TransactionDao
import com.xyrospace.expensetracker.data.local.TransactionReferenceDao
import com.xyrospace.expensetracker.data.local.TransactionRunner
import com.xyrospace.expensetracker.data.local.TransactionReferenceEntity
import com.xyrospace.expensetracker.data.local.findMatching
import com.xyrospace.expensetracker.data.local.formatReference
import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.notifications.CategoryPrompt
import com.xyrospace.expensetracker.parser.bank.BankParseResult
import com.xyrospace.expensetracker.parser.bank.BankSmsParser
import com.xyrospace.expensetracker.parser.bank.BankTransactionDraft
import com.xyrospace.expensetracker.parser.bank.MerchantIdentity
import com.xyrospace.expensetracker.parser.mpesa.MpesaParseResult
import com.xyrospace.expensetracker.parser.mpesa.MpesaParser
import com.xyrospace.expensetracker.parser.mpesa.MpesaTransactionDraft
import com.xyrospace.expensetracker.parser.ziidi.ZiidiParseResult
import com.xyrospace.expensetracker.parser.ziidi.ZiidiSmsParser
import java.util.concurrent.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns an allowlisted financial SMS into local records, for every supported source.
 *
 * This is the only place message content is read, and it is reached only after
 * [SmsMonitoringCoordinator] has confirmed monitoring is on, the permission is granted and the
 * sender matched the allowlist. Nothing here logs, stores or transmits a message body: only the
 * extracted fields are persisted.
 *
 * Three providers are handled:
 *
 *  * `MPESA` — M-Pesa's own notices, including transfers to a bank and to Ziidi;
 *  * `ZIDII` — Ziidi investment and withdrawal confirmations;
 *  * any other allowlisted sender — bank notifications.
 *
 * One economic event must produce one transaction. Two mechanisms guarantee that: the composite
 * external identity `(transaction_code, message_type)`, and [transaction_references], which keeps
 * every additional provider reference attached to the transaction that already exists. A
 * confirmation that arrives before the notification it confirms is held in [pending_references]
 * and attached when that notification arrives, so out-of-order delivery cannot duplicate money.
 */
@Singleton
class FinancialSmsProcessor @Inject constructor(
    private val parser: MpesaParser,
    private val bankParser: BankSmsParser,
    private val ziidiParser: ZiidiSmsParser,
    private val transactionDao: TransactionDao,
    private val pendingReversalDao: PendingReversalDao,
    private val reviewRecordDao: MpesaReviewRecordDao,
    private val recipientRuleDao: RecipientRuleDao,
    private val categoryDao: CategoryDao,
    private val referenceDao: TransactionReferenceDao,
    private val pendingReferenceDao: PendingReferenceDao,
    private val merchantCategoryResolver: MerchantCategoryResolver,
    private val transactionRunner: TransactionRunner,
    private val categoryPrompt: CategoryPrompt,
) : SmsMessageHandler {

    override suspend fun onEligibleMessage(message: EligibleSmsMessage) {
        when (val senderId = message.sender.senderId) {
            MPESA_SENDER_ID -> processMpesa(message)
            ZiidiSmsParser.ZIDII_SENDER_ID -> processZiidi(message)
            else -> processBank(message)
        }
    }

    /**
     * Runs [persist] atomically, then asks for a category when the transaction it added has none.
     *
     * [persist] returns the id of a new row, or null when there is nothing to ask: nothing was
     * added, or the user already said the money only moves between their own accounts. Asking
     * happens after the commit: a question must never point at a transaction that was rolled back.
     */
    private suspend fun store(persist: suspend () -> Long?) {
        val id = transactionRunner.run(persist) ?: return
        val added = transactionDao.getById(id) ?: return
        if (added.category == UNCATEGORIZED && !added.isReversed) categoryPrompt.ask(added)
    }

    // ---------------------------------------------------------------------------------------------
    // M-Pesa
    // ---------------------------------------------------------------------------------------------

    private suspend fun processMpesa(message: EligibleSmsMessage) {
        if (BuildConfig.DEBUG) SmsDiagnostics.log("Parser invoked")

        val result = parser.parse(
            body = message.readBody(),
            receivedAtMillis = message.receivedAtMillis,
            // M-Pesa quotes Kenyan time; the device's own zone must not shift the instant.
            zoneId = MpesaParser.MPESA_ZONE,
        )
        when (result) {
            is MpesaParseResult.Transaction -> {
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Parsed transaction successfully")
                // The row, its references and any pending reconciliation land together.
                store { persistDraft(result.draft, TransactionSource.MPESA) }
            }
            is MpesaParseResult.Reversal -> {
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Parsed reversal notice")
                transactionRunner.run { applyReversal(result) }
            }
            is MpesaParseResult.UnrecognizedFinancial -> {
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Unrecognized message")
                store { handleUnrecognized(result) }
            }
            MpesaParseResult.NonFinancial -> {
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Non-financial notice ignored")
            }
            is MpesaParseResult.Invalid -> {
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Unreadable notice ignored")
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Bank
    // ---------------------------------------------------------------------------------------------

    private suspend fun processBank(message: EligibleSmsMessage) {
        if (BuildConfig.DEBUG) SmsDiagnostics.log("Bank parser invoked")

        val result = bankParser.parse(
            body = message.readBody(),
            receivedAtMillis = message.receivedAtMillis,
            zoneId = MpesaParser.MPESA_ZONE,
        )
        when (result) {
            is BankParseResult.Transaction -> {
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Parsed bank transaction")
                store {
                    persistBankDraft(result.draft, TransactionSource.BANK, ReferenceTypes.BANK)
                }
            }
            is BankParseResult.MpesaTransferConfirmation -> {
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Parsed bank transfer confirmation")
                transactionRunner.run { reconcileConfirmation(result) }
            }
            is BankParseResult.UnrecognizedFinancial -> {
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Unrecognized bank message")
                transactionRunner.run {
                    recordReview(
                        code = null,
                        amountCents = result.amountCents,
                        receivedAt = result.timestampMillis,
                        reason = ReviewReason.BANK_UNRECOGNIZED_FINANCIAL,
                        source = TransactionSource.BANK,
                    )
                }
            }
            BankParseResult.NonFinancial -> {
                // The sender id is never logged: it can identify the user's bank.
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Non-financial bank notice ignored")
            }
        }
    }

    /**
     * A bank confirming an M-Pesa-to-bank transfer is evidence about a movement M-Pesa reports.
     *
     * When the M-Pesa record already exists the confirmation is attached to it and nothing is
     * created. When it does not exist yet the confirmation is held durably, because booking it as
     * its own transaction would double-count the same money.
     */
    private suspend fun reconcileConfirmation(confirmation: BankParseResult.MpesaTransferConfirmation) {
        val existing = transactionDao.findAllByCode(confirmation.mpesaReference)
            .firstOrNull { it.messageType == MessageTypes.BANK_TRANSFER }
            ?: transactionDao.findAllByCode(confirmation.mpesaReference).firstOrNull()

        if (existing != null) {
            if (existing.amount != confirmation.amountCents) {
                // The references agree but the money does not. Never merge silently and never
                // change the transaction the user can already see.
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Reference conflict; existing record kept")
                recordReview(
                    code = confirmation.mpesaReference,
                    amountCents = confirmation.amountCents,
                    receivedAt = confirmation.timestampMillis,
                    reason = ReviewReason.REFERENCE_CONFLICT,
                    source = TransactionSource.BANK,
                )
                return
            }
            // Only a real bank reference is stored. When the confirmation carries none, the
            // M-Pesa transaction already owns the code and there is nothing else to attach.
            confirmation.bankReference?.let { bankReference ->
                attachReference(
                    transactionId = existing.id,
                    type = ReferenceTypes.BANK,
                    value = bankReference,
                    eventType = ReferenceEventTypes.BANK_TRANSFER_CONFIRMATION,
                )
            }
            if (BuildConfig.DEBUG) SmsDiagnostics.log("Bank confirmation attached to existing record")
            return
        }

        pendingReferenceDao.insertIfAbsent(
            PendingReferenceEntity(
                referenceType = ReferenceTypes.MPESA,
                referenceValue = confirmation.mpesaReference,
                normalizedValue = formatReference(confirmation.mpesaReference),
                counterpartType = ReferenceTypes.BANK,
                counterpartValue = confirmation.bankReference,
                eventType = ReferenceEventTypes.BANK_TRANSFER_CONFIRMATION,
                amountCents = confirmation.amountCents,
                occurredAt = confirmation.timestampMillis,
                createdTimestamp = System.currentTimeMillis(),
            ),
        )
        if (BuildConfig.DEBUG) SmsDiagnostics.log("Bank confirmation held until its M-Pesa notice arrives")
    }

    /**
     * Persists an outgoing bank payment or a Ziidi confirmation. The bank reference, the M-Pesa
     * reference and the Ziidi code are all checked before insertion so a redelivery, or the same
     * event reported by a second provider, cannot add a row.
     */
    private suspend fun persistBankDraft(
        draft: BankTransactionDraft,
        source: TransactionSource,
        providerReferenceType: String,
    ): Long? {
        val category = resolveBankCategory(draft)
        val needsReview = draft.needsReview || category.needsReview
        val entity = TransactionEntity(
            amount = draft.amountCents,
            type = if (category.isOwnAccount) TransactionType.TRANSFER else draft.type,
            category = category.name,
            recipient = draft.recipient,
            date = draft.timestampMillis,
            source = source,
            transactionCode = draft.transactionCode,
            needsReview = needsReview,
            description = "",
            createdTimestamp = System.currentTimeMillis(),
            feeAmountCents = draft.feeCents,
            messageType = draft.messageType,
            currency = draft.currency,
            merchantKey = draft.merchantKey,
        )

        // 1. The bank's own reference, which is the strongest identity for a bank-originated row.
        draft.bankReference?.let { bankReference ->
            val existingId = referenceDao.findTransactionId(ReferenceTypes.BANK, formatReference(bankReference))
            if (existingId != null) {
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Duplicate bank reference; existing record kept")
                return null
            }
        }

        // 2. The composite message identity, which covers a redelivery of the same notice. The
        //    bank reference is still attached, so a re-sent message adds no money but keeps its
        //    supporting reference on the record that already exists.
        val sameIdentity = entity.transactionCode?.let {
            transactionDao.findByExternalIdentity(it, entity.messageType)
        }
        if (sameIdentity != null) {
            draft.bankReference?.let { bankReference ->
                attachReference(
                    transactionId = sameIdentity.id,
                    type = ReferenceTypes.BANK,
                    value = bankReference,
                    eventType = ReferenceEventTypes.BANK_OUTGOING_MPESA_PAYMENT,
                )
            }
            if (BuildConfig.DEBUG) SmsDiagnostics.log("Duplicate detected; existing record left unchanged")
            return null
        }

        // 3. A provider reference that already points at a transaction: the same event was reported
        //    by another system first, for example the Ziidi confirmation before the M-Pesa notice.
        draft.mpesaReference?.let { mpesaReference ->
            val existingId = referenceDao.findTransactionId(ReferenceTypes.MPESA, formatReference(mpesaReference))
            if (existingId != null) {
                val existing = transactionDao.getById(existingId)
                if (existing != null && existing.amount != draft.amountCents) {
                    if (BuildConfig.DEBUG) SmsDiagnostics.log("Reference conflict; existing record kept")
                    recordReview(
                        code = mpesaReference,
                        amountCents = draft.amountCents,
                        receivedAt = draft.timestampMillis,
                        reason = ReviewReason.REFERENCE_CONFLICT,
                        source = source,
                    )
                } else if (BuildConfig.DEBUG) {
                    SmsDiagnostics.log("Duplicate detected across providers; existing record kept")
                }
                return null
            }
        }

        // 4. A card notice carries no reference at all, so its merchant, currency and time to the
        //    second identify it. The surrounding database transaction keeps check and insert atomic.
        if (draft.messageType == MessageTypes.CARD_PAYMENT &&
            transactionDao.findByOccurrence(
                messageType = entity.messageType,
                merchantKey = entity.merchantKey,
                currency = entity.currency,
                date = entity.date,
            ) != null
        ) {
            if (BuildConfig.DEBUG) SmsDiagnostics.log("Duplicate card notice; existing record kept")
            return null
        }

        val id = try {
            transactionDao.insert(entity)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            // The unique indices are the real guard against simultaneous broadcasts; only swallow
            // the failure when a row genuinely exists.
            val raced = entity.transactionCode?.let {
                transactionDao.findByExternalIdentity(it, entity.messageType) != null
            } ?: false
            if (BuildConfig.DEBUG) {
                SmsDiagnostics.log(
                    if (raced) {
                        "Duplicate detected (insertion race); existing record left unchanged"
                    } else {
                        "Database insertion failed"
                    },
                )
            }
            if (raced) return null
            throw error
        }
        if (BuildConfig.DEBUG) SmsDiagnostics.log("Database insertion successful")

        draft.bankReference?.let { bankReference ->
            attachReference(
                transactionId = id,
                type = ReferenceTypes.BANK,
                value = bankReference,
                eventType = when (draft.messageType) {
                    MessageTypes.BANK_BILL_PAYMENT -> ReferenceEventTypes.BANK_BILL_PAYMENT
                    else -> ReferenceEventTypes.BANK_OUTGOING_MPESA_PAYMENT
                },
            )
        }
        draft.mpesaReference?.let { mpesaReference ->
            attachReference(
                transactionId = id,
                type = ReferenceTypes.MPESA,
                value = mpesaReference,
                eventType = ReferenceEventTypes.BANK_OUTGOING_MPESA_PAYMENT,
            )
        }
        if (draft.messageType == MessageTypes.ZIIDI_INVESTMENT ||
            draft.messageType == MessageTypes.ZIIDI_WITHDRAWAL
        ) {
            draft.transactionCode?.let { code ->
                attachReference(
                    transactionId = id,
                    type = providerReferenceType,
                    value = code,
                    eventType = ReferenceEventTypes.ZIIDI_CONFIRMATION,
                )
            }
        }

        resolveOpenReviewRecords(draft.transactionCode, id)
        return id.takeUnless { category.isOwnAccount }
    }

    // ---------------------------------------------------------------------------------------------
    // Ziidi
    // ---------------------------------------------------------------------------------------------

    private suspend fun processZiidi(message: EligibleSmsMessage) {
        if (BuildConfig.DEBUG) SmsDiagnostics.log("Ziidi parser invoked")

        val result = ziidiParser.parse(
            body = message.readBody(),
            receivedAtMillis = message.receivedAtMillis,
        )
        when (result) {
            is ZiidiParseResult.Transaction -> {
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Parsed Ziidi confirmation")
                store {
                    persistBankDraft(result.draft, TransactionSource.ZIIDI, ReferenceTypes.ZIIDI)
                }
            }
            ZiidiParseResult.NonFinancial -> {
                if (BuildConfig.DEBUG) SmsDiagnostics.log("Non-financial Ziidi notice ignored")
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // M-Pesa transactions
    // ---------------------------------------------------------------------------------------------

    private suspend fun persistDraft(draft: MpesaTransactionDraft, source: TransactionSource): Long? {
        val category = resolveCategory(draft)
        val type = if (category.isOwnAccount) TransactionType.TRANSFER else draft.type
        val entity = TransactionEntity(
            amount = draft.amountCents,
            type = type,
            category = category.name,
            recipient = draft.recipient,
            date = draft.timestampMillis,
            source = source,
            transactionCode = draft.transactionCode,
            needsReview = draft.needsReview ||
                (type == TransactionType.EXPENSE && category.name == UNCATEGORIZED),
            description = "",
            createdTimestamp = System.currentTimeMillis(),
            feeAmountCents = draft.feeCents,
            messageType = draft.messageType,
        )

        // An M-Pesa draft always carries a real ten-character code.
        val code = entity.transactionCode!!
        val existing = transactionDao.findByExternalIdentity(code, entity.messageType)
        if (existing != null) {
            // A repeat of a notice we already hold. Never touch the stored row, so a user's
            // category or type correction survives reprocessing.
            if (existing.source != source && existing.amount != entity.amount) {
                recordReview(
                    code = code,
                    amountCents = entity.amount,
                    receivedAt = entity.date,
                    reason = ReviewReason.REFERENCE_CONFLICT,
                    source = source,
                )
            } else if (BuildConfig.DEBUG) {
                SmsDiagnostics.log("Duplicate detected; existing record left unchanged")
            }
            reconcilePendingReversal(code)
            reconcilePendingReferences(code, existing.id)
            return null
        }

        // A transaction imported before message types existed (migrated from schema v1/v2) owns
        // this code outright with `message_type = ''`. The composite unique index cannot see that
        // as a collision, so without this guard re-importing the same notice after an upgrade
        // would add a second row for money the user already has on record.
        if (transactionDao.findLegacyByCode(code) != null) {
            if (BuildConfig.DEBUG) {
                SmsDiagnostics.log("Duplicate detected; pre-existing record left unchanged")
            }
            reconcilePendingReversal(code)
            return null
        }

        val id = try {
            transactionDao.insert(entity)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            val raced = transactionDao.findByExternalIdentity(code, entity.messageType) != null
            if (BuildConfig.DEBUG) {
                SmsDiagnostics.log(
                    if (raced) {
                        "Duplicate detected (insertion race); existing record left unchanged"
                    } else {
                        "Database insertion failed"
                    },
                )
            }
            if (raced) {
                reconcilePendingReversal(code)
                return null
            }
            throw error
        }
        if (BuildConfig.DEBUG) SmsDiagnostics.log("Database insertion successful")

        // An out-of-order reversal or bank confirmation may already be waiting for this record.
        reconcilePendingReversal(code, insertedId = id)
        reconcilePendingReferences(code, id)
        resolveOpenReviewRecords(code, id)
        return id.takeUnless { category.isOwnAccount }
    }

    /**
     * Attaches a confirmation that arrived before the movement it confirms.
     *
     * The confirmation is deleted only after its reference is stored, and an amount disagreement
     * produces a review record instead of a silent merge.
     */
    private suspend fun reconcilePendingReferences(code: String?, transactionId: Long) {
        if (code.isNullOrBlank()) return
        val normalized = formatReference(code)
        val pending = pendingReferenceDao.find(ReferenceTypes.MPESA, normalized) ?: return
        val transaction = transactionDao.getById(transactionId) ?: return
        if (pending.amountCents != null && pending.amountCents != transaction.amount) {
            if (BuildConfig.DEBUG) SmsDiagnostics.log("Pending confirmation conflicts; review recorded")
            recordReview(
                code = code,
                amountCents = pending.amountCents,
                receivedAt = pending.occurredAt,
                reason = ReviewReason.REFERENCE_CONFLICT,
                source = TransactionSource.BANK,
            )
            pendingReferenceDao.delete(ReferenceTypes.MPESA, normalized)
            return
        }
        pending.counterpartValue?.let { counterpart ->
            attachReference(
                transactionId = transactionId,
                type = pending.counterpartType,
                value = counterpart,
                eventType = pending.eventType,
            )
        }
        pendingReferenceDao.delete(ReferenceTypes.MPESA, normalized)
        if (BuildConfig.DEBUG) SmsDiagnostics.log("Pending confirmation reconciled")
    }

    private suspend fun attachReference(
        transactionId: Long,
        type: String,
        value: String,
        eventType: String,
    ) {
        val normalized = formatReference(value)
        if (normalized.isEmpty()) return
        referenceDao.insertIfAbsent(
            TransactionReferenceEntity(
                transactionId = transactionId,
                referenceType = type,
                referenceValue = value,
                normalizedValue = normalized,
                eventType = eventType,
                createdTimestamp = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Categorisation priority for M-Pesa records: type-specific rules first, then the user's
     * recipient rules, then built-in merchant keywords, then `Uncategorized`.
     */
    private suspend fun resolveCategory(draft: MpesaTransactionDraft): MerchantCategory {
        val typeRule = when (draft.messageType) {
            MessageTypes.AIRTIME -> AIRTIME_CATEGORY
            MessageTypes.FULIZA_FEE -> FEES_CATEGORY
            MessageTypes.FULIZA_REPAYMENT -> FULIZA_REPAYMENT_CATEGORY
            MessageTypes.WITHDRAWAL -> CASH_CATEGORY
            // Money moving to one of the user's own accounts, or into an investment, is a
            // transfer and carries its own category whatever the recipient rules say.
            MessageTypes.BANK_TRANSFER -> BANK_TRANSFER_CATEGORY
            MessageTypes.ZIIDI_INVESTMENT,
            MessageTypes.ZIIDI_WITHDRAWAL,
            -> ZIIDI_CATEGORY
            else -> null
        }
        if (typeRule != null) return decide(typeRule)

        val recipient = draft.recipient?.takeIf { it.isNotBlank() } ?: return decide(UNCATEGORIZED)

        if (draft.messageType == MessageTypes.PAYBILL_PAYMENT) {
            val service = recipient.substringBefore(ACCOUNT_SEPARATOR)
            if (service.equals(AIRTIME_SERVICE, ignoreCase = true)) return decide(AIRTIME_CATEGORY)
            // A rule for this exact account is more specific than one for the whole service.
            val rule = recipientRuleDao.findMatching(recipient) ?: recipientRuleDao.findMatching(service)
            // Only the service name is compared with keywords: the account is free text.
            return decide(
                rule?.category ?: MerchantKeywords.categoryFor(draft.messageType, service) ?: UNCATEGORIZED,
                rule,
            )
        }
        val rule = recipientRuleDao.findMatching(recipient)
        return decide(
            rule?.category ?: MerchantKeywords.categoryFor(draft.messageType, recipient) ?: UNCATEGORIZED,
            rule,
        )
    }

    private suspend fun decide(category: String, rule: RecipientRuleEntity? = null) = MerchantCategory(
        name = existingCategory(category),
        needsReview = false,
        isOwnAccount = rule?.isOwnAccount == true,
    )

    /** Bank payments use the mandatory merchant priority order, including recurrence detection. */
    private suspend fun resolveBankCategory(draft: BankTransactionDraft): MerchantCategory {
        val fixed = when (draft.messageType) {
            MessageTypes.ZIIDI_INVESTMENT,
            MessageTypes.ZIIDI_WITHDRAWAL,
            -> ZIIDI_CATEGORY
            else -> null
        }
        if (fixed != null) return MerchantCategory(existingCategory(fixed), needsReview = false)

        if (draft.merchantKey.isBlank() && draft.recipient.isNullOrBlank()) {
            return MerchantCategory(UNCATEGORIZED, needsReview = true)
        }
        return merchantCategoryResolver.resolve(
            merchantKey = draft.merchantKey.ifBlank { MerchantIdentity.normalize(draft.recipient.orEmpty()) },
            displayName = draft.recipient,
            amountCents = draft.amountCents,
            currency = draft.currency,
            occurredAtMillis = draft.timestampMillis,
            messageType = draft.messageType,
        )
    }

    /** Never references a category the user has removed; falls back to `Uncategorized`. */
    private suspend fun existingCategory(name: String): String =
        if (categoryDao.getByName(name) != null) name else UNCATEGORIZED

    // ---------------------------------------------------------------------------------------------
    // Reversals
    // ---------------------------------------------------------------------------------------------

    private suspend fun applyReversal(result: MpesaParseResult.Reversal) {
        val target = selectReversalTarget(
            transactionDao.findAllByCode(result.referencedCode).filterNot { it.isReversed },
        )
        if (target != null) {
            transactionDao.markReversed(target.id, result.timestampMillis, result.reversalCode)
            pendingReversalDao.deleteByCode(result.referencedCode)
            return
        }
        // Every record under this code is already reversed: a repeated or redelivered notice has
        // nothing left to do, and must not leave a permanent "needs review" row behind.
        if (transactionDao.findAllByCode(result.referencedCode).any { it.isReversed }) {
            pendingReversalDao.deleteByCode(result.referencedCode)
            return
        }
        // Nothing to reverse yet, or the candidates are ambiguous. Keep it durably so a later
        // import can reconcile it and so the user can see it needs attention.
        pendingReversalDao.insertIfAbsent(
            PendingReversalEntity(
                referencedCode = result.referencedCode,
                amountCents = result.amountCents,
                receivedAt = result.timestampMillis,
                createdTimestamp = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Picks the record a reversal refers to. One code can hold several events; when a payment and
     * its Fuliza fee share a code, the payment is the one being reversed.
     */
    private fun selectReversalTarget(candidates: List<TransactionEntity>): TransactionEntity? {
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates[0]
        val nonFee = candidates.filterNot { it.messageType in FEE_LIKE_MESSAGE_TYPES }
        return if (nonFee.size == 1) nonFee[0] else null
    }

    /** Called after every insert so a reversal that arrived first is applied as soon as it can be. */
    private suspend fun reconcilePendingReversal(code: String?, insertedId: Long? = null) {
        if (code.isNullOrBlank()) return
        val pending = pendingReversalDao.findByCode(code) ?: return
        val target = selectReversalTarget(
            transactionDao.findAllByCode(code).filterNot { it.isReversed },
        ) ?: return
        val chosen = if (insertedId != null && target.id != insertedId) {
            transactionDao.getById(insertedId)?.takeIf { !it.isReversed } ?: target
        } else {
            target
        }
        if (transactionDao.markReversed(chosen.id, pending.receivedAt, null) > 0) {
            pendingReversalDao.deleteByCode(code)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Unrecognized financial notices
    // ---------------------------------------------------------------------------------------------

    private suspend fun handleUnrecognized(result: MpesaParseResult.UnrecognizedFinancial): Long? {
        val code = result.transactionCode
        val type = result.type
        val amount = result.amountCents

        if (code != null && type != null && amount != null) {
            // Direction and amount are both explicit, so this is a normal record that simply did
            // not match a supported template. Book it flagged for review, with no message text.
            return persistDraft(
                MpesaTransactionDraft(
                    messageType = MessageTypes.UNRECOGNIZED,
                    type = type,
                    amountCents = amount,
                    feeCents = 0L,
                    recipient = null,
                    transactionCode = code,
                    timestampMillis = result.timestampMillis,
                ),
                TransactionSource.MPESA,
            )
        }

        // Otherwise keep only what is safe. Without a stable code no transaction is created, so
        // two legitimate messages can never be silently merged into one record.
        recordReview(
            code = code,
            amountCents = amount,
            receivedAt = result.timestampMillis,
            reason = ReviewReason.UNRECOGNIZED_FINANCIAL,
            source = TransactionSource.MPESA,
        )
        return null
    }

    private suspend fun recordReview(
        code: String?,
        amountCents: Long?,
        receivedAt: Long,
        reason: ReviewReason,
        source: TransactionSource,
    ) {
        // A conflict and an unrecognized notice for the same reference are distinct facts, so the
        // reason is part of the identity.
        val identity = if (code != null) {
            "${ReviewRecordIdentity.forCode(code)}:${reason.storageValue}"
        } else {
            ReviewRecordIdentity.withoutCode(receivedAt, amountCents, reason)
        }
        reviewRecordDao.insertIfAbsent(
            MpesaReviewRecordEntity(
                identityKey = identity,
                transactionCode = code,
                amountCents = amountCents,
                receivedAt = receivedAt,
                reason = reason,
                source = source.storageValue,
                createdTimestamp = System.currentTimeMillis(),
            ),
        )
    }

    private suspend fun resolveOpenReviewRecords(code: String?, transactionId: Long) {
        if (code.isNullOrBlank()) return
        reviewRecordDao.resolveByCode(code, transactionId)
    }

    companion object {
        const val MPESA_SENDER_ID = "MPESA"
        const val UNCATEGORIZED = "Uncategorized"
        const val AIRTIME_CATEGORY = "Airtime and data"
        const val CASH_CATEGORY = "Cash"
        const val FEES_CATEGORY = "Fees and charges"
        const val FULIZA_REPAYMENT_CATEGORY = "Fuliza repayment"
        const val BANK_TRANSFER_CATEGORY = "Bank transfer"
        const val ZIIDI_CATEGORY = "Ziidi investment"
        const val AIRTIME_SERVICE = "Safaricom Offers"
        const val ACCOUNT_SEPARATOR = " \u2014 "

        /** Fee-shaped records are never the target of a reversal when a payment shares the code. */
        private val FEE_LIKE_MESSAGE_TYPES = setOf(MessageTypes.FULIZA_FEE, MessageTypes.FULIZA_REPAYMENT)
    }
}
