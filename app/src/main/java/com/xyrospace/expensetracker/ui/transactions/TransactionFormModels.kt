package com.xyrospace.expensetracker.ui.transactions

import com.xyrospace.expensetracker.data.categorization.MerchantCategoryResolver
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.model.DEFAULT_CURRENCY
import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.parser.bank.BankSmsParser
import com.xyrospace.expensetracker.parser.bank.MerchantIdentity
import com.xyrospace.expensetracker.parser.mpesa.MpesaParser
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

const val UNCATEGORIZED_CATEGORY = "Uncategorized"
const val SELF_TRANSFER_CATEGORY = MerchantCategoryResolver.SELF_TRANSFER

private val AMOUNT_PATTERN = Regex("^(\\d+)(?:\\.(\\d{1,2}))?$")

sealed interface ParsedAmount {
    data class Valid(val minorUnits: Long) : ParsedAmount
    data class Invalid(val message: String) : ParsedAmount
}

/**
 * Parses user-entered KES into exact minor units. Monetary values never pass through
 * Float or Double, and values beyond the Long range are rejected instead of wrapping.
 */
fun parseKesAmount(raw: String): ParsedAmount {
    val text = raw.trim()
    if (text.isEmpty()) return ParsedAmount.Invalid("Enter an amount.")
    val match = AMOUNT_PATTERN.matchEntire(text)
        ?: return ParsedAmount.Invalid("Enter a valid amount with up to two decimal places.")
    val whole = match.groupValues[1]
    val fraction = match.groupValues[2]
    return try {
        val decimal = BigDecimal("$whole.${fraction.padEnd(2, '0')}")
        val minorUnits = decimal.movePointRight(2).longValueExact()
        if (minorUnits <= 0L) {
            ParsedAmount.Invalid("Amount must be greater than zero.")
        } else {
            ParsedAmount.Valid(minorUnits)
        }
    } catch (_: NumberFormatException) {
        ParsedAmount.Invalid("Enter a valid amount with up to two decimal places.")
    } catch (_: ArithmeticException) {
        ParsedAmount.Invalid("Amount is too large.")
    }
}

fun minorUnitsToInput(minorUnits: Long): String =
    BigDecimal.valueOf(minorUnits).movePointLeft(2).toPlainString()

data class TransactionFormErrors(
    val amount: String? = null,
    val category: String? = null,
) {
    val hasErrors: Boolean get() = amount != null || category != null
}

/** What an edit can also decide for the recipient's later transactions. */
enum class RuleQuestion { CATEGORY, OWN_ACCOUNT, NOT_OWN_ACCOUNT }

data class TransactionFormState(
    val transactionId: Long? = null,
    val existing: TransactionEntity? = null,
    val amountInput: String = "",
    val type: TransactionType = TransactionType.EXPENSE,
    val category: String = "",
    val recipient: String = "",
    val date: LocalDate = LocalDate.now(),
    val note: String = "",
    /** Waiting for the user to say whether this change applies to the recipient from now on. */
    val ruleQuestion: RuleQuestion? = null,
    /** The type to return to when choosing `Self transfer` is undone by choosing another category. */
    val typeBeforeSelfTransfer: TransactionType? = null,
    val categories: List<CategoryEntity> = emptyList(),
    /** The currency chosen in Settings, used for new manual entries. */
    val mainCurrency: String = DEFAULT_CURRENCY,
    val errors: TransactionFormErrors = TransactionFormErrors(),
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val isNotFound: Boolean = false,
    val errorMessage: String? = null,
) {
    val isEditing: Boolean get() = transactionId != null

    val isAskingAboutRule: Boolean get() = ruleQuestion != null

    /** An edited record keeps its own currency; new manual entries use the main one. */
    val currency: String get() = existing?.currency ?: mainCurrency

    /** Who a saved rule would apply to, or null when no useful rule can be made. */
    val ruleRecipient: String?
        get() = existing?.let(::ruleRecipientFor)
            ?.takeUnless { category.isBlank() || category.equals(UNCATEGORIZED_CATEGORY, ignoreCase = true) }

    val isCategoryChanged: Boolean
        get() = existing != null && !category.equals(existing.category, ignoreCase = true)

    val sourceLabel: String
        get() = transactionSourceLabel(existing?.source ?: TransactionSource.MANUAL)
}

/**
 * Changes the type and keeps the category consistent with it: a transfer without a category of its
 * own becomes `Self transfer`, and that category never stays on spending or income.
 */
fun TransactionFormState.withType(newType: TransactionType): TransactionFormState {
    if (newType == type) return this
    val original = existing?.category
    val isUntouched = category.isBlank() || category.equals(UNCATEGORIZED_CATEGORY, ignoreCase = true) ||
        category.equals(original, ignoreCase = true)
    val newCategory = when {
        newType == TransactionType.TRANSFER && isUntouched ->
            resolveCategoryName(SELF_TRANSFER_CATEGORY, categories) ?: category
        newType != TransactionType.TRANSFER && category == SELF_TRANSFER_CATEGORY ->
            original?.takeUnless { it == SELF_TRANSFER_CATEGORY } ?: UNCATEGORIZED_CATEGORY
        else -> category
    }
    return copy(type = newType, category = newCategory, typeBeforeSelfTransfer = null)
}

/** Changes the category. Choosing `Self transfer` also makes the record a transfer. */
fun TransactionFormState.withCategory(newCategory: String): TransactionFormState {
    val changed = copy(category = newCategory, errors = errors.copy(category = null))
    return when {
        newCategory == SELF_TRANSFER_CATEGORY && type != TransactionType.TRANSFER ->
            changed.copy(type = TransactionType.TRANSFER, typeBeforeSelfTransfer = type)
        newCategory != SELF_TRANSFER_CATEGORY && typeBeforeSelfTransfer != null ->
            changed.copy(type = typeBeforeSelfTransfer, typeBeforeSelfTransfer = null)
        else -> changed
    }
}

/**
 * The name future messages will carry for this record's recipient.
 *
 * It comes from the stored record, never from the edited text: a rule saved under a nickname would
 * not match the next SMS. Records a rule can never apply to, and placeholders shared by many
 * unidentified people, have no rule recipient.
 */
fun ruleRecipientFor(transaction: TransactionEntity): String? {
    val messageType = transaction.messageType
    if (messageType == MessageTypes.NONE ||
        messageType == MessageTypes.UNRECOGNIZED ||
        messageType in MessageTypes.withFixedCategory
    ) {
        return null
    }
    val recipient = transaction.recipient?.trim().orEmpty()
    if (transaction.merchantKey.isNotBlank()) {
        return recipient.takeIf { MerchantIdentity.normalize(it) == transaction.merchantKey }
            ?: transaction.merchantKey
    }
    return recipient.takeUnless { it.isEmpty() || it in PLACEHOLDER_RECIPIENTS }
}

private val PLACEHOLDER_RECIPIENTS =
    setOf(BankSmsParser.MASKED_RECIPIENT, MpesaParser.UNKNOWN_RECIPIENT)

data class TransactionFormValidation(
    val amountMinor: Long? = null,
    val categoryName: String? = null,
    val errors: TransactionFormErrors = TransactionFormErrors(),
)

fun resolveCategoryName(name: String, categories: List<CategoryEntity>): String? =
    categories.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.name

fun TransactionFormState.validate(): TransactionFormValidation {
    val amountResult = parseKesAmount(amountInput)
    val canonicalCategory = resolveCategoryName(category, categories)
        ?: resolveCategoryName(UNCATEGORIZED_CATEGORY, categories)
    val amountError = (amountResult as? ParsedAmount.Invalid)?.message
    val categoryError = if (canonicalCategory == null) "Choose a category." else null
    return TransactionFormValidation(
        amountMinor = (amountResult as? ParsedAmount.Valid)?.minorUnits,
        categoryName = if (categoryError == null) canonicalCategory else null,
        errors = TransactionFormErrors(amount = amountError, category = categoryError),
    )
}

fun computeNeedsReview(type: TransactionType, categoryName: String): Boolean =
    type == TransactionType.EXPENSE && categoryName.equals(UNCATEGORIZED_CATEGORY, ignoreCase = true)

/** Uses the current instant for today, and local noon for back-dated entries. */
fun dateTimestampFor(date: LocalDate, nowMillis: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long {
    val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
    return if (date == today) {
        nowMillis
    } else {
        date.atTime(12, 0).atZone(zoneId).toInstant().toEpochMilli()
    }
}

/** Keeps the original time of day when the edited date is unchanged. */
fun editedTimestamp(
    originalMillis: Long,
    date: LocalDate,
    nowMillis: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): Long {
    val originalDate = Instant.ofEpochMilli(originalMillis).atZone(zoneId).toLocalDate()
    return if (originalDate == date) originalMillis else dateTimestampFor(date, nowMillis, zoneId)
}

fun buildNewTransaction(
    state: TransactionFormState,
    amountMinor: Long,
    categoryName: String,
    nowMillis: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): TransactionEntity = TransactionEntity(
    amount = amountMinor,
    type = state.type,
    category = categoryName,
    recipient = state.recipient.trim().ifEmpty { null },
    date = dateTimestampFor(state.date, nowMillis, zoneId),
    source = TransactionSource.MANUAL,
    // Manual entries have no external reference; codes are never generated.
    transactionCode = null,
    needsReview = computeNeedsReview(state.type, categoryName),
    description = state.note.trim(),
    createdTimestamp = nowMillis,
    currency = state.currency,
)

fun buildEditedTransaction(
    existing: TransactionEntity,
    state: TransactionFormState,
    amountMinor: Long,
    categoryName: String,
    nowMillis: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): TransactionEntity {
    return existing.copy(
        id = existing.id,
        amount = amountMinor,
        type = state.type,
        category = categoryName,
        recipient = state.recipient.trim().ifEmpty { null },
        date = editedTimestamp(existing.date, state.date, nowMillis, zoneId),
        // Source, external code, legacy id, and creation time are preserved from the original record.
        source = existing.source,
        transactionCode = existing.transactionCode,
        needsReview = computeNeedsReview(state.type, categoryName),
        description = state.note.trim(),
        createdTimestamp = existing.createdTimestamp,
        legacyId = existing.legacyId,
    )
}

fun categoryInitials(name: String): String =
    name.trim().split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .take(2)
        .joinToString("") { it.take(1).uppercase(Locale.getDefault()) }
