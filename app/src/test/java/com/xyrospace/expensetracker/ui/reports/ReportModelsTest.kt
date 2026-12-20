package com.xyrospace.expensetracker.ui.reports

import com.xyrospace.expensetracker.data.local.DefaultCategories
import com.xyrospace.expensetracker.data.local.ReportRow
import com.xyrospace.expensetracker.data.model.TransactionType
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportModelsTest {
    private val zone = ZoneId.of("Africa/Nairobi")
    private val today = LocalDate.of(2026, 3, 10)

    private fun row(
        date: String,
        amount: Long,
        category: String = "Food",
        type: TransactionType = TransactionType.EXPENSE,
        currency: String = "KES",
        fee: Long = 0L,
    ) = ReportRow(
        date = LocalDate.parse(date).atTime(0, 30).atZone(zone).toInstant().toEpochMilli(),
        type = type,
        category = category,
        currency = currency,
        amount = amount,
        feeAmountCents = fee,
    )

    private fun report(
        rows: List<ReportRow>,
        months: Int = 3,
        selected: YearMonth? = null,
        currency: String = "KES",
        on: LocalDate = today,
    ) = buildReport(rows, DefaultCategories.all, currency, months, selected, on, zone)

    @Test
    fun monthsAddUpIncomeSpendingAndFeesButNeverTransfers() {
        val report = report(
            listOf(
                row("2026-01-31", 100),
                row("2026-02-01", 200),
                row("2026-03-01", 5_000, type = TransactionType.INCOME, category = "Other"),
                row("2026-03-02", 700, type = TransactionType.TRANSFER, category = "Self transfer", fee = 30),
                row("2025-12-31", 999),
            ),
        )

        assertEquals(
            listOf(
                MonthTotals(YearMonth.of(2026, 1), 0, 100),
                MonthTotals(YearMonth.of(2026, 2), 0, 200),
                MonthTotals(YearMonth.of(2026, 3), 5_000, 30),
            ),
            report.months,
        )
        assertEquals(4_970L, report.selected.netMinor)
        assertEquals("Fees and charges", report.categories.first().category.name)
    }

    @Test
    fun aRunningMonthIsComparedWithTheSameDaysOfTheMonthBefore() {
        val report = report(
            listOf(
                row("2026-03-10", 300),
                row("2026-02-10", 100),
                row("2026-02-11", 900),
                row("2026-02-05", 50, category = "Transport"),
            ),
        )

        assertEquals(10, report.comparedUntilDay)
        assertEquals(
            listOf(Triple("Food", 300L, 100L), Triple("Transport", 0L, 50L)),
            report.categories.map { Triple(it.category.name, it.currentMinor, it.previousMinor) },
        )
        assertEquals(10, report.trend.current.size)
        assertEquals(300L, report.trend.currentOn(10))
        assertEquals(150L, report.trend.previousOn(10))
        assertEquals(1_050L, report.trend.previousOn(31))
    }

    @Test
    fun aFinishedMonthIsComparedWithTheWholeMonthBefore() {
        val rows = listOf(row("2026-02-28", 300), row("2026-01-31", 100))
        val february = report(rows, selected = YearMonth.of(2026, 2))
        assertNull(february.comparedUntilDay)
        assertEquals(100L, february.categories.single().previousMinor)
        // On its last day a month is complete too.
        assertNull(report(rows, on = LocalDate.of(2026, 2, 28)).comparedUntilDay)
    }

    @Test
    fun theFirstMonthOfTheChartStillHasAMonthToCompareWith() {
        val report = report(
            listOf(row("2026-01-05", 10), row("2025-12-05", 20)),
            selected = YearMonth.of(2026, 1),
        )
        assertEquals(20L, report.categories.single().previousMinor)
    }

    @Test
    fun aMonthOutsideTheChosenPeriodFallsBackToThisMonth() {
        assertEquals(YearMonth.of(2026, 3), report(emptyList(), selected = YearMonth.of(2025, 6)).selectedMonth)
        assertEquals(12, report(emptyList(), months = 12).months.size)
        assertTrue(report(emptyList()).isEmpty)
    }

    @Test
    fun otherCurrenciesAreNamedAndLeftOut() {
        val rows = listOf(
            row("2026-03-01", 100),
            row("2026-03-01", 5_000, currency = "USD"),
            row("2026-03-01", 5_000, currency = "EUR", type = TransactionType.TRANSFER),
        )
        assertEquals(100L, report(rows).selected.expensesMinor)
        assertEquals(listOf("USD"), report(rows).otherCurrencies)
        assertEquals(5_000L, report(rows, currency = "USD").selected.expensesMinor)
        assertEquals(listOf("KES"), report(rows, currency = "USD").otherCurrencies)
    }

    @Test
    fun axisTicksAreRoundAndCoverTheLargestValue() {
        assertEquals(listOf(0L, 50L, 100L), axisTicks(0))
        listOf(1L, 99L, 12_345L, 999_999L, 1_000_000L, 4_567_800L, 98_765_432_100L, Long.MAX_VALUE).forEach {
            val ticks = axisTicks(it)
            assertEquals(0L, ticks.first())
            assertTrue("$it $ticks", ticks.last() >= it && ticks.size in 3..5)
            assertEquals(ticks, ticks.distinct().sorted())
        }
        assertEquals(listOf("0", "5K", "10K", "15K"), axisTicks(1_500_000).map { axisLabel(it, 1_500_000) })
        assertEquals("2,500", axisLabel(250_000, 500_000))
        assertEquals("1.5M", axisLabel(150_000_000, 150_000_000))
    }
}
