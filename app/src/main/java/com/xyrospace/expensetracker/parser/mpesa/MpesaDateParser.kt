package com.xyrospace.expensetracker.parser.mpesa

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Parses the `d/M/yy` dates and `h:mm AM/PM` times that appear in M-Pesa notices.
 *
 * Timestamps are interpreted in the app's local zone so a stored value always lands on the same
 * calendar day that Home and History group by. On a Kenyan device that zone is `Africa/Nairobi`,
 * which gives the expected Kenyan wall-clock semantics; tests pass an explicit zone.
 *
 * A notice's own timestamp is always preferred. [receivedAtMillis] is only used for the message
 * families that genuinely carry no date (Fuliza fee, Fuliza repayment, unstructured notices).
 */
object MpesaDateParser {
    private val DATE = Regex("""(\d{1,2})/(\d{1,2})/(\d{2})""")

    private val TIME = Regex("""(\d{1,2}):(\d{2})\s*(AM|PM)""", RegexOption.IGNORE_CASE)

    /** `14/10/26` + `1:12 PM` in [zoneId], or null when either part is impossible. */
    fun parse(dateText: String?, timeText: String?, zoneId: ZoneId): Long? {
        val date = dateText?.let(::parseDate) ?: return null
        val time = timeText?.let(::parseTime) ?: return null
        return date.atTime(time.first, time.second).atZone(zoneId).toInstant().toEpochMilli()
    }

    /**
     * Day/month/two-digit year. Two-digit years are read as 20xx. Impossible calendar dates such
     * as `31/02/26` are rejected rather than rolled over into the next month.
     */
    fun parseDate(text: String): LocalDate? {
        val match = DATE.find(text) ?: return null
        val day = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val shortYear = match.groupValues[3].toIntOrNull() ?: return null
        return try {
            LocalDate.of(2000 + shortYear, month, day)
        } catch (_: DateTimeException) {
            null
        }
    }

    /** Twelve-hour clock with AM/PM. `0:30 PM` and `1:75 PM` are rejected. */
    fun parseTime(text: String): Pair<Int, Int>? {
        val match = TIME.find(text) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        val meridiem = match.groupValues[3].uppercase(Locale.ROOT)
        if (hour !in 1..12 || minute !in 0..59) return null
        val adjusted = when (meridiem) {
            "PM" -> if (hour == 12) 12 else hour + 12
            else -> if (hour == 12) 0 else hour
        }
        return adjusted to minute
    }

    /**
     * The first date/time pair appearing in a notice, used when a format does not pin one down.
     * Returns null when the notice carries no usable timestamp, so callers can fall back to the
     * SMS receipt time instead of inventing the current time.
     */
    fun findFirstTimestamp(text: String, zoneId: ZoneId): Long? {
        val date = DATE.find(text)?.value ?: return null
        val time = TIME.find(text)?.value ?: return null
        return parse(date, time, zoneId)
    }

    /** Formats an epoch millisecond back to the notice's own `d/M/yy h:mm a` shape. */
    fun formatForDisplay(epochMillis: Long, zoneId: ZoneId): String =
        DateTimeFormatter.ofPattern("d/M/yy h:mm a", Locale.US)
            .withZone(zoneId)
            .format(Instant.ofEpochMilli(epochMillis))

    /** Exposed for tests that need the intermediate 24-hour representation. */
    internal fun to24Hour(hour: Int, meridiem: String): Int? {
        if (hour !in 1..12) return null
        return when (meridiem.uppercase(Locale.ROOT)) {
            "PM" -> if (hour == 12) 12 else hour + 12
            "AM" -> if (hour == 12) 0 else hour
            else -> null
        }
    }

    internal fun localDateTimeOf(epochMillis: Long, zoneId: ZoneId): LocalDateTime =
        Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalDateTime()
}
