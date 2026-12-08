package com.xyrospace.expensetracker.sms

import com.xyrospace.expensetracker.BuildConfig
import com.xyrospace.expensetracker.data.local.CategoryDao
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordDao
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordEntity
import com.xyrospace.expensetracker.data.local.PendingReversalDao
import com.xyrospace.expensetracker.data.local.PendingReversalEntity
import com.xyrospace.expensetracker.data.local.RecipientRuleDao
import com.xyrospace.expensetracker.data.local.ReviewReason
import com.xyrospace.expensetracker.data.local.ReviewRecordIdentity
import com.xyrospace.expensetracker.data.local.TransactionDao
import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.parser.mpesa.MpesaParseResult
import com.xyrospace.expensetracker.parser.mpesa.MpesaParser
import com.xyrospace.expensetracker.parser.mpesa.MpesaTransactionDraft
import java.util.concurrent.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns an allowlisted M-Pesa notice into local financial records.
 *
 * This class is the only place message content is read, and it is reached only after
 * [SmsMonitoringCoordinator] has confirmed monitoring is on, the permission is granted and the
 * sender matched the allowlist. Nothing here logs, stores or transmits a message body: only the
 * extracted fields above are persisted.
 *
 * Stage 6 scope: M-Pesa only. Bank senders stay allowlisted but unhandled until a later stage.
 */
@Singleton
class MpesaSmsProcessor @Inject constructor(
    private val parser: MpesaParser,
    private val transactionDao: TransactionDao,
    private val pendingReversalDao: PendingReversalDao,
    private val reviewRecordDao: MpesaReviewRecordDao,
    private val recipientRuleDao: RecipientRuleDao,
    private val categoryDao: CategoryDao,
) : SmsMessageHandler {

    override suspend fun onEligibleMessage(message: EligibleSmsMessage) {
        // The allowlist already matched; this confirms Stage 6 only handles M-Pesa itself.
        if (message.sender.senderId != MPESA_SENDER_ID) return

        if (BuildConfig.DEBUG) {
            SmsDiagnostics.log("Parser invoked")
        }

        val result = parser.parse(
            body = message.readBody(),
            receivedAtMillis = message.receivedAtMillis,
            // M-Pesa quotes Kenyan time; the device's own zone must not shift the instant.
            zoneId = MpesaParser.MPESA_ZONE,
        )
        when (result) {
            is MpesaParseResult.Transaction -> {
                if (BuildConfig.DEBUG) {
                    SmsDiagnostics.log("Parsed transaction successfully")
                }
                persistDraft(result.draft)
            }
            is MpesaParseResult.Reversal -> {
                if (BuildConfig.DEBUG) {
                    SmsDiagnostics.log("Parsed reversal notice")
                }
                applyReversal(result)
            }
            is MpesaParseResult.UnrecognizedFinancial -> {
                if (BuildConfig.DEBUG) {
                    SmsDiagnostics.log("Unrecognized message")
                }
                handleUnrecognized(result)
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
    // Recognised transactions
    // ---------------------------------------------------------------------------------------------

    private suspend fun persistDraft(draft: MpesaTransactionDraft, forceReview: Boolean = false) {
        val category = resolveCategory(draft)
        val entity = TransactionEntity(
            amount = draft.amountCents,
            type = draft.type,
            category = category,
            recipient = draft.recipient,
            date = draft.timestampMillis,
            source = TransactionSource.MPESA,
            transactionCode = draft.transactionCode,
            needsReview = forceReview ||
                draft.needsReview ||
                (draft.type == TransactionType.EXPENSE && category == UNCATEGORIZED),
            description = "",
            createdTimestamp = System.currentTimeMillis(),
            feeAmountCents = draft.feeCents,
            messageType = draft.messageType,
        )

        if (transactionDao.findByExternalIdentity(entity.transactionCode!!, entity.messageType) != null) {
            // A repeat of a notice we already hold. Never touch the stored row, so a user's
            // category or type correction survives reprocessing.
            if (BuildConfig.DEBUG) {
                SmsDiagnostics.log("Duplicate detected; existing record left unchanged")
            }
            reconcilePendingReversal(entity.transactionCode)
            return
        }

        // A transaction imported before message types existed (migrated from schema v1/v2) owns
        // this code outright with `message_type = ''`. The composite unique index cannot see that
        // as a collision, so without this guard re-importing the same notice after an upgrade
        // would add a second row for money the user already has on record.
        if (transactionDao.findLegacyByCode(entity.transactionCode!!) != null) {
            if (BuildConfig.DEBUG) {
                SmsDiagnostics.log("Duplicate detected; pre-existing record left unchanged")
            }
            reconcilePendingReversal(entity.transactionCode)
            return
        }

        val id = try {
            transactionDao.insert(entity)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            // The composite unique index is the real guard against simultaneous broadcasts.
            // Swallow only when a row genuinely exists; otherwise the failure is real.
            val raced = transactionDao.findByExternalIdentity(entity.transactionCode, entity.messageType) != null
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
                reconcilePendingReversal(entity.transactionCode)
                return
            }
            throw error
        }
        if (BuildConfig.DEBUG) {
            SmsDiagnostics.log("Database insertion successful")
        }

        // An out-of-order reversal may already be waiting for this transaction.
        reconcilePendingReversal(entity.transactionCode, insertedId = id)
        resolveOpenReviewRecords(entity.transactionCode, id)
    }

    /**
     * Categorisation priority: type-specific rules first, then the user's recipient rules, then
     * `Uncategorized`. The recipient label is never used as a category on its own.
     */
    private suspend fun resolveCategory(draft: MpesaTransactionDraft): String {
        val typeRule = when (draft.messageType) {
            MessageTypes.AIRTIME -> AIRTIME_CATEGORY
            MessageTypes.FULIZA_FEE -> FEES_CATEGORY
            MessageTypes.FULIZA_REPAYMENT -> FULIZA_REPAYMENT_CATEGORY
            MessageTypes.WITHDRAWAL -> CASH_CATEGORY
            else -> null
        }
        if (typeRule != null) return existingCategory(typeRule)

        val recipient = draft.recipient?.takeIf { it.isNotBlank() } ?: return UNCATEGORIZED

        if (draft.messageType == MessageTypes.PAYBILL_PAYMENT) {
            val service = recipient.substringBefore(ACCOUNT_SEPARATOR)
            if (service.equals(AIRTIME_SERVICE, ignoreCase = true)) return existingCategory(AIRTIME_CATEGORY)
            recipientRuleDao.findByRecipientName(service)?.let { return existingCategory(it.category) }
        }
        recipientRuleDao.findByRecipientName(recipient)?.let { return existingCategory(it.category) }
        return UNCATEGORIZED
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
     * Picks the record a reversal refers to.
     *
     * One code can hold several events. When a payment and its Fuliza fee share a code, the
     * payment is the one being reversed; fee records are only targeted when nothing else exists.
     * If the choice is still unclear the reversal stays pending rather than guessing.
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
        // A freshly imported original is the natural target when nothing else is on file.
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

    private suspend fun handleUnrecognized(result: MpesaParseResult.UnrecognizedFinancial) {
        val code = result.transactionCode
        val type = result.type
        val amount = result.amountCents

        if (code != null && type != null && amount != null) {
            // Direction and amount are both explicit, so this is a normal record that simply did
            // not match a supported template. Book it flagged for review, with no message text.
            persistDraft(
                MpesaTransactionDraft(
                    messageType = MessageTypes.UNRECOGNIZED,
                    type = type,
                    amountCents = amount,
                    feeCents = 0L,
                    recipient = null,
                    transactionCode = code,
                    timestampMillis = result.timestampMillis,
                ),
                forceReview = true,
            )
            return
        }

        // Otherwise keep only what is safe. Without a stable code no transaction is created, so
        // two legitimate messages can never be silently merged into one record.
        val identity = if (code != null) {
            ReviewRecordIdentity.forCode(code)
        } else {
            ReviewRecordIdentity.withoutCode(result.timestampMillis, amount, ReviewReason.UNRECOGNIZED_FINANCIAL)
        }
        reviewRecordDao.insertIfAbsent(
            MpesaReviewRecordEntity(
                identityKey = identity,
                transactionCode = code,
                amountCents = amount,
                receivedAt = result.timestampMillis,
                reason = ReviewReason.UNRECOGNIZED_FINANCIAL,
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
        const val AIRTIME_SERVICE = "Safaricom Offers"
        const val ACCOUNT_SEPARATOR = " \u2014 "

        /** Fee-shaped records are never the target of a reversal when a payment shares the code. */
        private val FEE_LIKE_MESSAGE_TYPES = setOf(MessageTypes.FULIZA_FEE, MessageTypes.FULIZA_REPAYMENT)
    }
}
