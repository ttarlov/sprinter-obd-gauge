package com.revel.obdgauge.app.van.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.revel.obdgauge.app.MainActivity
import com.revel.obdgauge.app.van.mapsGeoUri
import com.revel.obdgauge.app.van.mapsWebUri

/** OBD-98: intents the widget fires — the app on the Van screen, and Maps on the van's last fix. */
object VanDeepLink {
    const val EXTRA_OPEN_VAN = "com.revel.obdgauge.app.OPEN_VAN"

    /** Reuses a running MainActivity (`onNewIntent`) rather than stacking a second one on top. */
    fun openVan(context: Context): Intent =
        Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_OPEN_VAN, true)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )

    /** True (once) when [intent] came from the widget; clears the flag so a later recreate doesn't re-fire it. */
    fun consumeOpenVan(intent: Intent?): Boolean {
        val wanted = intent?.getBooleanExtra(EXTRA_OPEN_VAN, false) == true
        if (wanted) intent?.removeExtra(EXTRA_OPEN_VAN)
        return wanted
    }

    /**
     * Same pair as the Van screen's location tap: `geo:` pin, else the browser URL. Glance can't catch
     * ActivityNotFoundException, so pick at render time via a package query (manifest `<queries>`).
     */
    fun openMaps(
        context: Context,
        lat: Double,
        lon: Double,
    ): Intent {
        val geo = Intent(Intent.ACTION_VIEW, Uri.parse(mapsGeoUri(lat, lon)))
        val chosen =
            if (geo.resolveActivity(context.packageManager) != null) {
                geo
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(mapsWebUri(lat, lon)))
            }
        return chosen.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
