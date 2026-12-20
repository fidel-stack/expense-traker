package com.xyrospace.expensetracker.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordDao
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordEntity
import com.xyrospace.expensetracker.data.local.PendingReversalDao
import com.xyrospace.expensetracker.data.local.PendingReversalEntity
import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.data.repository.CategoryRepository
import com.xyrospace.expensetracker.data.repository.TransactionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CancellationException
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HistoryUiState(
    val searchQuery: String = "",
    val filters: TransactionHistoryFilters = TransactionHistoryFilters(),
    val groups: List<TransactionDateGroup> = emptyList(),
    val resultCount: Int = 0,
    val categories: List<CategoryEntity> = emptyList(),
    /** Unstructured notices waiting for the user to supply the missing information. */
    val reviewRecords: List<MpesaReviewRecordEntity> = emptyList(),
    /** Reversals whose original transaction has not been imported yet. */
    val pendingReversals: List<PendingReversalEntity> = emptyList(),
    val isResolvingReview: Boolean = false,
    val reviewError: String? = null,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
) {
    val isSearching: Boolean get() = searchQuery.isNotBlank()

    val isEmpty: Boolean get() = !isLoading && errorMessage == null && groups.isEmpty()

    val hasActiveCriteria: Boolean get() = filters.hasActiveFilters || isSearching

    val hasReviewItems: Boolean get() = reviewRecords.isNotEmpty() || pendingReversals.isNotEmpty()
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val transactionRepository: TransactionRepository,
    private val categoryRepository: CategoryRepository,
    private val reviewRecordDao: MpesaReviewRecordDao,
    private val pendingReversalDao: PendingReversalDao,
) : ViewModel() {

    private data class ResultState(
        val groups: List<TransactionDateGroup> = emptyList(),
        val resultCount: Int = 0,
        val isLoading: Boolean = false,
        val errorMessage: String? = null,
    )

    private data class ReviewState(
        val records: List<MpesaReviewRecordEntity> = emptyList(),
        val pending: List<PendingReversalEntity> = emptyList(),
        val isResolving: Boolean = false,
        val error: String? = null,
    )

    private val searchText = MutableStateFlow("")
    private val filters = MutableStateFlow(TransactionHistoryFilters())
    private val refreshTrigger = MutableStateFlow(0)
    private val resolving = MutableStateFlow(false)
    private val reviewError = MutableStateFlow<String?>(null)

    private val results = combine(
        searchText.debounce(300).distinctUntilChanged(),
        filters,
        refreshTrigger,
    ) { query, filter, _ ->
        query to filter
    }.flatMapLatest { (query, filter) ->
        // Resolve ranges freshly so "Today"/"This month" follow the device clock.
        val range = filter.resolveDateRange(LocalDate.now(), ZoneId.systemDefault())
        transactionRepository.observeFiltered(
            startInclusive = range?.startInclusive,
            endExclusive = range?.endExclusive,
            category = filter.category,
            type = filter.type?.storageValue,
            search = normalizedSearchTerm(query),
        ).map { transactions ->
            ResultState(
                groups = groupTransactionsByLocalDate(transactions, LocalDate.now()),
                resultCount = transactions.size,
            )
        }.onStart {
            emit(ResultState(isLoading = true))
        }.catch { error ->
            if (error is CancellationException) throw error
            emit(
                ResultState(
                    errorMessage = error.message ?: "Couldn't load your transactions.",
                ),
            )
        }
    }

    private val reviewItems = combine(
        reviewRecordDao.observeOpen(),
        pendingReversalDao.observeAll(),
        resolving,
        reviewError,
    ) { records, pending, isResolving, error ->
        ReviewState(records = records, pending = pending, isResolving = isResolving, error = error)
    }.catch { error ->
        if (error is CancellationException) throw error
        // A failure here must not take the transaction list down with it.
        emit(ReviewState())
    }

    val uiState: StateFlow<HistoryUiState> = combine(
        searchText,
        filters,
        results,
        categoryRepository.observeAll(),
        reviewItems,
    ) { query, filter, result, categories, review ->
        HistoryUiState(
            searchQuery = query,
            filters = filter,
            groups = result.groups,
            resultCount = result.resultCount,
            categories = categories,
            reviewRecords = review.records,
            pendingReversals = review.pending,
            isResolvingReview = review.isResolving,
            reviewError = review.error,
            isLoading = result.isLoading,
            errorMessage = result.errorMessage,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HistoryUiState(),
    )

    /**
     * Turns an unclassified notice into a real record using only what the user supplies. The
     * original notice is kept as metadata, so no message text is ever written to the database.
     */
    fun resolveReviewRecord(record: MpesaReviewRecordEntity, type: TransactionType, amountCents: Long) {
        if (resolving.value) return
        resolving.value = true
        reviewError.value = null
        viewModelScope.launch {
            try {
                val code = record.transactionCode
                val alreadyBooked = code?.let {
                    transactionRepository.findByExternalIdentity(it, MessageTypes.UNRECOGNIZED)
                }
                val transactionId = alreadyBooked?.id ?: transactionRepository.insert(
                    TransactionEntity(
                        amount = amountCents,
                        type = type,
                        category = UNCATEGORIZED_CATEGORY,
                        recipient = null,
                        date = record.receivedAt,
                        // Keep the originating provider, so a bank notice resolved here is not
                        // relabelled as M-Pesa.
                        source = TransactionSource.entries
                            .firstOrNull { it.storageValue == record.source }
                            ?: TransactionSource.MPESA,
                        transactionCode = code,
                        needsReview = true,
                        description = "",
                        createdTimestamp = System.currentTimeMillis(),
                        messageType = MessageTypes.UNRECOGNIZED,
                    ),
                )
                reviewRecordDao.markResolved(record.id, transactionId)
                refreshTrigger.value += 1
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reviewError.value = error.message ?: "Couldn't save this transaction. Please try again."
            } finally {
                resolving.value = false
            }
        }
    }

    fun clearReviewError() {
        reviewError.value = null
    }

    fun onSearchQueryChange(query: String) {
        searchText.value = query
    }

    fun clearSearch() {
        searchText.value = ""
    }

    fun setDateFilter(filter: HistoryDateFilter) {
        filters.value = if (filter == HistoryDateFilter.CUSTOM) {
            filters.value.copy(dateFilter = filter)
        } else {
            filters.value.copy(
                dateFilter = filter,
                customStart = null,
                customEnd = null,
            )
        }
    }

    fun setCustomDateRange(start: LocalDate, end: LocalDate) {
        if (start.isAfter(end)) return
        filters.value = filters.value.copy(
            dateFilter = HistoryDateFilter.CUSTOM,
            customStart = start,
            customEnd = end,
        )
    }

    fun setCategory(category: String?) {
        filters.value = filters.value.copy(category = category)
    }

    fun setType(type: TransactionType?) {
        filters.value = filters.value.copy(type = type)
    }

    fun resetFilters() {
        filters.value = TransactionHistoryFilters()
    }

    fun retry() {
        refreshTrigger.value += 1
    }
}
