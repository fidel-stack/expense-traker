package com.xyrospace.expensetracker.parser.bank

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

/**
 * Parses the date/time shapes Kenyan banks print: `12/08/2026`, `08-12-2026`, `26-OCT-2026`,
 * `12:45:57` and `12:27 PM`.
 *
 * Dates are read day-first, which is the Kenyan convention and the one the supplied bank templates
 * use (`12/08/2026` is 12 August). Impossible dates such as `31/02/2026` are rejected rather than
 * rolled into the next month, and the bank's own timestamp is always preferred over receipt time.
 * Wall-clock times are Kenyan time, matching [com.xyrospace.expensetracker.parser.mpesa.MpesaParser].
 */
object BankDateParser {
    private val SLASH_DATE = Regex("""(\d{1,2})/(\d{1,2})/(\d{4})""")
    private val DASH_DATE = Regex("""(\d{1,2})-(\d{1,2})-(\d{4})""")
    private val NAMED_MONTH_DATE = Regex("""(\d{1,2})-([A-Za-z]{3})-(\d{4})""")
    private val MONTHS = listOf(
        "JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC",
    )
    private val CLOCK_24 = Regex("""(\d{1,2}):(\d{2}):(\d{2})""")
    private val CLOCK_12 = Regex("""(\d{1,2}):(\d{2})\s*(AM|PM)""", RegexOption.IGNORE_CASE)

    /** `12/08/2026` in [zoneId], or null when the date or the time is not a real instant. */
    fun parse(dateText: String, timeText: String, zoneId: ZoneId): Long? {
        val date = parseDate(dateText) ?: return null
        val time = parseTime(timeText) ?: return null
        return date.atTime(time).atZone(zoneId).toInstant().toEpochMilli()
    }

    fun parseDate(text: String): LocalDate? {
        val match = SLASH_DATE.find(text)
            ?: DASH_DATE.find(text)
            ?: NAMED_MONTH_DATE.find(text)
            ?: return null
        val day = match.groupValues[1].toIntOrNull() ?: return null
        val monthText = match.groupValues[2]
        val month = monthText.toIntOrNull()
            ?: (MONTHS.indexOf(monthText.uppercase(Locale.ROOT)) + 1)
        val year = match.groupValues[3].toIntOrNull() ?: return null
        return try {
            LocalDate.of(year, month, day)
        } catch (_: DateTimeException) {
            null
        }
    }

    /** `12:45:57` (24-hour) or `12:27 PM` (12-hour). */
    fun parseTime(text: String): LocalTime? {
        CLOCK_24.find(text)?.let { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return null
            val minute = match.groupValues[2].toIntOrNull() ?: return null
            val second = match.groupValues[3].toIntOrNull() ?: return null
            if (hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
            return LocalTime.of(hour, minute, second)
        }
        val match = CLOCK_12.find(text) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 1..12 || minute !in 0..59) return null
        val meridiem = match.groupValues[3].uppercase(Locale.ROOT)
        val adjusted = when (meridiem) {
            "PM" -> if (hour == 12) 12 else hour + 12
            else -> if (hour == 12) 0 else hour
        }
        return LocalTime.of(adjusted, minute)
    }

    /** The first date and time in a notice, used only when a format does not pin the pair down. */
    fun findFirstTimestamp(text: String, zoneId: ZoneId): Long? {
        val dateMatch = SLASH_DATE.find(text) ?: DASH_DATE.find(text) ?: return null
        val time = parseTime(text) ?: return null
        val date = parseDate(dateMatch.value) ?: return null
        return date.atTime(time).atZone(zoneId).toInstant().toEpochMilli()
    }
}
