package com.revel.obdgauge.app.van

import java.time.Instant

/**
 * OBD-97: the van tracker's status, mapped from the v1 JSON payload —
 * the clean domain model the UI sees; no serialization types leak past [VanStatusParser].
 *
 * EVERY value is nullable and null means "no fresh reading," never zero: nothing here defaults a
 * missing number to `0`, and the UI renders null as an em dash. Sub-objects are never null
 * themselves (an absent object is the all-null instance) so callers don't double-unwrap.
 */
data class VanStatus(
    /** Last time the tracker reported in. THE liveness clock — [fixAt] freezes while parked. */
    val checkedInAt: Instant? = null,
    val fixAt: Instant? = null,
    val location: VanLocation = VanLocation(),
    val battery: VanBattery = VanBattery(),
    val forecast: VanForecast = VanForecast(),
    val fridge: VanFridge = VanFridge(),
    val cabin: VanCabin = VanCabin(),
    /** `?hours=N` history, oldest first; empty when the request didn't ask for it. */
    val series: List<VanSeriesPoint> = emptyList(),
)

data class VanLocation(
    val lat: Double? = null,
    val lon: Double? = null,
    val place: String? = null,
    val speedMph: Double? = null,
    val course: Double? = null,
) {
    /** A pin needs both coordinates; one alone can't be opened in Maps. */
    val hasFix: Boolean get() = lat != null && lon != null
}

data class VanBattery(
    /** State of charge, percent 0..100. */
    val soc: Double? = null,
    val volts: Double? = null,
    /** Signed: positive charging, negative discharging. */
    val amps: Double? = null,
    /** Starter battery volts. */
    val starter: Double? = null,
    val consumedAh: Double? = null,
)

data class VanForecast(
    val noSunDays: Double? = null,
    val parkedDays: Double? = null,
    val sustainable: Boolean? = null,
    val shorePlugged: Boolean? = null,
    /** True when the SoC shown is an estimate because the Victron over-reads. */
    val socGuarded: Boolean? = null,
)

data class VanFridge(
    val tempF: Double? = null,
    val setC: Double? = null,
    /** Error text/code as the tracker reports it; null when none or not reported. */
    val err: String? = null,
    val power: Boolean? = null,
)

data class VanCabin(
    val tempF: Double? = null,
    val rh: Double? = null,
)

data class VanSeriesPoint(
    val t: Instant?,
    val soc: Double? = null,
    val battA: Double? = null,
    val fridgeF: Double? = null,
    val cabinF: Double? = null,
)

/** The outcome of one [VanStatusRepository.refresh] / test-connection call. */
sealed interface VanRefreshResult {
    data class Success(
        val status: VanStatus,
    ) : VanRefreshResult

    /** HTTP 401 — or no token configured at all (nothing was sent). */
    data object Unauthorized : VanRefreshResult

    /** No response: offline, timeout, DNS, TLS, or a 5xx/unparseable body. [message] is for logs/UI detail. */
    data class NetworkError(
        val message: String,
    ) : VanRefreshResult

    /** The payload's `v` was missing or not 1. [version] is what it said (null when absent). */
    data class BadVersion(
        val version: Int?,
    ) : VanRefreshResult
}

/** A last-good [VanStatus] plus when this device fetched it (epoch millis), as cached in DataStore. */
data class CachedVanStatus(
    val status: VanStatus,
    val fetchedAtEpochMillis: Long,
)
