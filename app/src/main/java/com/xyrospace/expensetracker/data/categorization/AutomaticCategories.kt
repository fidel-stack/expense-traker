package com.xyrospace.expensetracker.data.categorization

/**
 * Categories the app files transactions under by name. Renaming or removing one would quietly stop
 * that, so only their icon and color can be changed.
 */
object AutomaticCategories {
    private val names: Set<String> = (
        MerchantKeywords.categoryNames + setOf(
            MerchantCategoryResolver.UNCATEGORIZED,
            MerchantCategoryResolver.SUBSCRIPTIONS,
            MerchantCategoryResolver.SELF_TRANSFER,
            "Cash",
            "Fees and charges",
            "Fuliza repayment",
            "Bank transfer",
            "Ziidi investment",
        )
        ).map { it.lowercase() }.toSet()

    operator fun contains(name: String): Boolean = name.lowercase() in names
}
