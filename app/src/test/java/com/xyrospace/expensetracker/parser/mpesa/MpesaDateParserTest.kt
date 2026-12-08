package com.xyrospace.expensetracker.parser.mpesa

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MpesaDateParserTest {

    private val nairobi: ZoneId = ZoneId.of("Africa/Nairobi")

    private fun millisOf(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
    ): Long = LocalDateTime.of(year, month, day, hour, minute)
        .atZone(nairobi)
        .toInstant()
        .toEpochMilli()

    @Test
    fun parsesDayMonthTwoDigitYearAndTwelveHourClock() {
        assertEquals(
            millisOf(2026, 10, 14, 13, 12),
            MpesaDateParser.parse("14/10/26", "1:12 PM", nairobi),
        )
        assertEquals(
            millisOf(2026, 10, 5, 9, 30),
            MpesaDateParser.parse("5/10/26", "9:30 AM", nairobi),
        )
    }

    @Test
    fun midnightAndNoonAreMappedCorrectly() {
        assertEquals(
            millisOf(2026, 10, 5, 0, 5),
            MpesaDateParser.parse("5/10/26", "12:05 AM", nairobi),
        )
        assertEquals(
            millisOf(2026, 10, 5, 12, 5),
            MpesaDateParser.parse("5/10/26", "12:05 PM", nairobi),
        )
    }

    @Test
    fun impossibleCalendarDatesAndClockTimesAreRejected() {
        assertNull(MpesaDateParser.parseDate("31/02/26"))
        assertNull(MpesaDateParser.parseDate("14/13/26"))
        assertNull(MpesaDateParser.parseTime("0:30 PM"))
        assertNull(MpesaDateParser.parseTime("13:30 PM"))
        assertNull(MpesaDateParser.parseTime("1:75 PM"))
        assertNull(MpesaDateParser.parse(null, "1:12 PM", nairobi))
        assertNull(MpesaDateParser.parse("14/10/26", null, nairobi))
    }

    @Test
    fun parsesAValidDateFromSurroundingText() {
        assertEquals(LocalDate.of(2026, 10, 14), MpesaDateParser.parseDate("paid on 14/10/26"))
    }

    @Test
    fun findsTheFirstTimestampOnlyWhenBothPartsExist() {
        val text = "On 5/10/26 at 1:12 PM, Ksh500.00 was reversed."
        assertEquals(
            millisOf(2026, 10, 5, 13, 12),
            MpesaDateParser.findFirstTimestamp(text, nairobi),
        )
        // No timestamp at all: the caller must fall back to the SMS receipt time.
        assertNull(MpesaDateParser.findFirstTimestamp("Ksh500.00 sent to JOHN DOE", nairobi))
        assertNull(MpesaDateParser.findFirstTimestamp("on 5/10/26", nairobi))
    }

    @Test
    fun displayFormatRoundTripsThroughTheParser() {
        val timestamp = millisOf(2026, 10, 5, 13, 12)
        assertEquals("5/10/26 1:12 PM", MpesaDateParser.formatForDisplay(timestamp, nairobi))
        assertEquals(
            timestamp,
            MpesaDateParser.findFirstTimestamp(
                MpesaDateParser.formatForDisplay(timestamp, nairobi),
                nairobi,
            ),
        )
    }
}
