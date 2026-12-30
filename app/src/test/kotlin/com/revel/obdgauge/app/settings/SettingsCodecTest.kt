package com.revel.obdgauge.app.settings

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.revel.obdgauge.app.gauge.DASHBOARD_PIDS_BY_ID
import com.revel.obdgauge.app.gauge.GAUGE_CATALOG_BY_ID
import com.revel.obdgauge.app.gauge.GaugeRenderStyle
import com.revel.obdgauge.app.gauge.GaugeScale
import com.revel.obdgauge.app.gauge.GaugeThresholds
import com.revel.obdgauge.model.MeasurementUnit
import com.revel.obdgauge.model.ObdRequest
import com.revel.obdgauge.model.PidDefinition
import com.revel.obdgauge.model.PidIds
import com.revel.obdgauge.model.PollPriority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure round-trip tests against `mutablePreferencesOf()` — no DataStore/file IO involved, see
 * `SettingsCodec.kt`'s file-level KDoc. Persistence-through-a-real-DataStore is
 * `SettingsRepositoryTest`'s job.
 */
class SettingsCodecTest {
    @Test
    fun `OBD-96 tank capacity round-trips and defaults when missing or malformed`() {
        val preferences = mutablePreferencesOf()
        encodeAppSettings(AppSettings(tankCapacityGallons = 26.4), preferences)
        assertEquals(26.4, decodeAppSettings(preferences.toPreferences()).tankCapacityGallons, 0.0)
        assertEquals(24.5, decodeAppSettings(emptyPreferences()).tankCapacityGallons, 0.0)
        val bad = mutablePreferencesOf()
        encodeAppSettings(AppSettings(tankCapacityGallons = -3.0), bad)
        assertEquals(24.5, decodeAppSettings(bad.toPreferences()).tankCapacityGallons, 0.0)
    }

    @Test
    fun `OBD-96 a persisted fuel override keeps the seed's low-is-bad direction`() {
        val override = GaugeThresholds(greenMax = 30.0, redMin = 12.0, redInclusive = true)
        val settings = AppSettings(thresholdOverrides = mapOf("fuelLevel" to override))
        val preferences = mutablePreferencesOf()
        encodeAppSettings(settings, preferences)
        val effective = decodeAppSettings(preferences.toPreferences()).effectiveThresholds().getValue("fuelLevel")
        assertTrue(effective.lowerIsWorse)
        assertEquals(30.0, effective.greenMax)
        assertEquals(com.revel.obdgauge.app.gauge.ThresholdZone.RED, effective.classify(12.0))
    }

    @Test
    fun `empty preferences decode to AppSettings defaults`() {
        assertEquals(AppSettings(), decodeAppSettings(emptyPreferences()))
    }

    @Test
    fun `a full settings object round-trips`() {
        val settings =
            AppSettings(
                // All four known ids present (reconciliation is a no-op here) — the
                // drop-unknown/append-missing behavior itself is covered by its own tests below.
                gaugeOrder =
                    listOf(
                        GaugeOrderEntry(PidIds.BOOST, visible = false),
                        GaugeOrderEntry(PidIds.COOLANT),
                        GaugeOrderEntry(PidIds.TRANS_TEMP),
                        GaugeOrderEntry(PidIds.OIL_TEMP),
                    ),
                thresholdOverrides =
                    mapOf(
                        PidIds.COOLANT to GaugeThresholds(greenMax = 200.0, redMin = 225.0),
                        PidIds.OIL_TEMP to GaugeThresholds(greenMax = 235.0, greenInclusive = true),
                    ),
                units = UnitPreferences(temperatureUnit = MeasurementUnit.CELSIUS, pressureUnit = MeasurementUnit.KPA),
                keepScreenOn = true,
                // Non-default (false) so this test actually exercises the round trip rather than
                // coinciding with AppSettings()'s own true default — see the dedicated
                // default-true-on-missing test below for that case.
                showConnectionStatus = false,
                immersiveMode = true,
                // Non-default (false, and a non-default item list) for the same reason
                // showConnectionStatus above is false here — the dedicated OBD-91 test below
                // covers default-on-missing.
                preflightChecklistEnabled = false,
                preflightChecklistItems =
                    listOf(
                        PreflightItem("check-cabinets", "Check Cabinets"),
                        PreflightItem("custom-1", "Check tie-downs"),
                    ),
                pollRate = PollRate.HZ_2,
                speedCorrectionFactor = 1.1,
                renderStyles =
                    mapOf(
                        PidIds.COOLANT to GaugeRenderStyle.NEEDLE,
                        PidIds.RPM to GaugeRenderStyle.BAR_ARC,
                    ),
                scaleOverrides =
                    mapOf(
                        PidIds.COOLANT to GaugeScale(min = 50.0, max = 250.0, tick = 25.0),
                    ),
            )

        val preferences = mutablePreferencesOf()
        encodeAppSettings(settings, preferences)
        val decoded = decodeAppSettings(preferences.toPreferences())

        assertEquals(settings, decoded)
    }

    @Test
    fun `OBD-84 show-connection-status round-trips, and defaults to true when missing`() {
        // Present: an explicit "off" choice survives a round trip.
        val preferences = mutablePreferencesOf()
        encodeAppSettings(AppSettings(showConnectionStatus = false), preferences)
        assertFalse(decodeAppSettings(preferences.toPreferences()).showConnectionStatus)

        // Absent (a pre-OBD-84 install, or fresh preferences): defaults on, matching
        // AppSettings()'s own default — "it's meant to be permanent."
        assertTrue(decodeAppSettings(emptyPreferences()).showConnectionStatus)
    }

    @Test
    fun `OBD-61 the speed correction factor round-trips, and defaults to 1_0 when missing`() {
        // Present: a learned factor survives a round trip.
        val preferences = mutablePreferencesOf()
        encodeAppSettings(AppSettings(speedCorrectionFactor = 1.0834), preferences)
        assertEquals(1.0834, decodeAppSettings(preferences.toPreferences()).speedCorrectionFactor, 0.0)

        // Absent: empty preferences decode to the 1.0 default (no correction).
        assertEquals(1.0, decodeAppSettings(emptyPreferences()).speedCorrectionFactor, 0.0)
    }

    @Test
    fun `OBD-83 immersive mode round-trips, and defaults to false when missing`() {
        // Present: an enabled toggle survives a round trip.
        val preferences = mutablePreferencesOf()
        encodeAppSettings(AppSettings(immersiveMode = true), preferences)
        assertTrue(decodeAppSettings(preferences.toPreferences()).immersiveMode)

        // Absent: empty preferences (pre-OBD-83 install, or never toggled) decode to the false
        // default, matching AppSettings' own default.
        assertFalse(decodeAppSettings(emptyPreferences()).immersiveMode)
    }

    @Test
    fun `OBD-91 preflight checklist enabled round-trips, and defaults to true when missing`() {
        val preferences = mutablePreferencesOf()
        encodeAppSettings(AppSettings(preflightChecklistEnabled = false), preferences)
        assertFalse(decodeAppSettings(preferences.toPreferences()).preflightChecklistEnabled)

        // Absent (pre-OBD-91 install, or never toggled): defaults on — see
        // AppSettings.preflightChecklistEnabled's own KDoc for why this one (unlike immersiveMode)
        // defaults true.
        assertTrue(decodeAppSettings(emptyPreferences()).preflightChecklistEnabled)
    }

    @Test
    fun `OBD-91 preflight checklist items default to the three seed items when missing`() {
        assertEquals(DEFAULT_PREFLIGHT_ITEMS, decodeAppSettings(emptyPreferences()).preflightChecklistItems)
    }

    @Test
    fun `OBD-91 a deliberately emptied preflight checklist stays empty, not re-defaulted`() {
        // Distinguishes "never persisted" (defaults) from "persisted as empty" (the user removed
        // every item in Settings) — see decodeAppSettings' own KDoc comment on this field.
        val preferences = mutablePreferencesOf()
        encodeAppSettings(AppSettings(preflightChecklistItems = emptyList()), preferences)

        assertEquals(emptyList<PreflightItem>(), decodeAppSettings(preferences.toPreferences()).preflightChecklistItems)
    }

    @Test
    fun `OBD-68 the per-column-count grid layouts round-trip, and default to empty when missing`() {
        val landscape =
            com.revel.obdgauge.app.gauge.grid.GridEngine.repack(
                4,
                listOf(
                    com.revel.obdgauge.app.gauge.grid
                        .GridPlacement(PidIds.BOOST, 0, 0, colSpan = 2, rowSpan = 1),
                    com.revel.obdgauge.app.gauge.grid
                        .GridPlacement(PidIds.COOLANT, 0, 0),
                    com.revel.obdgauge.app.gauge.grid
                        .GridPlacement(PidIds.OIL_TEMP, 0, 0),
                ),
            )
        val portrait =
            com.revel.obdgauge.app.gauge.grid.GridEngine.repack(
                2,
                listOf(
                    com.revel.obdgauge.app.gauge.grid
                        .GridPlacement(PidIds.COOLANT, 0, 0),
                    com.revel.obdgauge.app.gauge.grid
                        .GridPlacement(PidIds.OIL_TEMP, 0, 0),
                    com.revel.obdgauge.app.gauge.grid
                        .GridPlacement(PidIds.BOOST, 0, 0),
                ),
            )
        val preferences = mutablePreferencesOf()
        encodeAppSettings(AppSettings(gridLayoutsByColumns = mapOf(4 to landscape, 2 to portrait)), preferences)

        val decoded = decodeAppSettings(preferences.toPreferences()).gridLayoutsByColumns
        assertEquals(landscape, decoded[4])
        assertEquals(portrait, decoded[2])

        // Absent: no grid persisted decodes to an empty map (the dashboard then migrates from
        // gaugeOrder for whichever column count it needs).
        assertEquals(emptyMap<Int, Any>(), decodeAppSettings(emptyPreferences()).gridLayoutsByColumns)
    }

    @Test
    fun `OBD-68 a pre-OBD-68 single-layout string decodes as a one-entry map keyed by its own columns`() {
        // Simulates an existing install's persisted data: encoded with the OLD single-layout
        // GridLayoutCodec.encode, under the SAME preferences key OBD-68 reuses (see
        // SettingsCodec's KEY_GRID_LAYOUTS comment) — never actually written via encodeAppSettings
        // here, to faithfully reproduce "old data written by old code."
        val singleLayout =
            com.revel.obdgauge.app.gauge.grid.GridEngine.repack(
                4,
                listOf(
                    com.revel.obdgauge.app.gauge.grid
                        .GridPlacement(PidIds.COOLANT, 0, 0),
                ),
            )
        val oldFormatString =
            com.revel.obdgauge.app.gauge.grid.GridLayoutCodec
                .encode(singleLayout)
        val preferences = mutablePreferencesOf()
        preferences[
            androidx.datastore.preferences.core
                .stringPreferencesKey("grid_layout"),
        ] = oldFormatString

        val decoded = decodeAppSettings(preferences.toPreferences()).gridLayoutsByColumns

        assertEquals(mapOf(4 to singleLayout), decoded)
    }

    @Test
    fun `a threshold with no boundaries round-trips its nulls`() {
        val settings = AppSettings(thresholdOverrides = mapOf(PidIds.BOOST to GaugeThresholds()))

        val preferences = mutablePreferencesOf()
        encodeAppSettings(settings, preferences)
        val decoded = decodeAppSettings(preferences.toPreferences())

        assertEquals(GaugeThresholds(), decoded.thresholdOverrides[PidIds.BOOST])
    }

    @Test
    fun `OBD-72 render styles and scale overrides default to empty when missing`() {
        val decoded = decodeAppSettings(emptyPreferences())
        assertEquals(emptyMap<String, GaugeRenderStyle>(), decoded.renderStyles)
        assertEquals(emptyMap<String, GaugeScale>(), decoded.scaleOverrides)
    }

    @Test
    fun `OBD-72 a render style round-trips per gauge id`() {
        val settings =
            AppSettings(
                renderStyles = mapOf(PidIds.BOOST to GaugeRenderStyle.BAR_ARC, PidIds.RPM to GaugeRenderStyle.NEEDLE),
            )
        val preferences = mutablePreferencesOf()
        encodeAppSettings(settings, preferences)

        val decoded = decodeAppSettings(preferences.toPreferences())

        assertEquals(settings.renderStyles, decoded.renderStyles)
    }

    @Test
    fun `OBD-72 a scale override round-trips per gauge id`() {
        val settings =
            AppSettings(
                scaleOverrides =
                    mapOf(
                        PidIds.RPM to GaugeScale(min = 0.0, max = 6_000.0, tick = 1_000.0),
                        PidIds.BOOST to GaugeScale(min = -2.0, max = 30.0, tick = 4.0),
                    ),
            )
        val preferences = mutablePreferencesOf()
        encodeAppSettings(settings, preferences)

        val decoded = decodeAppSettings(preferences.toPreferences())

        assertEquals(settings.scaleOverrides, decoded.scaleOverrides)
    }

    @Test
    fun `an empty gauge order string decodes to the default order rather than an empty list`() {
        val preferences = mutablePreferencesOf()
        encodeAppSettings(AppSettings(gaugeOrder = emptyList()), preferences)

        val decoded = decodeAppSettings(preferences.toPreferences())

        assertEquals(DEFAULT_GAUGE_ORDER, decoded.gaugeOrder)
    }

    @Test
    fun `decoding a gauge order containing an id no longer in the catalog drops it`() {
        val preferences = mutablePreferencesOf()
        encodeAppSettings(
            AppSettings(gaugeOrder = listOf(GaugeOrderEntry("retiredGauge"), GaugeOrderEntry(PidIds.COOLANT))),
            preferences,
        )

        val decoded = decodeAppSettings(preferences.toPreferences()).gaugeOrder

        // OBD-42 review round-1 M2: no auto-backfill anymore (see reconcileGaugeOrder's KDoc) —
        // dropping the unknown id is now the *only* thing this does, so only coolant survives.
        assertEquals(listOf(GaugeOrderEntry(PidIds.COOLANT)), decoded)
    }

    @Test
    fun `decoding a gauge order missing a known id no longer backfills it`() {
        // Pre-OBD-42 this auto-appended transTemp/oilTemp, visible, at the end. Review round-1
        // M2 removed that entirely: a swap can legitimately leave a core id "missing" from the
        // persisted order, and there is no way to tell that apart from genuine catalog drift
        // from the order's shape alone — see reconcileGaugeOrder's KDoc for the full story and
        // why a new catalog gauge is discoverable via the picker instead.
        val preferences = mutablePreferencesOf()
        encodeAppSettings(
            AppSettings(
                gaugeOrder = listOf(GaugeOrderEntry(PidIds.BOOST), GaugeOrderEntry(PidIds.COOLANT, visible = false)),
            ),
            preferences,
        )

        val decoded = decodeAppSettings(preferences.toPreferences()).gaugeOrder

        assertEquals(listOf(PidIds.BOOST, PidIds.COOLANT), decoded.map { it.id })
        assertTrue(decoded[0].visible)
        assertFalse(decoded[1].visible)
    }

    @Test
    fun `OBD-42 a persisted swap to a non-core id like rpm survives decode`() {
        // "rpm" isn't in DASHBOARD_PIDS_BY_ID (deliberately — see GaugeCatalog.kt), but it IS a
        // legal GAUGE_CATALOG id, so a swap that persisted it must not be reconciled away as
        // "unknown" the way a truly retired id would be.
        val preferences = mutablePreferencesOf()
        encodeAppSettings(
            AppSettings(
                gaugeOrder =
                    listOf(
                        GaugeOrderEntry(PidIds.RPM),
                        GaugeOrderEntry(PidIds.TRANS_TEMP),
                        GaugeOrderEntry(PidIds.OIL_TEMP),
                        GaugeOrderEntry(PidIds.BOOST),
                    ),
            ),
            preferences,
        )

        val decoded = decodeAppSettings(preferences.toPreferences()).gaugeOrder

        assertTrue(decoded.any { it.id == PidIds.RPM })
        assertEquals(4, decoded.size)
    }

    @Test
    fun `OBD-42 rpm is never auto-backfilled into a gauge order that never named it`() {
        // Auto-backfill is gone entirely now (review round-1 M2) — a swap candidate must only
        // ever appear because a user explicitly chose it (see SettingsCodec.kt's
        // reconcileGaugeOrder KDoc), never as a side effect of decoding.
        val decoded = decodeAppSettings(emptyPreferences()).gaugeOrder

        assertFalse(decoded.any { it.id == PidIds.RPM })
        assertEquals(DASHBOARD_PIDS_BY_ID.keys, decoded.map { it.id }.toSet())
    }

    @Test
    fun `OBD-42 M2 regression - a catalog that grew a 5th gauge does not resurrect a swapped-away core id`() {
        // Simulates a future DASHBOARD_PIDS growing a 5th entry (OBD-43's shape) WITHOUT
        // actually touching DASHBOARD_PIDS — reconcileGaugeOrder's catalog param exists exactly
        // so this drift scenario is directly testable. Probe that caught the original bug: the
        // slot-count heuristic this replaced saw a 4-slot swapped order against a 5-id catalog
        // as "short a slot" and backfilled coolant back in as a duplicate.
        // The production call site always passes GAUGE_CATALOG_BY_ID (core + swap-only extras
        // like rpm), so a faithful "catalog grew" simulation must too, or a legitimately-
        // persisted rpm swap would itself look like drift here rather than the case under test.
        val fiveGaugeCatalog: Map<String, PidDefinition> =
            GAUGE_CATALOG_BY_ID + (UNDISPLAYED_CHANNEL.id to UNDISPLAYED_CHANNEL)
        // A 4-slot persisted order where coolant was swapped away (e.g. to rpm) — same shape a
        // real OBD-42 swap produces.
        val swappedOrder =
            listOf(
                GaugeOrderEntry(PidIds.RPM),
                GaugeOrderEntry(PidIds.TRANS_TEMP),
                GaugeOrderEntry(PidIds.OIL_TEMP),
                GaugeOrderEntry(PidIds.BOOST),
            )

        val reconciled = reconcileGaugeOrder(swappedOrder, fiveGaugeCatalog)

        assertEquals(4, reconciled.size)
        assertFalse(reconciled.any { it.id == PidIds.COOLANT })
        assertFalse(reconciled.any { it.id == UNDISPLAYED_CHANNEL.id })

        // Round-2 hardening: a SHORT order (fewer entries than the global DASHBOARD_PIDS size)
        // must also reconcile to exactly its filtered input. The retired slot-count heuristic
        // gated on the GLOBAL catalog size, so the 4-slot case above short-circuited it and
        // could not detect the bug this test is named for — this one reaches the branch.
        val shortOrder =
            listOf(
                GaugeOrderEntry(PidIds.RPM),
                GaugeOrderEntry(PidIds.TRANS_TEMP),
                GaugeOrderEntry(PidIds.BOOST),
            )
        val shortReconciled = reconcileGaugeOrder(shortOrder, fiveGaugeCatalog)
        assertEquals(shortOrder, shortReconciled)
    }

    @Test
    fun `an all-unknown persisted order falls back to defaults instead of a zero-tile dashboard`() {
        // Round-2 MINOR: with backfill gone, total id turnover used to reconcile to an EMPTY
        // order — zero tiles, nothing to long-press, unrecoverable short of clearing app data.
        val preferences =
            androidx.datastore.preferences.core
                .mutablePreferencesOf()
        encodeAppSettings(
            AppSettings(gaugeOrder = listOf(GaugeOrderEntry("ghost"), GaugeOrderEntry("phantom"))),
            preferences,
        )
        val decoded = decodeAppSettings(preferences.toPreferences())
        assertEquals(AppSettings().gaugeOrder, decoded.gaugeOrder)
    }

    @Test
    fun `OBD-79 the manual odometer mileage fields round-trip`() {
        val settings =
            AppSettings(
                odometerAnchorMiles = 142_318,
                anchorAtEpochMillis = 1_756_000_000_000L,
                anchorRefDistanceKm = 42,
                accumulatedSinceAnchorMiles = 3.75,
                lastManualEntryEpochMillis = 1_756_000_100_000L,
            )
        val preferences = mutablePreferencesOf()
        encodeAppSettings(settings, preferences)

        val decoded = decodeAppSettings(preferences.toPreferences())

        assertEquals(settings.odometerAnchorMiles, decoded.odometerAnchorMiles)
        assertEquals(settings.anchorAtEpochMillis, decoded.anchorAtEpochMillis)
        assertEquals(settings.anchorRefDistanceKm, decoded.anchorRefDistanceKm)
        assertEquals(settings.accumulatedSinceAnchorMiles, decoded.accumulatedSinceAnchorMiles, 0.0)
        assertEquals(settings.lastManualEntryEpochMillis, decoded.lastManualEntryEpochMillis)
        assertEquals(settings.odometerAnchorMiles, decoded.currentOdometerMiles)
    }

    @Test
    fun `OBD-79 the manual odometer mileage fields default to zero when missing`() {
        val decoded = decodeAppSettings(emptyPreferences())

        assertEquals(0, decoded.odometerAnchorMiles)
        assertEquals(0L, decoded.anchorAtEpochMillis)
        assertEquals(0, decoded.anchorRefDistanceKm)
        assertEquals(0.0, decoded.accumulatedSinceAnchorMiles, 0.0)
        assertEquals(0L, decoded.lastManualEntryEpochMillis)
        assertEquals(0, decoded.currentOdometerMiles)
    }

    @Test
    fun `OBD-90 the day-average-MPG accumulator fields round-trip`() {
        val settings =
            AppSettings(
                dayMiles = 128.4,
                dayGallons = 6.2,
                lastDriveActivityMillis = 1_756_000_200_000L,
            )
        val preferences = mutablePreferencesOf()
        encodeAppSettings(settings, preferences)

        val decoded = decodeAppSettings(preferences.toPreferences())

        assertEquals(settings.dayMiles, decoded.dayMiles, 0.0)
        assertEquals(settings.dayGallons, decoded.dayGallons, 0.0)
        assertEquals(settings.lastDriveActivityMillis, decoded.lastDriveActivityMillis)
    }

    @Test
    fun `OBD-90 the day-average-MPG accumulator fields default to zero when missing`() {
        val decoded = decodeAppSettings(emptyPreferences())

        assertEquals(0.0, decoded.dayMiles, 0.0)
        assertEquals(0.0, decoded.dayGallons, 0.0)
        assertEquals(0L, decoded.lastDriveActivityMillis)
    }

    private companion object {
        // A synthetic "5th DASHBOARD_PIDS entry" for the M2 regression test above — not a real
        // catalog addition, just enough of a PidDefinition to populate a Map<String,
        // PidDefinition> the way `reconcileGaugeOrder`'s catalog param expects. `throttle`, not
        // `engineLoad` (OBD-86 added engineLoad to the real GAUGE_CATALOG, so it's no longer a
        // still-undisplayed id this simulation could safely stand in for) — throttle stays
        // decoded-but-undisplayed by choice, see GaugeCatalog.kt.
        val UNDISPLAYED_CHANNEL =
            PidDefinition(
                id = "throttle",
                label = "Throttle",
                unit = MeasurementUnit.PERCENT,
                request = ObdRequest.StandardPid(mode = 1, pid = 0x11),
                parse = { 0.0 },
                pollPriority = PollPriority.SLOW,
            )
    }
}
