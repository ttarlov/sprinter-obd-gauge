package com.revel.obdgauge.app.datasource

import android.content.Context
import android.util.Log
import com.revel.obdgauge.app.speed.GeoidModel
import com.revel.obdgauge.app.speed.GeoidSource

/**
 * OBD-95's thin Android glue around the pure [GeoidModel]: opens the bundled EGM96 asset
 * (`assets/geoid/egm96-15.bin`, see `tools/make-geoid-asset.py`) once, on the first lookup, and
 * answers [undulationMeters] from it. A missing or corrupt asset is logged once and then every
 * lookup returns `null`, which `ElevationCompute` turns into N = 0 (the raw ellipsoidal value).
 */
class GeoidAssetSource(
    private val context: Context,
) : GeoidSource {
    private val model: GeoidModel? by lazy {
        runCatching { context.assets.open(ASSET_PATH).use { GeoidModel.decode(it.readBytes()) } }
            .onFailure { Log.w(TAG, "geoid asset unreadable; elevation falls back to ellipsoidal", it) }
            .getOrNull()
            .also { if (it == null) Log.w(TAG, "geoid asset unavailable; elevation falls back to ellipsoidal") }
    }

    override fun undulationMeters(
        latitudeDegrees: Double,
        longitudeDegrees: Double,
    ): Double? = model?.undulationMeters(latitudeDegrees, longitudeDegrees)

    private companion object {
        const val TAG = "GeoidAssetSource"
        const val ASSET_PATH = "geoid/egm96-15.bin"
    }
}
