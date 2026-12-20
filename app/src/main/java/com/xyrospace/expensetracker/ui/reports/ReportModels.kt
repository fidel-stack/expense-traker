package com.xyrospace.expensetracker.ui.reports

import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.local.ReportRow
import com.xyrospace.expensetracker.data.model.DEFAULT_CURRENCY
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.ui.home.safeAdd
import com.xyrospace.expensetracker.ui.home.safeSubtract
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/** How many months the income and expense chart can cover. */
val REPORT_PERIODS = listOf(3, 6, 12)

private const val FEES_CATEGORY = "Fees and charges"

data class MonthTotals(val month: YearMonth, val incomeMinor: Long = 0L, val expensesMinor: Long = 0L) {
    val netMinor: Long get() = safeSubtract(incomeMinor, expensesMinor)
}

data class CategoryComparison(val category: CategoryEntity, val currentMinor: Long, val previousMinor: Long)

/** Spending added up day by day. Index 0 is everything spent on the 1st. */
data class SpendingTrend(val current: List<Long> = emptyList(), val previous: List<Long> = emptyList()) {
    fun currentOn(day: Int): Long = current.upTo(day)

    /** A shorter month keeps its final total on days it doesn't have. */
    fun previousOn(day: Int): Long = previous.upTo(day)

    private fun List<Long>.upTo(day: Int): Long = getOrNull(day - 1) ?: lastOrNull() ?: 0L
}

data class Report(
    val selectedMonth: YearMonth,
    val months: List<MonthTotals>,
    val categories: List<CategoryComparison>,
    val trend: SpendingTrend,
    /**
     * The last day both months are compared on, or null when both are complete. Comparing a month
     * that is still running with a whole one would always look like a saving.
     */
    val comparedUntilDay: Int?,
    /** Currencies that were used in these months but are not part of any number here. */
    val otherCurrencies: List<String>,
) {
    val selected: MonthTotals get() = months.firstOrNull { it.month == selectedMonth } ?: MonthTotals(selectedMonth)
    val previousMonth: YearMonth get() = selectedMonth.minusMonths(1)
    val isEmpty: Boolean get() = months.all { it.incomeMinor == 0L && it.expensesMinor == 0L }
}

/**
 * Adds [rows] up the way the dashboard does: transfers count as neither income nor spending, and
 * every fee is spending under `Fees and charges`, including the fee of a transfer.
 */
fun buildReport(
    rows: List<ReportRow>,
    categories: List<CategoryEntity>,
    currency: String,
    monthCount: Int,
    selectedMonth: YearMonth?,
    today: LocalDate,
    zoneId: ZoneId = ZoneId.systemDefault(),
): Report {
    val thisMonth = YearMonth.from(today)
    val months = (monthCount - 1L downTo 0L).map { thisMonth.minusMonths(it) }
    val selected = selectedMonth?.takeIf { it in months } ?: thisMonth
    val previous = selected.minusMonths(1)
    val untilDay = today.dayOfMonth.takeIf { selected == thisMonth && it < thisMonth.lengthOfMonth() }

    val income = mutableMapOf<YearMonth, Long>()
    val spending = mutableMapOf<YearMonth, Long>()
    val currentByCategory = mutableMapOf<String, Long>()
    val previousByCategory = mutableMapOf<String, Long>()
    val currentByDay = LongArray(selected.lengthOfMonth())
    val previousByDay = LongArray(previous.lengthOfMonth())
    val others = sortedSetOf<String>()

    fun spend(date: LocalDate, category: String, amount: Long) {
        if (amount == 0L) return
        val month = YearMonth.from(date)
        val key = category.lowercase(Locale.ROOT)
        val day = date.dayOfMonth - 1
        spending[month] = safeAdd(spending[month] ?: 0L, amount)
        if (month == selected) {
            currentByCategory[key] = safeAdd(currentByCategory[key] ?: 0L, amount)
            currentByDay[day] = safeAdd(currentByDay[day], amount)
        } else if (month == previous) {
            previousByDay[day] = safeAdd(previousByDay[day], amount)
            if (untilDay == null || date.dayOfMonth <= untilDay) {
                previousByCategory[key] = safeAdd(previousByCategory[key] ?: 0L, amount)
            }
        }
    }

    rows.forEach { row ->
        val date = Instant.ofEpochMilli(row.date).atZone(zoneId).toLocalDate()
        val month = YearMonth.from(date)
        if (row.currency != currency) {
            val counts = row.type != TransactionType.TRANSFER || row.feeAmountCents > 0L
            if (counts && (month in months || month == previous)) others += row.currency
            return@forEach
        }
        when (row.type) {
            TransactionType.EXPENSE -> spend(date, row.category, row.amount)
            TransactionType.INCOME -> income[month] = safeAdd(income[month] ?: 0L, row.amount)
            TransactionType.TRANSFER -> Unit
        }
        spend(date, FEES_CATEGORY, row.feeAmountCents)
    }

    return Report(
        selectedMonth = selected,
        months = months.map { MonthTotals(it, income[it] ?: 0L, spending[it] ?: 0L) },
        categories = categories.mapNotNull { category ->
            val key = category.name.lowercase(Locale.ROOT)
            val current = currentByCategory[key] ?: 0L
            val before = previousByCategory[key] ?: 0L
            if (current == 0L && before == 0L) null else CategoryComparison(category, current, before)
        }.sortedWith(
            compareByDescending<CategoryComparison> { it.currentMinor }
                .thenByDescending { it.previousMinor }
                .thenBy { it.category.name },
        ),
        trend = SpendingTrend(
            current = currentByDay.runningTotal().take(untilDay ?: selected.lengthOfMonth()),
            previous = previousByDay.runningTotal(),
        ),
        comparedUntilDay = untilDay,
        otherCurrencies = others.toList(),
    )
}

private fun LongArray.runningTotal(): List<Long> {
    var total = 0L
    return map { amount -> safeAdd(total, amount).also { total = it } }
}

data class ReportsUiState(
    val isLoading: Boolean = true,
    val currency: String = DEFAULT_CURRENCY,
    val monthCount: Int = 6,
    val report: Report? = null,
    val errorMessage: String? = null,
)

/** Round values for a vertical axis, from zero to at least [maxMinor], in minor units. */
fun axisTicks(maxMinor: Long): List<Long> {
    val max = BigDecimal.valueOf(maxMinor.coerceAtLeast(100L), 2)
    val roughStep = max.divide(BigDecimal(3), 10, RoundingMode.HALF_UP)
    val magnitude = BigDecimal.ONE.scaleByPowerOfTen(roughStep.precision() - roughStep.scale() - 1)
    val step = listOf("1", "2", "2.5", "5", "10")
        .map { BigDecimal(it).multiply(magnitude) }
        .first { it >= roughStep }
    val count = max.divide(step, 0, RoundingMode.CEILING).toInt()
    return (0..count).map {
        step.multiply(BigDecimal(it)).movePointRight(2)
            .min(BigDecimal.valueOf(Long.MAX_VALUE)).toLong()
    }
}

/** `0`, `2,500`, or `25K` and `1.5M` once the axis reaches ten thousand. */
fun axisLabel(valueMinor: Long, maxMinor: Long): String {
    val value = BigDecimal.valueOf(valueMinor, 2)
    val symbols = DecimalFormatSymbols(Locale.ENGLISH)
    val (divisor, suffix) = when {
        value.signum() == 0 || maxMinor < 10_000_00L -> 1L to ""
        maxMinor < 1_000_000_00L -> 1_000L to "K"
        maxMinor < 1_000_000_000_00L -> 1_000_000L to "M"
        else -> 1_000_000_000L to "B"
    }
    return DecimalFormat("#,##0.##", symbols)
        .format(value.divide(BigDecimal(divisor), 2, RoundingMode.HALF_UP)) + suffix
}
