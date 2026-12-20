package com.xyrospace.expensetracker.data.categorization

import com.xyrospace.expensetracker.data.local.DefaultCategories
import com.xyrospace.expensetracker.sms.FinancialSmsProcessor
import com.xyrospace.expensetracker.ui.components.categoryColorChoices
import com.xyrospace.expensetracker.ui.components.categoryIconChoices
import com.xyrospace.expensetracker.ui.components.categoryIconFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticCategoriesTest {
    @Test
    fun everyCategoryTheAppFillsInIsProtected() {
        listOf(
            FinancialSmsProcessor.UNCATEGORIZED,
            FinancialSmsProcessor.AIRTIME_CATEGORY,
            FinancialSmsProcessor.CASH_CATEGORY,
            FinancialSmsProcessor.FEES_CATEGORY,
            FinancialSmsProcessor.FULIZA_REPAYMENT_CATEGORY,
            FinancialSmsProcessor.BANK_TRANSFER_CATEGORY,
            FinancialSmsProcessor.ZIIDI_CATEGORY,
            MerchantCategoryResolver.SUBSCRIPTIONS,
            "self TRANSFER",
        ).plus(MerchantKeywords.categoryNames).forEach { assertTrue(it, it in AutomaticCategories) }

        assertEquals(
            listOf("Education", "Rent", "Family and people", "Other"),
            DefaultCategories.all.map { it.name }.filterNot { it in AutomaticCategories },
        )
    }

    @Test
    fun everyIconOnOfferHasItsOwnPicture() {
        val pictures = (categoryIconChoices + "unknown").map { categoryIconFor(it).name }
        assertEquals(pictures.size, pictures.toSet().size)
        assertEquals(categoryColorChoices.size, categoryColorChoices.toSet().size)
    }
}
