package cn.happyoyster.opensdk.demo

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import cn.happyoyster.opensdk.demo.app.SdkDemoAppState
import cn.happyoyster.opensdk.demo.app.SdkDemoError
import cn.happyoyster.opensdk.demo.app.DemoListQuery
import cn.happyoyster.opensdk.demo.app.DemoTab
import cn.happyoyster.opensdk.demo.config.SdkDemoConfigStore
import cn.happyoyster.opensdk.demo.features.create.CreateTab
import cn.happyoyster.opensdk.demo.features.history.HistoryTab
import cn.happyoyster.opensdk.demo.features.play.PlayTab
import cn.happyoyster.opensdk.demo.features.profile.ProfileTab
import cn.happyoyster.opensdk.demo.features.travel.TravelControls
import cn.happyoyster.opensdk.demo.features.travel.TravelScreen
import cn.happyoyster.opensdk.demo.sdk.DemoSdkSession
import cn.happyoyster.opensdk.demo.ui.ErrorBanner
import cn.happyoyster.opensdk.demo.ui.SdkDemoTabBar
import cn.happyoyster.opensdk.demo.ui.SdkDemoTheme
import cn.happyoyster.opensdk.demo.ui.DemoModeFilter
import cn.happyoyster.opensdk.demo.ui.DemoOutlinedButton
import cn.happyoyster.opensdk.demo.ui.DemoPageHeader
import cn.happyoyster.opensdk.demo.ui.DemoTimeOrder
import cn.happyoyster.opensdk.demo.ui.withSdkDemoLanguage

class SdkDemoActivity : ComponentActivity() {
    private val requestRecordAudio =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = true
        // Recommended for Adventure sendCommand compatibility on some devices.
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestRecordAudio.launch(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            SdkDemoTheme {
                SdkDemoApp()
            }
        }
    }
}

@Composable
private fun SdkDemoError.message(): String =
    when (this) {
        is SdkDemoError.Action -> stringResource(
            R.string.status_error_message,
            stringResource(actionResId),
            detail,
        )
        is SdkDemoError.Sdk -> stringResource(R.string.status_sdk_error, code, detail)
    }

@Composable
private fun SdkDemoApp() {
    var worldModeFilter by rememberSaveable { mutableStateOf(DemoModeFilter.Wander) }
    var worldTimeOrder by rememberSaveable { mutableStateOf(DemoTimeOrder.NewestFirst) }
    var historyModeFilter by rememberSaveable { mutableStateOf(DemoModeFilter.Wander) }
    var historyTimeOrder by rememberSaveable { mutableStateOf(DemoTimeOrder.NewestFirst) }
    val context = LocalContext.current
    val activityResultRegistryOwner = checkNotNull(LocalActivityResultRegistryOwner.current) {
        "SdkDemoActivity must provide an ActivityResultRegistryOwner"
    }
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val state = remember(appContext) {
        SdkDemoAppState(
            appContext = appContext,
            scope = scope,
            store = SdkDemoConfigStore(appContext),
            sdkSession = DemoSdkSession(appContext),
            worldQuery = { DemoListQuery(worldModeFilter, worldTimeOrder) },
            historyQuery = { DemoListQuery(historyModeFilter, historyTimeOrder) },
            showCreatedMode = { kind ->
                worldModeFilter = DemoModeFilter.entries.first { it.kind == kind }
                worldTimeOrder = DemoTimeOrder.NewestFirst
            },
        )
    }
    val localizedContext = remember(context, state.config.language) {
        context.withSdkDemoLanguage(state.config.language)
    }

    DisposableEffect(state) {
        onDispose { state.disposeSdkListener() }
    }

    CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalActivityResultRegistryOwner provides activityResultRegistryOwner,
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val travel = state.activeTravel
            if (travel != null) {
                BackHandler(enabled = true, onBack = state::endTravel)
                TravelScreen(
                    errorMessage = state.error?.message(),
                    onDismissError = state::dismissError,
                    travel = travel,
                ) { modifier ->
                    TravelControls(
                        modifier = modifier,
                        travel = travel,
                        status = state.travelStatus,
                        pausing = state.pausing,
                        transition = state.travelTransition,
                        recovering = state.recovering,
                        ending = state.endingTravel,
                        instructText = state.instructText,
                        sendingInstruct = state.sendingInstruct,
                        rewindToSec = state.rewindToSec,
                        scriptListPresets = state.scriptListPresets,
                        updateScriptPresetId = state.updateScriptPresetId,
                        updateScriptDraft = state.updateScriptDraft,
                        updatingScript = state.updatingScript,
                        onInstructChange = { state.instructText = it },
                        onRewindChange = { state.rewindToSec = it },
                        onCommand = state::sendCommand,
                        onSendInstruct = state::sendInstruct,
                        onUpdatePresetSelect = state::selectUpdateScriptPreset,
                        onUpdateScriptDraftChange = { state.updateScriptDraft = it },
                        onUpdateScript = state::updateScript,
                        onPause = state::pauseTravel,
                        onResume = state::resumeTravel,
                        onRewind = state::rewindTravel,
                        onEnd = state::endTravel,
                    )
                }
            } else {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        SdkDemoTabBar(
                            selectedTab = state.selectedTab,
                            onSelect = state::selectTab,
                        )
                    },
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .padding(padding)
                            .fillMaxSize()
                            .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!state.config.configured && state.selectedTab != DemoTab.Profile) {
                            val creating = state.selectedTab == DemoTab.Create
                            if (!creating) {
                                DemoPageHeader(
                                    title = stringResource(if (state.selectedTab == DemoTab.Play) R.string.play_title else R.string.history_title),
                                    description = stringResource(R.string.setup_required),
                                )
                            }
                            DemoOutlinedButton(
                                onClick = { state.selectTab(DemoTab.Profile) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.open_settings)) }
                            if (!creating) return@Column
                        }
                        if (state.selectedTab != DemoTab.Play) {
                            ErrorBanner(state.screenError?.message(), state::dismissError)
                        }
                        when (state.selectedTab) {
                            DemoTab.Create -> CreateTab(
                                form = state.createForm,
                                canCreateWorld = state.config.configured && state.canChangeWorld,
                                creating = state.creatingWorld,
                                scriptListPresets = state.scriptListPresets,
                                onFormChange = { state.createForm = it },
                                onCreate = state::createWorld,
                            )
                            DemoTab.Play -> PlayTab(
                                errorMessage = state.screenError?.message(),
                                onDismissError = state::dismissError,
                                worlds = state.visibleWorlds,
                                pendingAction = state.pendingAction,
                                actionsEnabled = state.canChangeWorld,
                                modeFilter = worldModeFilter,
                                timeOrder = worldTimeOrder,
                                onModeFilterChange = {
                                    if (worldModeFilter != it) {
                                        worldModeFilter = it
                                        state.selectTab(DemoTab.Play)
                                    }
                                },
                                onTimeOrderChange = {
                                    if (worldTimeOrder != it) {
                                        worldTimeOrder = it
                                        state.selectTab(DemoTab.Play)
                                    }
                                },
                                language = state.config.language,
                                coverRefreshKey = state.coverRefreshKey,
                                loadingCoverWorldIds = state.coverLoadingWorldIds,
                                refreshing = state.refreshingWorlds,
                                pageStatus = state.worldPageStatus,
                                onLoadMore = state::loadMoreWorlds,
                                onRefresh = { state.refreshWorlds(showResultToast = true) },
                                onStart = state::startTravel,
                                onDelete = state::deleteWorld,
                                onLoadCover = state::loadWorldCover,
                            )
                            DemoTab.History -> HistoryTab(
                                travels = state.travels,
                                modeFilter = historyModeFilter,
                                timeOrder = historyTimeOrder,
                                onModeFilterChange = {
                                    if (historyModeFilter != it) {
                                        historyModeFilter = it
                                        state.selectTab(DemoTab.History)
                                    }
                                },
                                onTimeOrderChange = {
                                    if (historyTimeOrder != it) {
                                        historyTimeOrder = it
                                        state.selectTab(DemoTab.History)
                                    }
                                },
                                artifactsByTravelId = state.artifactsByTravelId,
                                artifactLoadingTravelIds = state.artifactLoadingTravelIds,
                                artifactPendingTravelIds = state.artifactPendingTravelIds,
                                artifactFailedTravelIds = state.artifactFailedTravelIds,
                                artifactRefreshKey = state.artifactRefreshKey,
                                worldDetailsById = state.worldDetailsById,
                                language = state.config.language,
                                refreshing = state.refreshingTravels,
                                pageStatus = state.travelPageStatus,
                                onLoadMore = state::loadMoreTravels,
                                onLoadWorldDetail = state::loadHistoryWorldDetail,
                                onRefresh = { state.refreshTravels(showResultToast = true) },
                                onLoadArtifacts = { state.loadTravelArtifacts(it, showError = true) },
                                onDownloadVideo = state::downloadVideo,
                            )
                            DemoTab.Profile -> ProfileTab(
                                config = state.config,
                                applying = state.applyingConfiguration,
                                canApply = state.canChangeWorld,
                                onConfigChange = state::persist,
                                onApplyConfiguration = state::applyEndpointConfiguration,
                            )
                        }
                    }
                }
            }
        }
    }
}
