package com.xyrospace.expensetracker.ui.reports

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import com.xyrospace.expensetracker.data.local.DefaultCategories
import com.xyrospace.expensetracker.data.local.ReportRow
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.ui.theme.ExpenseTrackerTheme
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test

class ReportsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val today = LocalDate.of(2026, 3, 10)
    private var months by mutableStateOf(6)
    private var selected by mutableStateOf<YearMonth?>(null)

    private fun row(date: String, amount: Long, type: TransactionType = TransactionType.EXPENSE) = ReportRow(
        LocalDate.parse(date).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        type, "Food", "KES", amount, 0L,
    )

    private fun show(rows: List<ReportRow>) = composeRule.setContent {
        ExpenseTrackerTheme {
            ReportsContent(
                state = ReportsUiState(
                    isLoading = false,
                    monthCount = months,
                    report = buildReport(
                        rows,
                        DefaultCategories.all.mapIndexed { index, it -> it.copy(id = index + 1L) },
                        "KES", months, selected, today,
                    ),
                ),
                onPeriodSelected = { months = it },
                onMonthSelected = { selected = it },
            )
        }
    }

    private fun waitUntilSelected(tag: String) = composeRule.waitUntil(5_000) {
        composeRule.onAllNodes(hasTestTag(tag) and isSelected()).fetchSemanticsNodes().size == 1
    }

    private fun scrollTo(tag: String) =
        composeRule.onNodeWithTag("reports_list").performScrollToNode(hasTestTag(tag))

    @Test
    fun choosingAMonthChangesEverySection() {
        show(
            listOf(
                row("2026-03-01", 100_000, TransactionType.INCOME),
                row("2026-03-02", 30_000),
                row("2026-02-02", 10_000),
                row("2026-01-02", 4_000),
            ),
        )
        composeRule.onNodeWithTag("month_2026-03").assertIsSelected()
        composeRule.onNodeWithTag("report_month_totals")
            .assert(hasAnyDescendant(hasText("KES\u00A0300.00")))

        composeRule.onNodeWithTag("month_2026-02").performClick()
        waitUntilSelected("month_2026-02")
        scrollTo("report_category_Food")
        composeRule.onNodeWithTag("report_category_Food")
            .assertTextContains("KES\u00A060.00 more than January")
    }

    @Test
    fun touchingTheTrendShowsThatDay() {
        show(listOf(row("2026-03-02", 30_000), row("2026-02-05", 50_000)))
        scrollTo("trend_summary")
        composeRule.onNodeWithTag("trend_summary")
            .assertTextContains("KES\u00A0200.00 less than by day 10 of February.")
        scrollTo("trend_chart")
        composeRule.onNodeWithTag("trend_chart").performTouchInput { click(centerLeft) }
        composeRule.onNodeWithTag("reports_list")
            .performScrollToNode(hasText("The same as by day 1 of February."))
    }

    @Test
    fun everyPeriodFitsAndNoTransactionsMeansNoCharts() {
        show(emptyList())
        composeRule.onNodeWithText("No income or spending in KES in these months yet.").assertExists()
        listOf(3, 12).forEach {
            composeRule.onNodeWithTag("period_$it").performClick()
            waitUntilSelected("period_$it")
        }
        composeRule.onNodeWithTag("month_2026-03").assertDoesNotExist()
    }
}
