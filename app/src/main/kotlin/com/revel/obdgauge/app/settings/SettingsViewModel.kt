package com.revel.obdgauge.app.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revel.obdgauge.app.gauge.GaugeThresholds
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/**
 * StateFlow-in (from [SettingsRepository]), mutation-methods-out. Every mutator round-trips
 * through [SettingsRepository.update] rather than mutating local state directly, so the
 * settings screen and the dashboard (both observing [SettingsRepository.settings], see
 * `gauge/DashboardViewModel.kt`) always converge on the same persisted value — this is what
 * makes the OBD-21 AC "editing a threshold live-recolors the dashboard, no restart" true: the
 * dashboard's `combine()` picks up the new value the moment this repository emits it.
 */
@HiltViewModel
// One small mutator per persisted setting (OBD-91 added three for the preflight checklist) is
// this class's whole job, per its own KDoc — same "growth is the class's actual job, not sprawl"
// call `DashboardViewModel`/`ObdConnectionService` already make for their own suppress.
@Suppress("TooManyFunctions")
class SettingsViewModel
    @Inject
    constructor(
        private val repository: SettingsRepository,
    ) : ViewModel() {
        val settings: StateFlow<AppSettings> =
            repository.settings.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = AppSettings(),
            )

        fun setGaugeVisible(
            id: String,
            visible: Boolean,
        ) = update { settings ->
            settings.copy(
                gaugeOrder =
                    settings.gaugeOrder.map { entry ->
                        if (entry.id ==
                            id
                        ) {
                            entry.copy(visible = visible)
                        } else {
                            entry
                        }
                    },
            )
        }

        /** Moves gauge [id] by [delta] positions (negative = up/earlier, positive = down/later). */
        fun moveGauge(
            id: String,
            delta: Int,
        ) = update { settings ->
            val order = settings.gaugeOrder.toMutableList()
            val index = order.indexOfFirst { it.id == id }
            if (index < 0) return@update settings
            val target = (index + delta).coerceIn(0, order.lastIndex)
            if (target == index) return@update settings
            val entry = order.removeAt(index)
            order.add(target, entry)
            settings.copy(gaugeOrder = order)
        }

        /** Sets (or, if [thresholds] is null, clears) gauge [id]'s threshold override. */
        fun setThresholdOverride(
            id: String,
            thresholds: GaugeThresholds?,
        ) = update { settings ->
            val overrides = settings.thresholdOverrides.toMutableMap()
            if (thresholds == null) overrides.remove(id) else overrides[id] = thresholds
            settings.copy(thresholdOverrides = overrides)
        }

        fun resetThresholdsToDefault() = update { it.copy(thresholdOverrides = emptyMap()) }

        fun setUnits(units: UnitPreferences) = update { it.copy(units = units) }

        fun setKeepScreenOn(enabled: Boolean) = update { it.copy(keepScreenOn = enabled) }

        fun setShowConnectionStatus(enabled: Boolean) = update { it.copy(showConnectionStatus = enabled) }

        fun setImmersiveMode(enabled: Boolean) = update { it.copy(immersiveMode = enabled) }

        fun setPreflightChecklistEnabled(enabled: Boolean) = update { it.copy(preflightChecklistEnabled = enabled) }

        /**
         * OBD-91: the Settings item editor's "Add" action — [text] is sanitized
         * ([sanitizePreflightItemText], stripping this feature's own codec delimiters) and, if
         * that leaves nothing, this is a no-op (an all-whitespace/all-delimiter submission adds
         * no blank row). A fresh [java.util.UUID] gives the new row a stable identity distinct
         * from every other item, including the three fixed-slug seed defaults.
         */
        fun addPreflightChecklistItem(text: String) {
            val sanitized = sanitizePreflightItemText(text)
            if (sanitized.isEmpty()) return
            update { settings ->
                settings.copy(
                    preflightChecklistItems =
                        settings.preflightChecklistItems + PreflightItem(UUID.randomUUID().toString(), sanitized),
                )
            }
        }

        /** The Settings item editor's per-row "Remove" action. A no-op if [id] isn't present. */
        fun removePreflightChecklistItem(id: String) =
            update { settings ->
                settings.copy(preflightChecklistItems = settings.preflightChecklistItems.filterNot { it.id == id })
            }

        fun setPollRate(rate: PollRate) = update { it.copy(pollRate = rate) }

        /** OBD-96: the fuel tank capacity (US gal). A non-finite or non-positive value is ignored. */
        fun setTankCapacityGallons(gallons: Double) {
            if (!gallons.isFinite() || gallons <= 0.0) return
            update { it.copy(tankCapacityGallons = gallons) }
        }

        private fun update(transform: (AppSettings) -> AppSettings) {
            viewModelScope.launch { repository.update(transform) }
        }

        private companion object {
            const val STOP_TIMEOUT_MILLIS = 5_000L
        }
    }
