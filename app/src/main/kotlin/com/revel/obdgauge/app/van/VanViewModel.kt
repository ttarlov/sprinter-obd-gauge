package com.revel.obdgauge.app.van

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revel.obdgauge.app.van.di.VanClock
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import javax.inject.Inject

/** Why the last refresh didn't produce live data. */
enum class VanError { UNAUTHORIZED, NETWORK, BAD_VERSION }

/**
 * Everything [VanScreen] renders. [cached] is the last-good response (null before the first success
 * ever); [live] is true only once a refresh in THIS session succeeded — until then (offline, 401,
 * still loading) the data is "cached" and the screen greys it with its age instead of passing it off
 * as current. [nowMillis] ticks so "checked in Xm ago" keeps moving while the screen is open.
 */
data class VanUiState(
    val cached: CachedVanStatus? = null,
    val nowMillis: Long = 0L,
    val refreshing: Boolean = false,
    val live: Boolean = false,
    val error: VanError? = null,
)

/**
 * OBD-97: StateFlow-in (repository cache + a clock tick + refresh outcome), `refresh()` out. All
 * network work happens inside the repository on `Dispatchers.IO`; this class only launches it on
 * `viewModelScope`, so nothing here blocks the main thread.
 */
@HiltViewModel
class VanViewModel
    @Inject
    constructor(
        private val repository: VanStatusRepository,
        @VanClock private val clock: Clock,
    ) : ViewModel() {
        private data class RefreshState(
            val refreshing: Boolean = false,
            val live: Boolean = false,
            val error: VanError? = null,
        )

        private val refreshState = MutableStateFlow(RefreshState())

        private val ticker =
            flow {
                while (true) {
                    emit(clock.millis())
                    delay(TICK_MILLIS)
                }
            }

        val uiState: StateFlow<VanUiState> =
            combine(repository.cached, ticker, refreshState) { cached, now, refresh ->
                VanUiState(cached, now, refresh.refreshing, refresh.live, refresh.error)
            }.stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                VanUiState(nowMillis = clock.millis()),
            )

        /** Entry + pull-to-refresh. Ignored while a refresh is already in flight. */
        fun refresh() {
            if (refreshState.value.refreshing) return
            refreshState.value = refreshState.value.copy(refreshing = true)
            viewModelScope.launch {
                val result = repository.refresh()
                // Any failure drops `live`: the data on screen is then only the last-good cache.
                refreshState.value =
                    when (result) {
                        is VanRefreshResult.Success -> RefreshState(live = true)
                        is VanRefreshResult.Unauthorized -> RefreshState(error = VanError.UNAUTHORIZED)
                        is VanRefreshResult.NetworkError -> RefreshState(error = VanError.NETWORK)
                        is VanRefreshResult.BadVersion -> RefreshState(error = VanError.BAD_VERSION)
                    }
            }
        }

        private companion object {
            const val TICK_MILLIS = 30_000L
            const val STOP_TIMEOUT_MILLIS = 5_000L
        }
    }
