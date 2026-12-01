package com.tools123.epubreader.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.R
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.core.reason
import com.tools123.epubreader.data.repo.StatsRepository
import com.tools123.epubreader.data.stats.StatsCalculator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

data class StatsUiState(
    val totalSeconds: Long = 0,
    val readBooks: Int = 0,
    val finishedBooks: Int = 0,
    val daily: List<StatsCalculator.DailyReading> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

object BarChartGeometry {
    fun barHeights(values: List<Long>, maxHeight: Float, minVisible: Float = 2f): List<Float> {
        if (values.isEmpty()) return emptyList()
        val peak = values.maxOrNull() ?: 0L
        if (peak <= 0L) return values.map { minVisible }
        return values.map { value ->
            if (value <= 0L) {
                minVisible
            } else {
                ((value.toFloat() / peak) * maxHeight).coerceAtMost(maxHeight).coerceAtLeast(minVisible)
            }
        }
    }
}

class StatsViewModel(
    private val stats: StatsRepository,
    private val uiText: UiText,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

    private val _state = MutableStateFlow(StatsUiState())
    val state: StateFlow<StatsUiState> = _state.asStateFlow()

    private var refreshJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        refreshJob?.cancel()
        _state.value = _state.value.copy(loading = true, error = null)
        refreshJob = viewModelScope.launch {
            try {
                val total = stats.totalSeconds()
                val read = stats.readBookCount()
                val finished = stats.finishedBookCount()
                val daily = stats.last7Days(today())
                _state.value = StatsUiState(
                    totalSeconds = total,
                    readBooks = read,
                    finishedBooks = finished,
                    daily = daily,
                    loading = false,
                    error = null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = uiText.get(R.string.stats_error_load),
                )
            }
        }
    }

    companion object {
        fun factory(stats: StatsRepository, uiText: UiText): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(StatsViewModel::class.java)) {
                        "Unknown ViewModel class: ${modelClass.name}"
                    }
                    return StatsViewModel(stats, uiText) as T
                }
            }
    }
}
