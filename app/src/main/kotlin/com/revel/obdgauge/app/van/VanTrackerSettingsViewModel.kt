package com.revel.obdgauge.app.van

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the "Test connection" button last showed. */
sealed interface VanConnectionTest {
    data object Idle : VanConnectionTest

    data object Testing : VanConnectionTest

    data object Connected : VanConnectionTest

    /** HTTP 401 (or an empty token). */
    data object Unauthorized : VanConnectionTest

    data class NetworkError(
        val message: String,
    ) : VanConnectionTest

    data object BadVersion : VanConnectionTest
}

/**
 * OBD-97: Settings → "Van tracker". Backs the token field with [VanTokenStore] (its own backup-excluded
 * DataStore file — NOT `AppSettings`, see [VanTokenStore]) and the button with
 * [VanStatusRepository.testConnection], which never writes the status cache.
 */
@HiltViewModel
class VanTrackerSettingsViewModel
    @Inject
    constructor(
        private val tokenStore: VanTokenStore,
        private val repository: VanStatusRepository,
    ) : ViewModel() {
        val token: StateFlow<String?> =
            tokenStore.token.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), null)

        private val _test = MutableStateFlow<VanConnectionTest>(VanConnectionTest.Idle)
        val test: StateFlow<VanConnectionTest> = _test

        fun setToken(token: String) {
            _test.value = VanConnectionTest.Idle
            viewModelScope.launch { tokenStore.setToken(token) }
        }

        /** Tests [token] as typed (even if the save hasn't landed yet). */
        fun testConnection(token: String) {
            _test.value = VanConnectionTest.Testing
            viewModelScope.launch {
                _test.value =
                    when (val result = repository.testConnection(token)) {
                        is VanRefreshResult.Success -> VanConnectionTest.Connected
                        is VanRefreshResult.Unauthorized -> VanConnectionTest.Unauthorized
                        is VanRefreshResult.NetworkError -> VanConnectionTest.NetworkError(result.message)
                        is VanRefreshResult.BadVersion -> VanConnectionTest.BadVersion
                    }
            }
        }

        private companion object {
            const val STOP_TIMEOUT_MILLIS = 5_000L
        }
    }
