package com.revel.obdgauge.app.van

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberMarkerState
import com.revel.obdgauge.app.BuildConfig
import com.revel.obdgauge.app.R

// OBD-100: the REAL map — only VanRoute wires this in. Never referenced by VanScreen's default slot, the demo
// flavor's tests or Roborazzi.

private const val ANCHOR_CENTER = 0.5f
private const val ICON_PX = 96
private const val ICON_STROKE_PX = 5f
private const val ICON_NOTCH = 0.72f
private const val ICON_DOT_RADIUS_FRACTION = 0.18f
private const val BLUE = 0xFF3D9BFF.toInt()

/** True only when the app has a Maps key AND this device has usable Play Services. */
internal fun canShowGoogleMap(context: Context): Boolean =
    BuildConfig.MAPS_API_KEY.isNotBlank() &&
        runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        }.getOrDefault(false)

/** The map slot for the real app: GoogleMap when [canShowGoogleMap], otherwise the muted [VanMapPlaceholder]. */
@Composable
fun GuardedVanMap(
    location: VanLocation,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val available = remember { canShowGoogleMap(context) }
    if (available) {
        VanGoogleMap(location, modifier, onClick)
    } else {
        VanMapPlaceholder(location, modifier, onClick)
    }
}

@Composable
private fun VanGoogleMap(
    location: VanLocation,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val center = mapCenter(location)
    val marker = mapMarker(location)
    // Seed the initial camera in the state builder (no CameraUpdateFactory — that class isn't initialized
    // until the map renderer attaches, so calling it on first composition NPEs: "CameraUpdateFactory is
    // not initialized"). Setting `position` directly is an instant move and needs no factory.
    val cameraState =
        rememberCameraPositionState {
            if (center != null) {
                position = CameraPosition.fromLatLngZoom(LatLng(center.lat, center.lon), center.zoom)
            }
        }
    val style = remember { MapStyleOptions.loadRawResourceStyle(context, R.raw.van_map_style) }
    LaunchedEffect(center) {
        if (center != null) {
            cameraState.position =
                CameraPosition.fromLatLngZoom(LatLng(center.lat, center.lon), center.zoom)
        }
    }
    GoogleMap(
        modifier = modifier,
        cameraPositionState = cameraState,
        properties = MapProperties(mapStyleOptions = style),
        uiSettings =
            MapUiSettings(
                zoomControlsEnabled = false,
                compassEnabled = false,
                mapToolbarEnabled = false,
                myLocationButtonEnabled = false,
                scrollGesturesEnabled = false,
                rotationGesturesEnabled = false,
                tiltGesturesEnabled = false,
            ),
        onMapClick = { onClick() },
    ) {
        if (marker != null) {
            // rememberMarkerState only reads `position` on first composition; push live updates so the
            // marker follows the recentred camera when the van's reported position changes.
            val markerState = rememberMarkerState(position = LatLng(marker.lat, marker.lon))
            LaunchedEffect(marker.lat, marker.lon) { markerState.position = LatLng(marker.lat, marker.lon) }
            // Always a small blue dot — no heading arrow, so no rotation.
            val icon = remember { markerIcon(arrow = false) }
            Marker(
                state = markerState,
                icon = icon,
                rotation = 0f,
                flat = true,
                anchor = Offset(ANCHOR_CENTER, ANCHOR_CENTER),
                onClick = {
                    onClick()
                    true
                },
            )
        }
    }
}

/** Blue heading arrow (nose up; the Marker rotates it) or, with [arrow] false, a plain blue dot. */
private fun markerIcon(arrow: Boolean): BitmapDescriptor {
    val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BLUE }
    val stroke =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = ICON_STROKE_PX
            strokeJoin = Paint.Join.ROUND
        }
    val s = ICON_PX.toFloat()
    if (arrow) {
        val path =
            Path().apply {
                moveTo(s / 2, ICON_STROKE_PX)
                lineTo(s - ICON_STROKE_PX, s - ICON_STROKE_PX)
                lineTo(s / 2, s * ICON_NOTCH)
                lineTo(ICON_STROKE_PX, s - ICON_STROKE_PX)
                close()
            }
        canvas.drawPath(path, fill)
        canvas.drawPath(path, stroke)
    } else {
        val r = s * ICON_DOT_RADIUS_FRACTION
        canvas.drawCircle(s / 2, s / 2, r, fill)
        canvas.drawCircle(s / 2, s / 2, r, stroke)
    }
    return BitmapDescriptorFactory.fromBitmap(bmp)
}
