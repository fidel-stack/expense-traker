package com.xyrospace.expensetracker.data

import com.xyrospace.expensetracker.data.categorization.MerchantCategoryResolver
import com.xyrospace.expensetracker.data.local.formatReference
import com.xyrospace.expensetracker.data.preferences.SubscriptionKeywords
import com.xyrospace.expensetracker.parser.bank.MerchantIdentity
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure rules behind Stage 7 categorisation: subscription keywords, the recurrence windows and
 * the reference normalization used for cross-source matching.
 *
 * All arithmetic is integer-based; no test expects a floating-point comparison.
 */
class Stage7CategorizationRulesTest {

    private val nairobi: ZoneId = ZoneId.of("Africa/Nairobi")

    private fun millis(day: Int, month: Int = 12, year: Int = 2026): Long =
        LocalDateTime.of(year, month, day, 9, 0).atZone(nairobi).toInstant().toEpochMilli()

    // ---------------------------------------------------------------------------------------------
    // Subscription keywords
    // ---------------------------------------------------------------------------------------------

    @Test
    fun everyDefaultKeywordIsRecognised() {
        SubscriptionKeywords.defaultKeywords.forEach { keyword ->
            assertTrue(
                "$keyword should match a merchant containing it",
                SubscriptionKeywords.matches("$keyword SERVICES", keyword),
            )
        }
    }

    @Test
    fun keywordMatchingIsCaseInsensitive() {
        assertTrue(SubscriptionKeywords.matches("netflix.com", "NETFLIX"))
        assertTrue(SubscriptionKeywords.matches("NETFLIX.COM", "netflix"))
    }

    @Test
    fun punctuationSeparatorsInsideAMerchantNameAreHandled() {
        assertTrue(SubscriptionKeywords.matches("APPLE.COM/BILL", "Apple"))
        assertTrue(SubscriptionKeywords.matches("OPENAI *CHATGPT SUBSCR", "OpenAI"))
        assertTrue(SubscriptionKeywords.matches("GOOGLE *Google One", "Google"))
    }

    @Test
    fun unrelatedMerchantNamesDoNotMatchAccidentally() {
        // Substring matching would wrongly match all of these.
        assertFalse(SubscriptionKeywords.matches("PINEAPPLE CAFE", "Apple"))
        assertFalse(SubscriptionKeywords.matches("GOOGLEPLAY ARCADE", "Google"))
        assertFalse(SubscriptionKeywords.matches("NETFLIXER LOUNGE", "Netflix"))
        assertFalse(SubscriptionKeywords.matches("ADOBEROAD HARDWARE", "Adobe"))
    }

    @Test
    fun longAndAccentedKeywordsMatchWholeWords() {
        assertTrue(
            SubscriptionKeywords.matches("AMAZON PRIME VIDEO KENYA LTD", "Amazon Prime Video Kenya"),
        )
        assertFalse(
            SubscriptionKeywords.matches("AMAZON PRIME VIDEO UGANDA", "Amazon Prime Video Kenya"),
        )
        assertTrue(SubscriptionKeywords.matches(MerchantIdentity.normalize("Café Plus"), "café"))
        assertFalse(SubscriptionKeywords.matches(MerchantIdentity.normalize("Caféteria"), "café"))
    }

    @Test
    fun duplicateAndInvalidKeywordsAreRejected() {
        assertTrue(SubscriptionKeywords.contains(listOf("Netflix"), "NETFLIX"))
        assertFalse(SubscriptionKeywords.contains(listOf("Netflix"), "Neflix"))
        assertFalse(SubscriptionKeywords.isValid("   "))
        assertFalse(SubscriptionKeywords.isValid("x".repeat(SubscriptionKeywords.MAX_LENGTH + 1)))
        assertFalse(SubscriptionKeywords.isValid("***"))
        assertTrue(SubscriptionKeywords.isValid("Disney+"))
    }

    // ---------------------------------------------------------------------------------------------
    // Recurrence detection
    // ---------------------------------------------------------------------------------------------

    @Test
    fun aPaymentTwentyFiveToThirtyFiveDaysLaterIsInTheMonthlyWindow() {
        assertFalse(MerchantCategoryResolver.inRecurrenceWindow(24))
        assertTrue(MerchantCategoryResolver.inRecurrenceWindow(25))
        assertTrue(MerchantCategoryResolver.inRecurrenceWindow(30))
        assertTrue(MerchantCategoryResolver.inRecurrenceWindow(35))
        assertFalse(MerchantCategoryResolver.inRecurrenceWindow(36))
    }

    @Test
    fun aPaymentThreeHundredAndSixtyToThreeHundredAndSeventyDaysLaterIsInTheYearlyWindow() {
        assertFalse(MerchantCategoryResolver.inRecurrenceWindow(359))
        assertTrue(MerchantCategoryResolver.inRecurrenceWindow(360))
        assertTrue(MerchantCategoryResolver.inRecurrenceWindow(370))
        assertFalse(MerchantCategoryResolver.inRecurrenceWindow(371))
        // A window that is neither monthly nor yearly never qualifies.
        assertFalse(MerchantCategoryResolver.inRecurrenceWindow(45))
        assertFalse(MerchantCategoryResolver.inRecurrenceWindow(180))
    }

    @Test
    fun daysAreComparedInNairobiTimeSoACalendarDayBoundaryDoesNotShiftTheWindow() {
        // 23:30 on 1 Dec and 00:30 on 31 Dec are 30 Nairobi calendar days apart, not 29.
        val previous = LocalDateTime.of(2026, 12, 1, 23, 30)
            .atZone(nairobi).toInstant().toEpochMilli()
        val current = LocalDateTime.of(2026, 12, 31, 0, 30)
            .atZone(nairobi).toInstant().toEpochMilli()

        assertEquals(30L, MerchantCategoryResolver.daysApart(previous, current))
        // The raw elapsed time is only 29 days, which is exactly why the calendar-day comparison
        // matters: a window edge must not be decided by elapsed hours.
        assertEquals(29L, (current - previous) / 86_400_000L)
    }

    @Test
    fun theYearlyWindowIsReachedAcrossAWholeYear() {
        assertEquals(365L, MerchantCategoryResolver.daysApart(millis(8, 12, 2025), millis(8, 12, 2026)))
    }

    @Test
    fun amountsWithinTwentyPercentQualifyAndLargerDifferencesDoNot() {
        // 20% of 1,000 is 200.
        assertTrue(MerchantCategoryResolver.withinAmountTolerance(100_000L, 120_000L))
        assertTrue(MerchantCategoryResolver.withinAmountTolerance(100_000L, 80_000L))
        assertTrue(MerchantCategoryResolver.withinAmountTolerance(100_000L, 100_000L))
        assertFalse(MerchantCategoryResolver.withinAmountTolerance(100_000L, 120_001L))
        assertFalse(MerchantCategoryResolver.withinAmountTolerance(100_000L, 79_999L))
    }

    @Test
    fun toleranceIsComputedWithIntegerArithmetic() {
        // 33,333 cents: 20% is 6,666.6, so 6,666 is inside and 6,667 is outside.
        assertTrue(MerchantCategoryResolver.withinAmountTolerance(33_333L, 39_999L))
        assertFalse(MerchantCategoryResolver.withinAmountTolerance(33_333L, 40_000L))
    }

    @Test
    fun aZeroPreviousAmountOnlyMatchesAnIdenticalAmount() {
        assertTrue(MerchantCategoryResolver.withinAmountTolerance(0L, 0L))
        assertFalse(MerchantCategoryResolver.withinAmountTolerance(0L, 1L))
    }

    // ---------------------------------------------------------------------------------------------
    // Merchant identity and references
    // ---------------------------------------------------------------------------------------------

    @Test
    fun merchantIdentityIsStableAcrossPunctuationAndCasing() {
        assertEquals("APPLE COM BILL", MerchantIdentity.normalize("Apple.com/BILL"))
        assertEquals("KPLC PREPAID", MerchantIdentity.normalize("  kplc   prepaid "))
        assertEquals(
            MerchantIdentity.normalize("NETFLIX.COM"),
            MerchantIdentity.normalize("netflix.com"),
        )
    }

    @Test
    fun referencesNormalizeWithoutForcingTheMpesaLengthRuleOnBankReferences() {
        assertEquals("UL8AE5MTP5", formatReference(" ul8ae5mtp5 "))
        // A twelve-character bank reference stays twelve characters.
        assertEquals("AC64A76BC526", formatReference("AC64A76BC526"))
        assertEquals("AC64A76BC526", formatReference("ac64-a76b-c526"))
        assertEquals(12, formatReference("AC64A76BC526").length)
    }
}
