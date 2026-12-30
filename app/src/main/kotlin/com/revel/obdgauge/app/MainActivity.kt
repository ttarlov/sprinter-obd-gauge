package com.revel.obdgauge.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color.TRANSPARENT
import android.os.Build
import android.os.Bundle
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.revel.obdgauge.app.gauge.DashboardViewModel
import com.revel.obdgauge.app.gauge.EngineOffPromptHost
import com.revel.obdgauge.app.gauge.GaugeDashboard
import com.revel.obdgauge.app.link.LinkController
import com.revel.obdgauge.app.maintenance.MaintenanceRoute
import com.revel.obdgauge.app.service.AppForegroundState
import com.revel.obdgauge.app.service.ObdConnectionService
import com.revel.obdgauge.app.settings.SettingsRoute
import com.revel.obdgauge.app.speed.SpeedSource
import com.revel.obdgauge.app.ui.theme.ObdGaugeTheme
import com.revel.obdgauge.app.van.VanRoute
import com.revel.obdgauge.app.van.widget.VanDeepLink
import com.revel.obdgauge.app.van.widget.VanRefreshScheduler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.util.Optional
import javax.inject.Inject

/**
 * Single-activity host. No `screenOrientation` lock in the manifest: a dash mount holds the
 * phone in landscape (the primary target, per [GaugeDashboard]'s layout), but the app must
 * not crash or clip if it ends up in portrait — see OBD-10 AC.
 *
 * [DashboardViewModel] is `@HiltViewModel`-annotated; `@AndroidEntryPoint` below patches this
 * Activity's default `ViewModelProvider.Factory` so the plain Compose `viewModel()` call
 * resolves it with its Hilt-injected constructor — no `hilt-navigation-compose` dependency
 * needed for a single-Activity app with no nav graph. OBD-21's settings screen (and OBD-79's
 * Maintenance section) are reached the same way: a `mutableStateOf<Screen>` swap below, not a
 * nav library.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    /**
     * OBD-25: the connect entry point, present on `prod` and `Optional.empty()` on `demo` (which
     * has no link — see `LinkController`'s KDoc for why the binding is optional rather than
     * defaulted). Absent means the dashboard renders with no Connect button, exactly as before.
     */
    @Inject
    lateinit var linkController: Optional<LinkController>

    /**
     * OBD-61: the GPS speed provider, present on `prod` and `Optional.empty()` on `demo` (which
     * has no GPS — see `SpeedSource`'s KDoc). Started/stopped with this Activity's foreground
     * lifecycle ([onStart]/[onStop]) so GPS is never polled in the background, and only once
     * `ACCESS_FINE_LOCATION` is granted. Absent, or denied, means the correction feature stays
     * dormant (factor 1.0) — the Speed tile just shows the raw ECU speed.
     */
    @Inject
    lateinit var speedSource: Optional<SpeedSource>

    /**
     * OBD-71: half of `EngineOffPromptController`'s "user present" signal — set in [onStart]/
     * [onStop], the same foreground/visible lifecycle pair [speedSource] already follows. See
     * [AppForegroundState]'s KDoc for the other half (screen-interactive, read by the service).
     */
    @Inject
    lateinit var appForegroundState: AppForegroundState

    /**
     * OBD-25 / OBD-17: the BLE runtime permissions, requested **at the connect moment** rather
     * than at launch — same flow `ConsoleActivity` has run since OBD-19, and for the same reason:
     * a permission prompt makes sense when the user has just asked for a dongle, and is noise
     * when they have just opened a gauge. `:core:ble` reports what is missing
     * (`BleObdLink.missingPermissions`, API-level-aware via `BlePermissionPolicy`) and never
     * prompts itself; this is where the prompting lives.
     *
     * A denial is not an error state to render: `connect()` would have parked the link in
     * `LinkState.Error(PermissionDenied)` anyway, which the banner already says in words, so the
     * result handler simply does not connect. Registered as a field for the Activity Result
     * API's before-STARTED requirement, like the notification request below it.
     */
    private val requestBlePermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants.isNotEmpty() && grants.values.all { granted -> granted }) {
                connectNow()
            }
        }

    // B6 (OBD-24 review): registered as a field, not inline in
    // onCreate — the Activity Result API requires this before the Activity reaches STARTED,
    // same constraint ConsoleActivity's own requestPermissions already follows. No-op result
    // handler: a denial doesn't change app behavior (ObdConnectionService.areNotificationsSafeToPost
    // already degrades to "service runs, notification silently doesn't post" either way) — this
    // launch exists only to give the OS prompt a chance to appear on first launch instead of
    // leaving OBD-24's persistent-notification AC permanently unreachable on a fresh 13+ install.
    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /**
     * OBD-61: FINE_LOCATION for GPS speed. Requested once on first launch (like
     * [requestNotificationPermission]); on grant, the GPS provider is started immediately so the
     * feature is live this session rather than only after the next foreground. A denial is not an
     * error to render — the correction simply stays at factor 1.0.
     */
    private val requestLocationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startSpeedSource()
        }

    /** OBD-98: set by a van-widget tap (cold start or [onNewIntent]); the composable consumes it. */
    private val openVanRequested = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (VanDeepLink.consumeOpenVan(intent)) openVanRequested.value = true
        // A widget tap while the app is already running arrives here (the intent is SINGLE_TOP).
        addOnNewIntentListener { if (VanDeepLink.consumeOpenVan(it)) openVanRequested.value = true }
        // Explicit dark scrims for both bars: ObdGaugeTheme forces dark unconditionally (see
        // its KDoc), so the system bars must match rather than follow the device's own
        // light/dark setting — the no-arg enableEdgeToEdge() ties bar style to system theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(TRANSPARENT),
        )
        requestNotificationPermissionIfNeeded()
        requestLocationPermissionIfNeeded()
        // OBD-24: starts the connection foreground service once per process, the moment the app
        // is opened — "the app's connection lifecycle," not "the Activity's." The service is
        // idempotent to a repeat start (ObdConnectionService.onStartCommand doesn't re-trigger
        // ConnectionServiceController.start(), which itself no-ops while already running), so
        // re-entering MainActivity (e.g. after a config change) never spins up a second poll loop.
        ContextCompat.startForegroundService(this, Intent(this, ObdConnectionService::class.java))
        // OBD-25 remembered-device fast path: if this phone has connected to a dongle before and
        // every permission is already granted, reconnect without the user tapping anything —
        // key-on, phone on the mount, gauges live. Silent no-op otherwise (including all of
        // `demo`), which is what leaves the banner's Connect action as the visible way in rather
        // than throwing a permission dialog at a launch. Guards live in
        // `BleLinkController.connectIfRemembered`; this is the only automatic connect in the app.
        lifecycleScope.launch { linkController.orElse(null)?.connectIfRemembered() }
        setContent { ObdGaugeTheme { DashboardOrSettings() } }
    }

    /**
     * The app's one screen swap (dashboard vs. OBD-21 settings vs. OBD-79 Maintenance) plus every
     * piece of [DashboardViewModel] state the dashboard needs — pulled out of [onCreate] (OBD-72:
     * adding `renderStyles`/`scales` pushed that function's body past detekt's `LongMethod` line
     * count) rather than trimmed down, since every collected `StateFlow` here is genuinely
     * load-bearing.
     */
    @Composable
    private fun DashboardOrSettings() {
        val viewModel: DashboardViewModel = viewModel()
        // Lifecycle-aware: pauses collection (and, via DashboardViewModel's
        // WhileSubscribed producer, the underlying data source) when this Activity
        // isn't STARTED, rather than collecting for as long as the Activity exists.
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val gaugeOrder by viewModel.gaugeOrder.collectAsStateWithLifecycle()
        val gridLayoutsByColumns by viewModel.gridLayoutsByColumns.collectAsStateWithLifecycle()
        val thresholds by viewModel.thresholds.collectAsStateWithLifecycle()
        val renderStyles by viewModel.renderStyles.collectAsStateWithLifecycle()
        val scales by viewModel.scales.collectAsStateWithLifecycle()
        val keepScreenOn by viewModel.keepScreenOn.collectAsStateWithLifecycle()
        val showConnectionStatus by viewModel.showConnectionStatus.collectAsStateWithLifecycle()
        val immersiveMode by viewModel.immersiveMode.collectAsStateWithLifecycle()
        val recordingState by viewModel.recordingState.collectAsStateWithLifecycle()
        val engineOffAction by viewModel.engineOffAction.collectAsStateWithLifecycle()
        val showPreflightChecklist by viewModel.showPreflightChecklist.collectAsStateWithLifecycle()
        val preflightChecklistItems by viewModel.preflightChecklistItems.collectAsStateWithLifecycle()

        // OBD-71: a no-op for every EngineOffAction except ShowPrompt — see its KDoc.
        EngineOffPromptHost(action = engineOffAction, onKeepMonitoring = viewModel::keepMonitoring)

        // Both window behaviors follow their persisted settings live — no restart. OBD-21:
        // FLAG_KEEP_SCREEN_ON clears the moment it flips off. OBD-83: only the nav bar is hidden
        // (sticky-immersive; swipe up reveals it transiently) and re-shown — statusBars() is
        // deliberately never touched. Kept in one effect (re-applying either on the other's change
        // is idempotent), body factored into the top-level [applyWindowBehavior] (OBD-91: keeps
        // this composable under detekt's LongMethod bar without adding another member function —
        // see that function's own KDoc).
        LaunchedEffect(keepScreenOn, immersiveMode) { applyWindowBehavior(window, keepScreenOn, immersiveMode) }

        var screen by remember { mutableStateOf(Screen.DASHBOARD) }
        val vanRequested by openVanRequested
        LaunchedEffect(vanRequested) {
            if (vanRequested) {
                screen = Screen.VAN
                openVanRequested.value = false
            }
        }
        when (screen) {
            Screen.SETTINGS -> SettingsRoute(onBack = { screen = Screen.DASHBOARD })
            Screen.MAINTENANCE -> MaintenanceRoute(onBack = { screen = Screen.DASHBOARD })
            Screen.VAN -> VanRoute(onBack = { screen = Screen.DASHBOARD })
            Screen.DASHBOARD ->
                // OBD-91: the blur/dim + checklist card render INSIDE GaugeDashboard's own Box,
                // last (topmost), the same "last child of the Box" placement GaugeEditorOverlay
                // already uses — see that composable's KDoc. Keeps this call site a plain
                // passthrough of ViewModel state, same shape as every other param here.
                GaugeDashboard(
                    uiState = uiState,
                    gaugeOrder = gaugeOrder,
                    gridLayoutsByColumns = gridLayoutsByColumns,
                    thresholds = thresholds,
                    renderStyles = renderStyles,
                    scales = scales,
                    showConnectionStatus = showConnectionStatus,
                    onSettingsClick = { screen = Screen.SETTINGS },
                    onMaintenanceClick = { screen = Screen.MAINTENANCE },
                    onVanClick = { screen = Screen.VAN },
                    onSwapGauge = viewModel::swapGauge,
                    onAddGauge = viewModel::addGauge,
                    onAddGaugeAt = viewModel::addGaugeAt,
                    onRemoveGauge = viewModel::removeGauge,
                    onResizeGauge = viewModel::resizeGauge,
                    onSetThreshold = viewModel::setThreshold,
                    onSetRenderStyle = viewModel::setRenderStyle,
                    onMoveGauge = viewModel::moveGauge,
                    // null on `demo` — no link, so no button (GaugeDashboard's KDoc).
                    onConnect = if (linkController.isPresent) ::requestConnect else null,
                    recordingState = recordingState,
                    onStartRecording = viewModel::startRecording,
                    onStopRecording = viewModel::stopRecording,
                    showPreflightChecklist = showPreflightChecklist,
                    preflightChecklistItems = preflightChecklistItems,
                    onDismissPreflightChecklist = viewModel::dismissPreflightChecklist,
                )
        }
    }

    /** OBD-79: the app's top-level screen swap — [DashboardOrSettings]'s own local nav state. OBD-97 adds VAN. */
    private enum class Screen { DASHBOARD, SETTINGS, MAINTENANCE, VAN }

    /**
     * The banner's Connect/Retry tap: request exactly what's missing, then connect — or connect
     * straight away when nothing is missing. Mirrors `ConsoleActivity.requestConnect`.
     */
    private fun requestConnect() {
        val controller = linkController.orElse(null) ?: return
        val missing = controller.missingPermissions
        if (missing.isEmpty()) {
            connectNow()
        } else {
            requestBlePermissions.launch(missing.toTypedArray())
        }
    }

    /**
     * The one user-gesture-driven `connect()` in the app (the other caller is
     * `connectIfRemembered` at launch). Everything after this — retry cadence, backoff, giving up
     * — belongs to `:core:ble`'s reconnect machine; see `LinkController`'s ownership KDoc.
     *
     * OBD-82: also (re)starts [ObdConnectionService], exactly like [onCreate]'s launch-time call —
     * idempotent for the same reason (`onStartCommand` only acts on `ACTION_STOP`,
     * `ConnectionServiceController.start()` no-ops while already running). This matters because the
     * OBD-69 idle-stop and OBD-71 engine-off-stop both `stopSelf()` the service: without this, a
     * later Connect tap only re-armed the link — nothing left alive to restart the parked poll loop
     * once it reached `Ready` again, so gauges stayed frozen until a full quit+relaunch. Ordered
     * before `connect()` so the freshly (re)started `ConnectionServiceController` is already
     * collecting `connection` by the time the link moves; even if the link somehow won the race
     * (already `Ready` when the controller's collector attaches), that collector's `wasReady` starts
     * `false` per-launch, so a currently-`Ready` first emission still reads as `becameReady` and
     * resumes polling — see `ConnectionServiceControllerTest`'s "already Ready" case.
     */
    private fun connectNow() {
        ContextCompat.startForegroundService(this, Intent(this, ObdConnectionService::class.java))
        lifecycleScope.launch { linkController.orElse(null)?.connect() }
    }

    /**
     * OBD-61: GPS speed updates follow the Activity's foreground lifecycle — started when it
     * becomes visible, stopped when it leaves. [startSpeedSource] is a no-op without the
     * permission or on `demo` (empty [speedSource]), and [SpeedSource.start]/`stop` are
     * idempotent, so a config-change round-trip never leaks a second listener.
     */
    override fun onStart() {
        super.onStart()
        startSpeedSource()
        appForegroundState.setForeground(true)
        // OBD-98: app open → refresh the van widget (no-op when none is on a home screen).
        VanRefreshScheduler.onAppOpen(this)
    }

    override fun onStop() {
        super.onStop()
        speedSource.orElse(null)?.stop()
        appForegroundState.setForeground(false)
    }

    /** Starts GPS speed updates iff the permission is granted and a provider exists. */
    private fun startSpeedSource() {
        if (hasLocationPermission()) {
            speedSource.orElse(null)?.start()
        }
    }

    /** OBD-61: requests FINE_LOCATION once, only when needed, not already granted, and available. */
    private fun requestLocationPermissionIfNeeded() {
        if (speedSource.isEmpty || hasLocationPermission()) return
        requestLocationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** B6: requests POST_NOTIFICATIONS once, only when it's both needed and not already granted. */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val alreadyGranted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        if (!alreadyGranted) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

/**
 * [DashboardOrSettings]'s window-behavior effect body, factored out to a top-level function (not
 * another [MainActivity] member — that would just trade its `LongMethod` violation for a
 * `TooManyFunctions` one) per OBD-21/OBD-83: FLAG_KEEP_SCREEN_ON on/off, and the nav bar
 * hidden-with-swipe-to-reveal/shown split — see [DashboardOrSettings]'s own call site comment.
 */
private fun applyWindowBehavior(
    window: Window,
    keepScreenOn: Boolean,
    immersiveMode: Boolean,
) {
    if (keepScreenOn) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    val controller = WindowInsetsControllerCompat(window, window.decorView)
    if (immersiveMode) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.navigationBars())
    } else {
        controller.show(WindowInsetsCompat.Type.navigationBars())
    }
}
