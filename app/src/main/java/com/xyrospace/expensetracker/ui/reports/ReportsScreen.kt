package com.xyrospace.expensetracker.ui.reports

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.xyrospace.expensetracker.ui.components.CategoryAvatar
import com.xyrospace.expensetracker.ui.home.displayName
import com.xyrospace.expensetracker.ui.home.formatMoney
import com.xyrospace.expensetracker.ui.home.safeSubtract
import com.xyrospace.expensetracker.ui.navigation.LocalBottomBarSpace
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// Blue and orange stay apart for color-blind readers in both themes; green and red do not.
private val IncomeColor = Color(0xFF2A78D6)
private val SpendingColor = Color(0xFFEB6834)

private val CHART_HEIGHT = 200.dp
private val AXIS_LABEL_WIDTH = 44.dp

private val shortMonth = DateTimeFormatter.ofPattern("MMM", Locale.getDefault())
private val longMonth = DateTimeFormatter.ofPattern("MMMM", Locale.getDefault())

@Composable
fun ReportsScreen(
    modifier: Modifier = Modifier,
    viewModel: ReportsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshToday()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    ReportsContent(
        state = state,
        onPeriodSelected = viewModel::selectPeriod,
        onMonthSelected = viewModel::selectMonth,
        modifier = modifier,
    )
}

@Composable
fun ReportsContent(
    state: ReportsUiState,
    onPeriodSelected: (Int) -> Unit,
    onMonthSelected: (YearMonth) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize().testTag("screen_reports")) {
        if (state.isLoading) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
            return@Box
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("reports_list"),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 16.dp,
                end = 16.dp,
                bottom = 16.dp + LocalBottomBarSpace.current,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = "Reports",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            state.errorMessage?.let { message ->
                item { Text(message, color = MaterialTheme.colorScheme.error) }
            }
            val report = state.report ?: return@LazyColumn
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    REPORT_PERIODS.forEach { months ->
                        FilterChip(
                            selected = months == state.monthCount,
                            onClick = { onPeriodSelected(months) },
                            label = { Text("$months months") },
                            modifier = Modifier.testTag("period_$months"),
                        )
                    }
                }
            }
            if (report.otherCurrencies.isNotEmpty()) {
                item {
                    Note(
                        "Amounts in ${report.otherCurrencies.joinToString()} are not included. " +
                            "Reports cover ${state.currency} only.",
                    )
                }
            }
            if (report.isEmpty) {
                item { Note("No income or spending in ${state.currency} in these months yet.") }
                return@LazyColumn
            }
            item { SectionTitle("Income and expenses") }
            item { SelectedMonthTotals(report.selected, state.currency) }
            item { MonthlyChart(report, state.currency, onMonthSelected) }
            item { Note("Tap a month to see its details below.") }

            item { SectionTitle("Spending by category") }
            item {
                Column {
                    Note(comparisonText(report))
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        LegendEntry(SpendingColor, report.selectedMonth.format(longMonth))
                        LegendEntry(MaterialTheme.colorScheme.outline, report.previousMonth.format(longMonth))
                    }
                }
            }
            if (report.categories.isEmpty()) {
                item { Note("No spending in either month.") }
            }
            val largest = report.categories.maxOfOrNull { maxOf(it.currentMinor, it.previousMinor) } ?: 0L
            items(report.categories, key = { "category-${it.category.id}" }) { comparison ->
                CategoryComparisonRow(comparison, largest, report, state.currency)
            }

            item { SectionTitle("Spending trend") }
            item { TrendSection(report, state.currency) }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

private fun comparisonText(report: Report): String {
    val current = report.selectedMonth.format(longMonth)
    val previous = report.previousMonth.format(longMonth)
    val day = report.comparedUntilDay ?: return "All of $current compared with all of $previous."
    return if (day == 1) {
        "1 $current compared with 1 $previous."
    } else {
        "1–$day $current compared with the same days of $previous."
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun LegendEntry(color: Color, label: String, value: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Spacer(Modifier.width(6.dp))
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            value?.let {
                Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** The legend of the chart below, which also carries the exact numbers of the chosen month. */
@Composable
private fun SelectedMonthTotals(totals: MonthTotals, currency: String) {
    Column(Modifier.fillMaxWidth().testTag("report_month_totals")) {
        Text(totals.month.displayName(), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f)) {
                LegendEntry(IncomeColor, "Income", formatMoney(totals.incomeMinor, currency))
            }
            Box(Modifier.weight(1f)) {
                LegendEntry(SpendingColor, "Expenses", formatMoney(totals.expensesMinor, currency))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Net ${formatMoney(totals.netMinor, currency, showSign = true)}",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun MonthlyChart(report: Report, currency: String, onMonthSelected: (YearMonth) -> Unit) {
    val largest = report.months.maxOf { maxOf(it.incomeMinor, it.expensesMinor) }
    val ticks = remember(largest) { axisTicks(largest) }
    Column {
        Box(Modifier.fillMaxWidth().height(CHART_HEIGHT)) {
            ValueAxis(ticks)
            Row(Modifier.fillMaxSize().padding(start = AXIS_LABEL_WIDTH)) {
                report.months.forEach { totals ->
                    val isSelected = totals.month == report.selectedMonth
                    val description = "${totals.month.displayName()}: income " +
                        "${formatMoney(totals.incomeMinor, currency)}, expenses " +
                        formatMoney(totals.expensesMinor, currency)
                    Canvas(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (isSelected) {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                                } else {
                                    Color.Transparent
                                },
                            )
                            .selectable(selected = isSelected) { onMonthSelected(totals.month) }
                            .semantics { contentDescription = description }
                            .testTag("month_${totals.month}"),
                    ) {
                        val gap = 2.dp.toPx()
                        val barWidth = ((size.width * 0.7f - gap) / 2f).coerceIn(2f, 24.dp.toPx())
                        val left = (size.width - barWidth * 2 - gap) / 2f
                        bar(left, barWidth, totals.incomeMinor, ticks.last(), IncomeColor)
                        bar(left + barWidth + gap, barWidth, totals.expensesMinor, ticks.last(), SpendingColor)
                    }
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = AXIS_LABEL_WIDTH, top = 4.dp)
                .clearAndSetSemantics {},
        ) {
            report.months.forEach { totals ->
                val isSelected = totals.month == report.selectedMonth
                Text(
                    text = totals.month.format(shortMonth),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.weight(1f).padding(horizontal = 1.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

/** A column with a rounded top that stands square on the baseline. */
private fun DrawScope.bar(left: Float, width: Float, value: Long, max: Long, color: Color) {
    if (value <= 0L) return
    val height = (size.height * (value.toDouble() / max).toFloat()).coerceIn(1.dp.toPx(), size.height)
    val corner = CornerRadius(minOf(4.dp.toPx(), width / 2f, height))
    val shape = Path().apply {
        addRoundRect(
            RoundRect(
                rect = Rect(Offset(left, size.height - height), Size(width, height)),
                topLeft = corner,
                topRight = corner,
            ),
        )
    }
    drawPath(shape, color)
}

/** Hairline gridlines with their values; the numbers are also in each mark's description. */
@Composable
private fun ValueAxis(ticks: List<Long>) {
    val measurer = rememberTextMeasurer()
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    Canvas(Modifier.fillMaxSize()) {
        ticks.forEach { tick ->
            val y = size.height * (1f - (tick.toDouble() / ticks.last()).toFloat())
            drawLine(lineColor, Offset(AXIS_LABEL_WIDTH.toPx(), y), Offset(size.width, y), 1.dp.toPx())
            val label = measurer.measure(axisLabel(tick, ticks.last()), style, maxLines = 1)
            val top = (y - label.size.height / 2f).coerceIn(0f, size.height - label.size.height)
            drawText(label, topLeft = Offset(AXIS_LABEL_WIDTH.toPx() - 6.dp.toPx() - label.size.width, top))
        }
    }
}

@Composable
private fun CategoryComparisonRow(
    comparison: CategoryComparison,
    largest: Long,
    report: Report,
    currency: String,
) {
    val previousColor = MaterialTheme.colorScheme.outline
    val difference = safeSubtract(comparison.currentMinor, comparison.previousMinor)
    val previousName = report.previousMonth.format(longMonth)
    val change = when {
        comparison.previousMinor == 0L -> "Nothing in $previousName"
        difference == 0L -> "Same as $previousName"
        difference > 0L -> "${formatMoney(difference, currency)} more than $previousName"
        else -> "${formatMoney(safeSubtract(0L, difference), currency)} less than $previousName"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .testTag("report_category_${comparison.category.name}"),
    ) {
        CategoryAvatar(category = comparison.category, size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = comparison.category.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatMoney(comparison.currentMinor, currency),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Canvas(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(14.dp)) {
                horizontalBar(0f, comparison.currentMinor, largest, SpendingColor)
                horizontalBar(8.dp.toPx(), comparison.previousMinor, largest, previousColor)
            }
            Note(change)
        }
    }
}

private fun DrawScope.horizontalBar(top: Float, value: Long, max: Long, color: Color) {
    if (value <= 0L || max <= 0L) return
    val height = 6.dp.toPx()
    val width = (size.width * (value.toDouble() / max).toFloat()).coerceIn(1.dp.toPx(), size.width)
    val corner = CornerRadius(minOf(height / 2f, width))
    val shape = Path().apply {
        addRoundRect(
            RoundRect(
                rect = Rect(Offset(0f, top), Size(width, height)),
                topRight = corner,
                bottomRight = corner,
            ),
        )
    }
    drawPath(shape, color)
}

@Composable
private fun TrendSection(report: Report, currency: String) {
    val trend = report.trend
    val lastDay = trend.current.size
    var touchedDay by remember(report.selectedMonth, lastDay) { mutableStateOf<Int?>(null) }
    val day = touchedDay ?: lastDay
    val current = trend.currentOn(day)
    val previous = trend.previousOn(day)
    val difference = safeSubtract(current, previous)
    val currentName = report.selectedMonth.format(longMonth)
    val previousName = report.previousMonth.format(longMonth)
    val summary = when {
        difference == 0L -> "The same as by day $day of $previousName."
        difference > 0L -> "${formatMoney(difference, currency)} more than by day $day of $previousName."
        else -> "${formatMoney(safeSubtract(0L, difference), currency)} less than by day $day of $previousName."
    }
    val previousColor = MaterialTheme.colorScheme.outline
    val surface = MaterialTheme.colorScheme.background
    val markerColor = MaterialTheme.colorScheme.onSurfaceVariant
    val days = maxOf(report.selectedMonth.lengthOfMonth(), report.previousMonth.lengthOfMonth())
    val ticks = remember(trend) {
        axisTicks(maxOf(trend.current.lastOrNull() ?: 0L, trend.previous.lastOrNull() ?: 0L))
    }

    Column {
        Note("Everything spent since the 1st, by day $day. Touch the chart to choose a day.")
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().testTag("trend_values")) {
            Box(Modifier.weight(1f)) {
                LegendEntry(SpendingColor, currentName, formatMoney(current, currency))
            }
            Box(Modifier.weight(1f)) {
                LegendEntry(previousColor, previousName, formatMoney(previous, currency))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(summary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("trend_summary"))
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(CHART_HEIGHT)) {
            ValueAxis(ticks)
            Canvas(
                Modifier
                    .fillMaxSize()
                    .padding(start = AXIS_LABEL_WIDTH)
                    .semantics {
                        contentDescription = "Spending by day $day: $currentName " +
                            "${formatMoney(current, currency)}, $previousName ${formatMoney(previous, currency)}"
                    }
                    .testTag("trend_chart")
                    .pointerInput(days, lastDay) {
                        detectTapGestures { touchedDay = dayAt(it.x, size.width, days, lastDay) }
                    }
                    .pointerInput(days, lastDay) {
                        detectHorizontalDragGestures { change, _ ->
                            touchedDay = dayAt(change.position.x, size.width, days, lastDay)
                        }
                    },
            ) {
                fun point(index: Int, value: Long) = Offset(
                    x = size.width * index / (days - 1),
                    y = size.height * (1f - (value.toDouble() / ticks.last()).toFloat()),
                )
                fun line(values: List<Long>) = Path().apply {
                    values.forEachIndexed { index, value ->
                        val point = point(index, value)
                        if (index == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
                    }
                }
                val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawPath(line(trend.previous), previousColor, style = stroke)
                if (trend.current.size > 1) {
                    val area = line(trend.current).apply {
                        lineTo(point(lastDay - 1, 0L).x, size.height)
                        lineTo(0f, size.height)
                        close()
                    }
                    drawPath(area, SpendingColor.copy(alpha = 0.1f))
                    drawPath(line(trend.current), SpendingColor, style = stroke)
                }
                val x = point(day - 1, 0L).x
                if (touchedDay != null) {
                    drawLine(markerColor, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    drawDot(point(day - 1, previous), previousColor, surface)
                }
                drawDot(point(day - 1, current), SpendingColor, surface)
            }
        }
        DayAxis(days)
    }
}

private fun dayAt(x: Float, width: Int, days: Int, lastDay: Int): Int =
    ((x / width.coerceAtLeast(1)) * (days - 1)).roundToInt().plus(1).coerceIn(1, lastDay)

private fun DrawScope.drawDot(center: Offset, color: Color, ring: Color) {
    drawCircle(ring, 6.dp.toPx(), center)
    drawCircle(color, 4.dp.toPx(), center)
}

@Composable
private fun DayAxis(days: Int) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    Canvas(Modifier.fillMaxWidth().padding(start = AXIS_LABEL_WIDTH, top = 4.dp).height(16.dp)) {
        listOf(1, 10, 20, days).forEach { day ->
            val label = measurer.measure("$day", style, maxLines = 1)
            val x = size.width * (day - 1) / (days - 1) - label.size.width / 2f
            drawText(label, topLeft = Offset(x.coerceIn(0f, abs(size.width - label.size.width)), 0f))
        }
    }
}
