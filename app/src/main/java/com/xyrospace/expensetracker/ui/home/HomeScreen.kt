package com.xyrospace.expensetracker.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.automirrored.filled.ArrowLeft
import androidx.compose.material.icons.automirrored.filled.ArrowRight
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.hilt.navigation.compose.hiltViewModel
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.ui.components.CategoryAvatar
import com.xyrospace.expensetracker.ui.components.categoryTint
import com.xyrospace.expensetracker.ui.components.incomeAmountColor
import com.xyrospace.expensetracker.ui.navigation.LocalBottomBarSpace
import java.time.YearMonth

@Composable
fun HomeScreen(
    onViewAll: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    // Route-level tag, matching screen_history / screen_add / screen_reports / screen_settings.
    Box(modifier = modifier.fillMaxSize().testTag("screen_home")) {
        HomeDashboardContent(
            state = state,
            onPreviousMonth = viewModel::selectPreviousMonth,
            onNextMonth = viewModel::selectNextMonth,
            onViewAll = onViewAll,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
fun HomeDashboardContent(
    state: HomeDashboardUiState,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onViewAll: () -> Unit,
    modifier: Modifier = Modifier,
    today: YearMonth = YearMonth.now(),
) {
    if (state.isLoading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("home_dashboard_list"),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp,
            top = 16.dp,
            end = 16.dp,
            bottom = 16.dp + LocalBottomBarSpace.current,
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            MonthSelector(
                month = state.selectedMonth,
                canGoNext = state.selectedMonth < today,
                onPrevious = onPreviousMonth,
                onNext = onNextMonth,
            )
        }
        item {
            SummaryCards(
                income = state.incomeMinor,
                expenses = state.expensesMinor,
                net = state.netIncomeMinor,
                currency = state.currency,
            )
        }
        if (state.otherCurrencies.isNotEmpty()) {
            item { OtherCurrenciesCard(state.otherCurrencies, state.currency) }
        }
        if (state.uncategorizedReviewCount > 0) {
            item { ReviewBanner(state.uncategorizedReviewCount) }
        }
        item {
            SectionTitle("Spending breakdown")
            Spacer(Modifier.height(8.dp))
            SpendingDonut(
                categories = state.categorySpending,
                totalExpenses = state.expensesMinor,
                currency = state.currency,
            )
        }
        if (state.categorySpending.isNotEmpty()) {
            item { SectionTitle("By category") }
            // Keys are namespaced: a category id and a transaction id can both be 1, and raw
            // ids in one LazyColumn would collide at runtime.
            items(state.categorySpending, key = { "category-${it.category.id}" }) { spending ->
                CategorySpendingRow(spending, state.currency)
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SectionTitle("Recent transactions")
                OutlinedButton(onClick = onViewAll) { Text("View all") }
            }
        }
        if (state.recentTransactions.isEmpty()) {
            item {
                Text(
                    text = if (state.isEmptyMonth) "No financial activity for ${state.selectedMonth.displayName()}." else "No transactions for ${state.selectedMonth.displayName()}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        } else {
            items(state.recentTransactions, key = { "transaction-${it.id}" }) { transaction ->
                RecentTransactionRow(transaction, state.categories)
            }
        }
        state.errorMessage?.let { message ->
            item {
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun MonthSelector(
    month: YearMonth,
    canGoNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Overview", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowLeft, contentDescription = "Previous month")
            }
            Text(
                month.displayName(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            IconButton(
                onClick = onNext,
                enabled = canGoNext,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowRight, contentDescription = "Next month")
            }
        }
    }
}

@Composable
private fun SummaryCards(income: Long, expenses: Long, net: Long, currency: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        SummaryCard("Net income", net, currency, Modifier.weight(1f), kind = SummaryKind.NET)
        SummaryCard("Income", income, currency, Modifier.weight(1f), kind = SummaryKind.INCOME)
        SummaryCard("Expenses", expenses, currency, Modifier.weight(1f), kind = SummaryKind.EXPENSE)
    }
}

@Composable
private fun OtherCurrenciesCard(totals: List<OtherCurrencyTotal>, mainCurrency: String) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("home_other_currencies"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("Other currencies", style = MaterialTheme.typography.labelMedium)
            totals.forEach { total ->
                if (total.expensesMinor > 0L) {
                    Text(
                        "${formatMoney(total.expensesMinor, total.currency)} spent",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (total.incomeMinor > 0L) {
                    Text(
                        "${formatMoney(total.incomeMinor, total.currency)} received",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Text(
                "Not included in the $mainCurrency totals or the breakdown.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private enum class SummaryKind { NET, INCOME, EXPENSE }

@Composable
private fun SummaryCard(
    label: String,
    amount: Long,
    currency: String,
    modifier: Modifier,
    kind: SummaryKind,
) {
    val amountColor = when {
        kind != SummaryKind.NET -> MaterialTheme.colorScheme.onSurface
        amount > 0L -> incomeAmountColor()
        amount < 0L -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val icon = when (kind) {
        SummaryKind.NET -> Icons.Filled.AccountBalanceWallet
        SummaryKind.INCOME -> Icons.AutoMirrored.Filled.TrendingUp
        SummaryKind.EXPENSE -> Icons.AutoMirrored.Filled.TrendingDown
    }
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 14.dp)) {
            Icon(icon, contentDescription = null, tint = amountColor, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(8.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                formatMoney(amount, currency, showSign = kind == SummaryKind.NET),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = amountColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ReviewBanner(count: Int) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.width(12.dp))
            Text(
                "$count transaction${if (count == 1) "" else "s"} need${if (count == 1) "s" else ""} category review",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
    }
}

@Composable
private fun SpendingDonut(
    categories: List<DashboardCategorySpending>,
    totalExpenses: Long,
    currency: String,
) {
    val distribution = if (categories.isEmpty()) "No expense spending this month" else categories.joinToString {
        "${it.category.name}: ${formatPercentage(it.percentageBasisPoints)}"
    }
    val emptyTrackColor = MaterialTheme.colorScheme.surfaceVariant
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .semantics { contentDescription = "Monthly spending distribution. $distribution" },
        contentAlignment = Alignment.Center,
    ) {
        val tints = categories.map { categoryTint(it.category) }
        Canvas(Modifier.fillMaxSize()) {
            val strokeWidth = 24.dp.toPx()
            val diameter = minOf(size.width, size.height)
            val topLeft = androidx.compose.ui.geometry.Offset(
                (size.width - diameter) / 2f + strokeWidth / 2f,
                (size.height - diameter) / 2f + strokeWidth / 2f,
            )
            val arcSize = androidx.compose.ui.geometry.Size(diameter - strokeWidth, diameter - strokeWidth)
            if (totalExpenses <= 0L || categories.isEmpty()) {
                drawArc(
                    color = emptyTrackColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(strokeWidth, cap = StrokeCap.Butt),
                )
            } else {
                var startAngle = -90f
                categories.forEachIndexed { index, item ->
                    val sweep = (item.amountMinor.toDouble() / totalExpenses.toDouble() * 360.0).toFloat()
                    if (sweep > 0f) {
                        drawArc(
                            color = tints[index],
                            startAngle = startAngle,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(strokeWidth, cap = StrokeCap.Butt),
                        )
                        startAngle += sweep
                    }
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Total expenses", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(formatMoney(totalExpenses, currency), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CategorySpendingRow(spending: DashboardCategorySpending, currency: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryAvatar(spending.category, size = 38.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(spending.category.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(formatPercentage(spending.percentageBasisPoints), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(formatMoney(spending.amountMinor, currency), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun RecentTransactionRow(transaction: TransactionEntity, categories: List<CategoryEntity>) {
    val category = categories.firstOrNull { it.name.equals(transaction.category, ignoreCase = true) }
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val errorColor = MaterialTheme.colorScheme.error
    val (amount, tint, icon) = when (transaction.type) {
        TransactionType.INCOME -> Triple(formatMoney(transaction.amount, transaction.currency, true), incomeAmountColor(), Icons.AutoMirrored.Filled.TrendingUp)
        TransactionType.EXPENSE -> Triple("−${formatMoney(transaction.amount, transaction.currency)}", errorColor, Icons.AutoMirrored.Filled.TrendingDown)
        TransactionType.TRANSFER -> Triple(formatMoney(transaction.amount, transaction.currency), onSurfaceVariant, Icons.Filled.SwapHoriz)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (category != null) CategoryAvatar(category, size = 40.dp) else {
            Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(transaction.recipient?.takeIf { it.isNotBlank() } ?: transaction.category, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${transaction.category} · ${formatTransactionDate(transaction.date)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(amount, style = MaterialTheme.typography.bodyMedium, color = tint, fontWeight = FontWeight.SemiBold)
            Icon(icon, contentDescription = when (transaction.type) {
                TransactionType.INCOME -> "Income"
                TransactionType.EXPENSE -> "Expense"
                TransactionType.TRANSFER -> "Transfer"
            }, tint = tint, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}
