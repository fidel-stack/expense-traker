package com.xyrospace.expensetracker.data.categorization

import com.xyrospace.expensetracker.data.local.CategoryDao
import com.xyrospace.expensetracker.data.local.RecipientRuleDao
import com.xyrospace.expensetracker.data.local.TransactionDao
import com.xyrospace.expensetracker.data.local.findMatching
import com.xyrospace.expensetracker.data.preferences.SubscriptionKeywordSource
import com.xyrospace.expensetracker.data.preferences.SubscriptionKeywords
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/** A categorisation decision, including whether the user still needs to confirm it. */
data class MerchantCategory(
    val name: String,
    val needsReview: Boolean,
    /** The user said this is their own account, so the money is transferred, not spent or earned. */
    val isOwnAccount: Boolean = false,
)

/**
 * Applies the mandatory merchant categorisation priority:
 *
 *  1. a saved recipient rule — the user's own decision always wins;
 *  2. a configured subscription keyword;
 *  3. a built-in merchant keyword;
 *  4. recurrence detection against the same merchant's earlier payments of the same kind;
 *  5. `Uncategorized`, flagged for review.
 *
 * Recurrence is only a heuristic, so it always requires review. Detection compares the normalized
 * merchant identity, the original currency and the original amount — never converted totals — and
 * ignores reversed records.
 */
@Singleton
class MerchantCategoryResolver @Inject constructor(
    private val recipientRuleDao: RecipientRuleDao,
    private val categoryDao: CategoryDao,
    private val transactionDao: TransactionDao,
    private val subscriptionKeywords: SubscriptionKeywordSource,
) {
    suspend fun resolve(
        merchantKey: String,
        displayName: String?,
        amountCents: Long,
        currency: String,
        occurredAtMillis: Long,
        messageType: String,
    ): MerchantCategory {
        // 1. Saved recipient rule.
        val ruleName = displayName?.takeIf { it.isNotBlank() } ?: merchantKey
        recipientRuleDao.findMatching(ruleName)?.let { rule ->
            val decision = categorized(rule.category, needsReview = false)
            return if (rule.isOwnAccount) decision.copy(needsReview = false, isOwnAccount = true) else decision
        }
        if (merchantKey.isBlank()) return MerchantCategory(UNCATEGORIZED, needsReview = true)

        // 2. Subscription keyword. A keyword match is a deliberate configuration, so it does not
        // by itself require review.
        val keywords = subscriptionKeywords.currentKeywords()
        if (SubscriptionKeywords.matchesAny(merchantKey, keywords)) {
            return categorized(SUBSCRIPTIONS, needsReview = false)
        }

        // 3. Built-in merchant keyword. It comes before recurrence so a monthly electricity bill
        // stays a bill.
        MerchantKeywords.categoryFor(messageType, merchantKey)?.let { category ->
            return categorized(category, needsReview = false)
        }

        // 4. Recurrence heuristic over the same merchant's earlier, still-active payments.
        if (isRecurring(merchantKey, amountCents, currency, occurredAtMillis, messageType)) {
            return categorized(SUBSCRIPTIONS, needsReview = true)
        }

        // 5. Fallback.
        return MerchantCategory(UNCATEGORIZED, needsReview = true)
    }

    /** True when an earlier payment of the same merchant falls inside a recurrence window. */
    suspend fun isRecurring(
        merchantKey: String,
        amountCents: Long,
        currency: String,
        occurredAtMillis: Long,
        messageType: String,
    ): Boolean {
        if (merchantKey.isBlank()) return false
        val history = transactionDao.getActiveExpenseHistoryByMerchant(merchantKey, messageType)
        return history.any { previous ->
            previous.currency.equals(currency, ignoreCase = true) &&
                withinAmountTolerance(previous.amount, amountCents) &&
                inRecurrenceWindow(daysApart(previous.date, occurredAtMillis))
        }
    }

    /**
     * Never references a category the user has removed. Anything that ends up `Uncategorized`,
     * including through that fallback, needs review.
     */
    private suspend fun categorized(name: String, needsReview: Boolean): MerchantCategory {
        val stored = if (categoryDao.getByName(name) != null) name else UNCATEGORIZED
        return MerchantCategory(stored, needsReview || stored == UNCATEGORIZED)
    }

    companion object {
        const val UNCATEGORIZED = "Uncategorized"
        const val SUBSCRIPTIONS = "Subscriptions"

        /** Belongs to transfers only: choosing it always means the money was not spent. */
        const val SELF_TRANSFER = "Self transfer"

        /** 25–35 days (monthly) or 360–370 days (yearly). */
        val MONTHLY_WINDOW = 25L..35L
        val YEARLY_WINDOW = 360L..370L

        fun inRecurrenceWindow(days: Long): Boolean =
            days in MONTHLY_WINDOW || days in YEARLY_WINDOW

        /** 20% tolerance, evaluated with integers only so no floating point is involved. */
        fun withinAmountTolerance(previousCents: Long, currentCents: Long): Boolean {
            if (previousCents <= 0L) return currentCents == previousCents
            val difference = abs(currentCents - previousCents)
            return try {
                Math.multiplyExact(difference, 5L) <= previousCents
            } catch (_: ArithmeticException) {
                false
            }
        }

        /** Whole days between two instants in Kenyan time, so DST elsewhere cannot shift a window. */
        fun daysApart(
            previousMillis: Long,
            currentMillis: Long,
            zoneId: ZoneId = ZoneId.of("Africa/Nairobi"),
        ): Long {
            val previous = Instant.ofEpochMilli(previousMillis).atZone(zoneId).toLocalDate()
            val current = Instant.ofEpochMilli(currentMillis).atZone(zoneId).toLocalDate()
            return ChronoUnit.DAYS.between(previous, current)
        }
    }
}
