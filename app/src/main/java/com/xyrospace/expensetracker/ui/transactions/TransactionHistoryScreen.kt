package com.xyrospace.expensetracker.ui.transactions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordEntity
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.ui.components.CategoryAvatar
import com.xyrospace.expensetracker.ui.components.incomeAmountColor
import com.xyrospace.expensetracker.ui.home.formatKes
import com.xyrospace.expensetracker.ui.navigation.LocalBottomBarSpace
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
fun TransactionHistoryScreen(
    onTransactionClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    TransactionHistoryContent(
        state = state,
        onSearchQueryChange = viewModel::onSearchQueryChange,
        onClearSearch = viewModel::clearSearch,
        onDateFilterChange = viewModel::setDateFilter,
        onCustomDateRangeChange = viewModel::setCustomDateRange,
        onCategoryChange = viewModel::setCategory,
        onTypeChange = viewModel::setType,
        onResetFilters = viewModel::resetFilters,
        onRetry = viewModel::retry,
        onResolveReview = viewModel::resolveReviewRecord,
        onClearReviewError = viewModel::clearReviewError,
        onTransactionClick = onTransactionClick,
        modifier = modifier,
    )
}

@Composable
fun TransactionHistoryContent(
    state: HistoryUiState,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onDateFilterChange: (HistoryDateFilter) -> Unit,
    onCustomDateRangeChange: (LocalDate, LocalDate) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onTypeChange: (TransactionType?) -> Unit,
    onResetFilters: () -> Unit,
    onRetry: () -> Unit,
    onResolveReview: (MpesaReviewRecordEntity, TransactionType, Long) -> Unit,
    onClearReviewError: () -> Unit,
    onTransactionClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pickerStep by remember { mutableStateOf(DatePickerStep.NONE) }
    var pendingStart by remember { mutableStateOf<LocalDate?>(null) }
    val today = remember { LocalDate.now() }

    Column(modifier = modifier.fillMaxSize().testTag("screen_history")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Transactions",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(12.dp))
            SearchField(
                query = state.searchQuery,
                onQueryChange = onSearchQueryChange,
                onClear = onClearSearch,
            )
            Spacer(Modifier.height(8.dp))
            FilterChipRow(
                state = state,
                onSelectDateFilter = { filter ->
                    if (filter == HistoryDateFilter.CUSTOM) {
                        pendingStart = state.filters.customStart ?: today
                        pickerStep = DatePickerStep.START
                    } else {
                        onDateFilterChange(filter)
                    }
                },
                onCategoryChange = onCategoryChange,
                onTypeChange = onTypeChange,
                onResetFilters = onResetFilters,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = when {
                        state.isLoading && state.groups.isEmpty() -> "Loading transactions…"
                        state.resultCount == 1 -> "1 transaction"
                        else -> "${state.resultCount} transactions"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.searchQuery.isNotBlank()) {
                    TextButton(onClick = onClearSearch, modifier = Modifier.testTag("history_clear_search")) {
                        Text("Clear search")
                    }
                }
            }
        }

        if (state.isLoading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        when {
            state.errorMessage != null -> {
                MessageState(
                    title = "Couldn't load transactions",
                    body = state.errorMessage,
                    actionLabel = "Try again",
                    onAction = onRetry,
                )
            }
            state.isEmpty && !state.hasReviewItems -> {
                MessageState(
                    title = if (state.hasActiveCriteria) "No matching transactions" else "No transactions yet",
                    body = if (state.hasActiveCriteria) {
                        "Try a different search term or adjust your filters."
                    } else {
                        "Transactions you add or import will appear here."
                    },
                    actionLabel = if (state.hasActiveCriteria) "Clear search and filters" else null,
                    onAction = {
                        onClearSearch()
                        onResetFilters()
                    },
                    modifier = Modifier.testTag("history_empty_state"),
                )
            }
            else -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (state.hasReviewItems) {
                        ReviewSection(
                            state = state,
                            onResolve = onResolveReview,
                            onClearError = onClearReviewError,
                        )
                    }
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("history_list"),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            bottom = 24.dp + LocalBottomBarSpace.current,
                        ),
                    ) {
                        state.groups.forEach { group ->
                            item(key = "date-${group.date}") {
                                Text(
                                    text = group.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.background)
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                            items(group.transactions, key = { "transaction-${it.id}" }) { transaction ->
                                TransactionRow(
                                    transaction = transaction,
                                    category = state.categories.firstOrNull {
                                        it.name.equals(transaction.category, ignoreCase = true)
                                    },
                                    onClick = { onTransactionClick(transaction.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (pickerStep != DatePickerStep.NONE) {
        val initialDate = when (pickerStep) {
            DatePickerStep.START -> pendingStart ?: today
            DatePickerStep.END -> state.filters.customEnd ?: pendingStart ?: today
            DatePickerStep.NONE -> today
        }
        // A new key per step so the picker starts from the relevant date each time.
        androidx.compose.runtime.key(pickerStep) {
            LocalDatePickerDialog(
                initialDate = initialDate,
                minimumDate = if (pickerStep == DatePickerStep.END) pendingStart else null,
                onDismiss = {
                    pickerStep = DatePickerStep.NONE
                    pendingStart = null
                },
                onConfirm = { selected ->
                    if (pickerStep == DatePickerStep.START) {
                        pendingStart = selected
                        pickerStep = DatePickerStep.END
                    } else {
                        val start = pendingStart
                        if (start != null && !start.isAfter(selected)) {
                            onCustomDateRangeChange(start, selected)
                        }
                        pickerStep = DatePickerStep.NONE
                        pendingStart = null
                    }
                },
            )
        }
    }
}

private enum class DatePickerStep { NONE, START, END }

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().testTag("history_search"),
        singleLine = true,
        placeholder = { Text("Search recipient, note, category or code") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = onClear, modifier = Modifier.testTag("history_search_clear")) {
                    Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                }
            }
        },
        shape = RoundedCornerShape(14.dp),
    )
}

@Composable
private fun FilterChipRow(
    state: HistoryUiState,
    onSelectDateFilter: (HistoryDateFilter) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onTypeChange: (TransactionType?) -> Unit,
    onResetFilters: () -> Unit,
) {
    var dateMenuOpen by remember { mutableStateOf(false) }
    var categoryMenuOpen by remember { mutableStateOf(false) }
    var typeMenuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            FilterChip(
                selected = state.filters.dateFilter != HistoryDateFilter.ALL,
                onClick = { dateMenuOpen = true },
                label = { Text(state.filters.dateFilterSummary()) },
                leadingIcon = {
                    Icon(Icons.Filled.CalendarToday, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                modifier = Modifier.testTag("history_filter_date"),
            )
            DropdownMenu(expanded = dateMenuOpen, onDismissRequest = { dateMenuOpen = false }) {
                HistoryDateFilter.entries.forEach { filter ->
                    DropdownMenuItem(
                        text = { Text(filter.label) },
                        onClick = {
                            dateMenuOpen = false
                            onSelectDateFilter(filter)
                        },
                        leadingIcon = {
                            if (state.filters.dateFilter == filter) {
                                Icon(Icons.Filled.Check, contentDescription = null)
                            }
                        },
                    )
                }
            }
        }

        Box {
            FilterChip(
                selected = state.filters.category != null,
                onClick = { categoryMenuOpen = true },
                label = { Text(state.filters.category ?: "All categories") },
                leadingIcon = {
                    Icon(Icons.Filled.Category, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                modifier = Modifier.testTag("history_filter_category"),
            )
            DropdownMenu(expanded = categoryMenuOpen, onDismissRequest = { categoryMenuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("All categories") },
                    onClick = {
                        categoryMenuOpen = false
                        onCategoryChange(null)
                    },
                    leadingIcon = {
                        if (state.filters.category == null) {
                            Icon(Icons.Filled.Check, contentDescription = null)
                        }
                    },
                )
                state.categories.forEach { category ->
                    DropdownMenuItem(
                        text = { Text(category.name) },
                        onClick = {
                            categoryMenuOpen = false
                            onCategoryChange(category.name)
                        },
                        leadingIcon = {
                            if (state.filters.category.equals(category.name, ignoreCase = true)) {
                                Icon(Icons.Filled.Check, contentDescription = null)
                            }
                        },
                    )
                }
            }
        }

        Box {
            FilterChip(
                selected = state.filters.type != null,
                onClick = { typeMenuOpen = true },
                label = {
                    Text(state.filters.type?.let(::transactionTypeLabel) ?: "All types")
                },
                leadingIcon = {
                    Icon(Icons.Filled.SwapVert, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                modifier = Modifier.testTag("history_filter_type"),
            )
            DropdownMenu(expanded = typeMenuOpen, onDismissRequest = { typeMenuOpen = false }) {
                listOf<TransactionType?>(null, TransactionType.EXPENSE, TransactionType.INCOME, TransactionType.TRANSFER)
                    .forEach { type ->
                        DropdownMenuItem(
                            text = { Text(type?.let(::transactionTypeLabel) ?: "All types") },
                            onClick = {
                                typeMenuOpen = false
                                onTypeChange(type)
                            },
                            leadingIcon = {
                                if (state.filters.type == type) {
                                    Icon(Icons.Filled.Check, contentDescription = null)
                                }
                            },
                        )
                    }
            }
        }

        if (state.filters.hasActiveFilters) {
            TextButton(onClick = onResetFilters, modifier = Modifier.testTag("history_reset_filters")) {
                Text("Reset")
            }
        }
    }
}

@Composable
private fun TransactionRow(
    transaction: TransactionEntity,
    category: CategoryEntity?,
    onClick: () -> Unit,
) {
    val amountColor = when (transaction.type) {
        TransactionType.EXPENSE -> MaterialTheme.colorScheme.error
        TransactionType.INCOME -> incomeAmountColor()
        TransactionType.TRANSFER -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("transaction_row_${transaction.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryAvatar(category = category, size = 42.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = transaction.recipient?.takeIf { it.isNotBlank() } ?: transaction.category,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    // The kind label makes a bank transfer or a Ziidi movement recognisable at a
                    // glance; it is built from the stored message type, never from message text.
                    text = listOfNotNull(
                        transactionKindLabel(transaction),
                        transaction.category,
                    ).distinct().joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (transaction.isReversed) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Reversed",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("transaction_reversed_${transaction.id}"),
                    )
                }
                if (transaction.needsReview || transaction.hasAmbiguousReversalFee) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        Icons.Filled.WarningAmber,
                        contentDescription = if (transaction.hasAmbiguousReversalFee) {
                            "Fee needs review"
                        } else {
                            "Needs review"
                        },
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            val feeText = feeCaption(transaction)
            if (feeText != null) {
                Text(
                    text = feeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("transaction_fee_${transaction.id}"),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = formatHistoryAmount(
                    transaction.type,
                    displayedPrincipalCents(transaction),
                    transaction.currency,
                ),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = amountColor,
                maxLines = 1,
            )
            Text(
                text = formatTransactionTime(transaction.date),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Notices that could not be classified, plus reversals whose original transaction has not been
 * imported yet. Both are deliberately outside every financial total until they are resolved.
 */
@Composable
private fun ReviewSection(
    state: HistoryUiState,
    onResolve: (MpesaReviewRecordEntity, TransactionType, Long) -> Unit,
    onClearError: () -> Unit,
) {
    var pendingRecord by remember { mutableStateOf<MpesaReviewRecordEntity?>(null) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("history_review_section"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Needs review", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "These M-Pesa and bank notices were not recognised, or two providers " +
                    "disagreed about the same movement. They are excluded from your totals until " +
                    "you resolve them, and no message text is ever stored.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.pendingReversals.forEach { pending ->
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Reversal of ${pending.referencedCode}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("pending_reversal_${pending.referencedCode}"),
                        )
                        Text(
                            text = "The original transaction has not arrived yet. It will be " +
                                "marked reversed automatically when it does.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            state.reviewRecords.forEach { record ->
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = record.transactionCode ?: "No transaction code",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("review_record_${record.id}"),
                        )
                        Text(
                            text = buildString {
                                append(reviewReasonLabel(record.reason))
                                append(" · ")
                                append(if (record.amountCents != null) {
                                    formatKes(record.amountCents)
                                } else {
                                    "Amount not stated"
                                })
                                append(" · ")
                                append(formatTransactionTime(record.receivedAt))
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = { pendingRecord = record },
                        enabled = !state.isResolvingReview,
                        modifier = Modifier.testTag("review_resolve_${record.id}"),
                    ) {
                        Text("Resolve")
                    }
                }
            }

            state.reviewError?.let { error ->
                Spacer(Modifier.height(8.dp))
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }

    pendingRecord?.let { record ->
        ResolveReviewDialog(
            record = record,
            isResolving = state.isResolvingReview,
            onConfirm = { type, amountCents ->
                pendingRecord = null
                onResolve(record, type, amountCents)
            },
            onDismiss = {
                pendingRecord = null
                onClearError()
            },
        )
    }
}

@Composable
private fun ResolveReviewDialog(
    record: MpesaReviewRecordEntity,
    isResolving: Boolean,
    onConfirm: (TransactionType, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var amountInput by remember(record.id) {
        mutableStateOf(record.amountCents?.let(::minorUnitsToInput) ?: "")
    }
    var type by remember(record.id) { mutableStateOf(TransactionType.EXPENSE) }
    var amountError by remember(record.id) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isResolving) onDismiss() },
        title = { Text("Resolve this notice") },
        text = {
            Column {
                Text(
                    text = "Tell the app what this M-Pesa notice was. Only the details you " +
                        "enter are saved.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(TransactionType.EXPENSE, TransactionType.INCOME, TransactionType.TRANSFER)
                        .forEach { option ->
                            FilterChip(
                                selected = type == option,
                                onClick = { if (!isResolving) type = option },
                                label = { Text(transactionTypeLabel(option)) },
                            )
                        }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = amountInput,
                    onValueChange = {
                        amountInput = it
                        amountError = null
                    },
                    label = { Text("Amount (KES)") },
                    isError = amountError != null,
                    supportingText = amountError?.let { { Text(it) } },
                    singleLine = true,
                    enabled = !isResolving,
                    modifier = Modifier.fillMaxWidth().testTag("review_amount_input"),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when (val parsed = parseKesAmount(amountInput)) {
                        is ParsedAmount.Valid -> onConfirm(type, parsed.minorUnits)
                        is ParsedAmount.Invalid -> amountError = parsed.message
                    }
                },
                enabled = !isResolving,
                modifier = Modifier.testTag("review_confirm"),
            ) {
                Text(if (isResolving) "Saving…" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isResolving, modifier = Modifier.testTag("review_cancel")) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun MessageState(
    title: String,
    body: String,
    actionLabel: String?,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.ReceiptLong,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (actionLabel != null) {
            Spacer(Modifier.height(16.dp))
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalDatePickerDialog(
    initialDate: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
    minimumDate: LocalDate? = null,
) {
    val selectableDates = remember(minimumDate) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                minimumDate == null ||
                    Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate() >= minimumDate

            override fun isSelectableYear(year: Int): Boolean =
                minimumDate == null || year >= minimumDate.year
        }
    }
    val pickerState = androidx.compose.material3.rememberDatePickerState(
        initialSelectedDateMillis = initialDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = selectableDates,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = pickerState.selectedDateMillis != null,
                onClick = {
                    val millis = pickerState.selectedDateMillis ?: return@TextButton
                    onConfirm(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                },
            ) { Text("OK") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    ) {
        DatePicker(state = pickerState, showModeToggle = false)
    }
}
