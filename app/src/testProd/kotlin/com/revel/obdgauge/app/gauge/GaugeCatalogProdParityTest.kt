package com.revel.obdgauge.app.gauge

import com.revel.obdgauge.protocol.ProtocolPidIds
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * OBD-86: pins the locally-declared `:app` catalog id [ENGINE_LOAD_PID_ID] equal to its
 * `:core:protocol` counterpart, `ProtocolPidIds.ENGINE_LOAD`, so the two can never silently
 * drift — mirrors `SpeedCorrectionDataSourceTest`'s speed parity assertion (OBD-61). Lives in
 * `testProd` (not `test`) because `ProtocolPidIds` is only on the `prod` classpath — see
 * [ENGINE_LOAD_PID_ID]'s KDoc.
 */
class GaugeCatalogProdParityTest {
    @Test
    fun `the local engine load id matches the protocol layer's ProtocolPidIds_ENGINE_LOAD`() {
        assertEquals(ProtocolPidIds.ENGINE_LOAD, ENGINE_LOAD_PID_ID)
    }

    // OBD-87: same discipline for the fuel-rate id this issue adds to GAUGE_CATALOG so fuel rate
    // goes on the wire. INSTANT_MPG_PID_ID has no protocol-layer counterpart to pin against — it
    // is computed entirely at the app DI seam (InstantMpgDataSource), never a wire PID.
    @Test
    fun `the local fuel rate id matches the protocol layer's ProtocolPidIds_FUEL_RATE`() {
        assertEquals(ProtocolPidIds.FUEL_RATE, FUEL_RATE_PID_ID)
    }

    // OBD-93: like INSTANT_MPG_PID_ID, elevation is computed at the app DI seam from GPS — it must
    // NOT collide with any wire PID id the protocol layer knows.
    @Test
    fun `the local elevation id does not collide with any protocol-layer channel`() {
        assertEquals("elevation", ELEVATION_PID_ID)
        assertEquals(
            null,
            com.revel.obdgauge.protocol.PidCatalog
                .byId(ELEVATION_PID_ID),
        )
    }

    // OBD-96: fuel level is a real wire PID (012F) — pin the local id to the protocol layer's.
    @Test
    fun `the local fuel level id matches the protocol layer's ProtocolPidIds_FUEL_LEVEL`() {
        assertEquals(ProtocolPidIds.FUEL_LEVEL, FUEL_LEVEL_PID_ID)
    }
}
