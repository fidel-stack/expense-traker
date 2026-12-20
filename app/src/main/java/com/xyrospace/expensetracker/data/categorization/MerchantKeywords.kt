package com.xyrospace.expensetracker.data.categorization

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.preferences.SubscriptionKeywords

/**
 * Built-in categories for well-known merchants, used when the user has no rule for the recipient.
 *
 * Only payments to businesses are matched. A transfer to a person is never categorised by name,
 * because a surname can be the same word as a brand.
 */
object MerchantKeywords {
    private val businessPayments = setOf(
        MessageTypes.MERCHANT_PAYMENT,
        MessageTypes.PAYBILL_PAYMENT,
        MessageTypes.BANK_BILL_PAYMENT,
        MessageTypes.CARD_PAYMENT,
    )

    /**
     * The first match wins, so `Uber Eats` is listed before `Uber`. Airtel is left out on purpose:
     * a payment to `Airtel Money` is money sent to a person, not airtime.
     */
    private val categories: List<Pair<String, List<String>>> = listOf(
        "Food" to listOf(
            "Uber Eats", "Bolt Food", "Glovo",
            "Naivas", "Quickmart", "Carrefour", "Chandarana", "Cleanshelf", "Eastmatt",
            "KFC", "Java House", "Artcaffe", "Pizza Inn", "Chicken Inn", "Galitos",
        ),
        "Transport" to listOf(
            "Uber", "Bolt", "Little Cab", "Faras", "inDrive", "Madaraka Express",
            "TotalEnergies", "Rubis", "Shell", "Ola Energy",
        ),
        "Bills and utilities" to listOf(
            "KPLC", "Kenya Power", "Nairobi Water", "Nairobi City Water", "Zuku",
        ),
        "Airtime and data" to listOf("Safaricom", "Telkom", "Faiba"),
        "Shopping" to listOf("Jumia", "Kilimall"),
        "Entertainment" to listOf("DStv", "GOtv", "StarTimes"),
        "Health" to listOf("Goodlife Pharmacy", "MyDawa"),
    )

    val categoryNames: Set<String> get() = categories.map { it.first }.toSet()

    /** The category for [merchant], or null when the payment or the name is not recognised. */
    fun categoryFor(messageType: String, merchant: String): String? {
        if (messageType !in businessPayments) return null
        return categories
            .firstOrNull { (_, keywords) -> SubscriptionKeywords.matchesAny(merchant, keywords) }
            ?.first
    }
}
