package com.xyrospace.expensetracker.parser.mpesa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MpesaAmountParserTest {

    @Test
    fun parsesWholeAndDecimalAmountsIntoExactCents() {
        assertEquals(26_000L, MpesaAmountParser.toCents("260"))
        assertEquals(26_000L, MpesaAmountParser.toCents("260.00"))
        assertEquals(26_050L, MpesaAmountParser.toCents("260.5"))
        assertEquals(320_000L, MpesaAmountParser.toCents("3,200.00"))
        assertEquals(100_000L, MpesaAmountParser.toCents("1,000"))
        assertEquals(1L, MpesaAmountParser.toCents("0.01"))
        assertEquals(0L, MpesaAmountParser.toCents("0"))
    }

    @Test
    fun rejectsMalformedGroupingDecimalsAndSigns() {
        assertEquals(null, MpesaAmountParser.toCents(""))
        assertEquals(null, MpesaAmountParser.toCents("12.345"))
        assertEquals(null, MpesaAmountParser.toCents("1,23.00"))
        assertEquals(null, MpesaAmountParser.toCents("1,0000.00"))
        assertEquals(null, MpesaAmountParser.toCents("1.500"))
        assertEquals(null, MpesaAmountParser.toCents("260."))
        assertEquals(null, MpesaAmountParser.toCents(".50"))
        assertEquals(null, MpesaAmountParser.toCents("-260"))
        assertEquals(null, MpesaAmountParser.toCents("Ksh260"))
        assertEquals(null, MpesaAmountParser.toCents(" 260"))
    }

    @Test
    fun rejectsValuesThatCannotBeHeldAsCentsWithoutOverflow() {
        // Larger than Long.MAX_VALUE once multiplied by 100.
        assertEquals(null, MpesaAmountParser.toCents("9223372036854775808"))
        assertEquals(null, MpesaAmountParser.toCents("9".repeat(19)))
        assertEquals(
            Long.MAX_VALUE,
            MpesaAmountParser.toCents("92233720368547758.07"),
        )
    }

    @Test
    fun collectsEveryValidKshAmountInOrder() {
        val amounts = MpesaAmountParser.findAllAmounts(
            "Ksh1,250.00 paid to NAIVAS. Transaction cost, Ksh13.00. " +
                "New M-PESA balance is Ksh900.00.",
        )
        assertEquals(listOf(125_000L, 1_300L, 90_000L), amounts)
    }

    @Test
    fun skipsCandidatesThatArePartOfALongerNumber() {
        // `Ksh1,23.00` is bad grouping and `Ksh1.500` has three decimals; neither may be
        // truncated into a smaller, plausible-looking amount.
        assertEquals(emptyList<Long>(), MpesaAmountParser.findAllAmounts("Ksh1,23.00 sent"))
        assertEquals(emptyList<Long>(), MpesaAmountParser.findAllAmounts("Ksh1.500 sent"))
        assertEquals(emptyList<Long>(), MpesaAmountParser.findAllAmounts("Ksh.50 sent"))
        assertEquals(emptyList<Long>(), MpesaAmountParser.findAllAmounts("500.00 sent"))
    }

    @Test
    fun firstAmountIsNullWhenNothingIsReadable() {
        assertEquals(null, MpesaAmountParser.findFirstAmount("No money here."))
        assertTrue(MpesaAmountParser.findFirstAmount("Ksh27.00 cost") == 2_700L)
    }

    @Test
    fun patternGroupsAreValidatedTheSameWayAsBareAmounts() {
        assertEquals(200_000L, MpesaAmountParser.fromGroup("2,000.00"))
        assertEquals(null, MpesaAmountParser.fromGroup("2,00.00"))
    }
}
