package com.xyrospace.expensetracker.ui.reports

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xyrospace.expensetracker.data.local.ReportDao
import com.xyrospace.expensetracker.data.preferences.CurrencyRepository
import com.xyrospace.expensetracker.data.repository.CategoryRepository
import com.xyrospace.expensetracker.ui.home.epochMillisRange
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.CancellationException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ReportsViewModel @Inject constructor(
    reportDao: ReportDao,
    categoryRepository: CategoryRepository,
    currencyRepository: CurrencyRepository,
) : ViewModel() {
    private data class Choice(val monthCount: Int = 6, val month: YearMonth? = null)

    private val choice = MutableStateFlow(Choice())
    private val today = MutableStateFlow(LocalDate.now())

    val uiState: StateFlow<ReportsUiState> = today.flatMapLatest { date ->
        val thisMonth = YearMonth.from(date)
        // One month more than the longest chart, so its first month can be compared as well.
        val start = thisMonth.minusMonths(REPORT_PERIODS.max().toLong()).epochMillisRange().startInclusive
        val end = thisMonth.epochMillisRange().endExclusive
        combine(
            reportDao.observeRows(start, end),
            categoryRepository.observeAll(),
            currencyRepository.currency,
            choice,
        ) { rows, categories, currency, choice ->
            ReportsUiState(
                isLoading = false,
                currency = currency,
                monthCount = choice.monthCount,
                report = buildReport(rows, categories, currency, choice.monthCount, choice.month, date),
            )
        }
    }.flowOn(Dispatchers.Default).catch { error ->
        if (error is CancellationException) throw error
        emit(ReportsUiState(isLoading = false, errorMessage = "Couldn't load your reports."))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReportsUiState())

    /** The app can stay open past midnight, and past the end of a month. */
    fun refreshToday() {
        today.value = LocalDate.now()
    }

    fun selectPeriod(monthCount: Int) {
        choice.update { it.copy(monthCount = monthCount) }
    }

    fun selectMonth(month: YearMonth) {
        choice.update { it.copy(month = month) }
    }
}
