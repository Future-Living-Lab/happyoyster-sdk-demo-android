package cn.happyoyster.opensdk.demo.app

import android.app.DownloadManager
import android.content.Context
import android.os.Environment
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import cn.happyoyster.opensdk.ModeValue
import cn.happyoyster.opensdk.AdventureCommand
import cn.happyoyster.opensdk.HappyOysterListener
import cn.happyoyster.opensdk.SDKError
import cn.happyoyster.opensdk.TravelStatusValue
import cn.happyoyster.opensdk.demo.R
import cn.happyoyster.opensdk.demo.config.SdkDemoConfig
import cn.happyoyster.opensdk.demo.config.SdkDemoConfigStore
import cn.happyoyster.opensdk.demo.config.SdkDemoLanguage
import cn.happyoyster.opensdk.demo.config.isApiHost
import cn.happyoyster.opensdk.demo.config.isGatewayUrl
import cn.happyoyster.opensdk.demo.gateway.DemoGatewayClient
import cn.happyoyster.opensdk.demo.gateway.DemoGatewayException
import cn.happyoyster.opensdk.demo.gateway.DemoTravel
import cn.happyoyster.opensdk.demo.gateway.DemoWorld
import cn.happyoyster.opensdk.demo.gateway.ScriptListPayload
import cn.happyoyster.opensdk.demo.gateway.StoryCreationModel
import cn.happyoyster.opensdk.demo.gateway.TempApiKey
import cn.happyoyster.opensdk.demo.gateway.TravelArtifacts
import cn.happyoyster.opensdk.demo.gateway.WorldKind
import cn.happyoyster.opensdk.demo.gateway.toWorldKindOrNull
import cn.happyoyster.opensdk.demo.gateway.withFirstFrame
import cn.happyoyster.opensdk.demo.sdk.DemoSdkSession
import cn.happyoyster.opensdk.demo.sdk.isTravelBusyError
import cn.happyoyster.opensdk.demo.ui.sdkDemoMessage
import cn.happyoyster.opensdk.demo.ui.replaceWorld
import cn.happyoyster.opensdk.demo.ui.withSdkDemoLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private fun Int.isFatalTravelError(): Boolean =
    this == 105001 || // RTC connection failed.
        this == 105002 || // RTC join timed out.
        this == 105003 || // First video frame timed out.
        this == 105006 || // No-stream auto end.
        this == 108001 // Remote feature gate disabled the SDK.

private const val DOWNLOAD_STATUS_POLL_INTERVAL_MS = 1_000L

/**
 * State holder for the demo app: owns all UI state and every SDK/Gateway
 * action, so the composables only render and forward events.
 */
internal class SdkDemoAppState(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val store: SdkDemoConfigStore,
    private val sdkSession: DemoSdkSession,
    private val worldQuery: () -> DemoListQuery,
    private val historyQuery: () -> DemoListQuery,
    private val showCreatedMode: (WorldKind) -> Unit,
) {
    var config by mutableStateOf(store.load())
        private set
    var selectedTab by mutableStateOf(DemoTab.Profile)
        private set
    var error by mutableStateOf<SdkDemoError?>(null)
        private set
    val screenError get() = visibleDemoError(error, selectedTab.takeIf { activeTravel == null }, tabErrors)

    var worlds by mutableStateOf<List<DemoWorld>>(emptyList())
        private set
    // A new query uses the shared cache until the gateway returns its first window.
    private var listedWorldIds by mutableStateOf<Set<String>?>(null)
    val visibleWorlds get() = visibleWorldRows(worlds, listedWorldIds, retainedCreatedWorldIds, deletedWorldIds)
    var worldPageStatus by mutableStateOf(DemoPageStatus.Complete)
        private set
    var refreshingWorlds by mutableStateOf(false)
        private set
    var coverLoadingWorldIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var coverRefreshKey by mutableIntStateOf(0)
        private set

    var travels by mutableStateOf<List<DemoTravel>>(emptyList())
        private set
    private var travelCache = DemoTravelListCache()
    var travelPageStatus by mutableStateOf(DemoPageStatus.Complete)
        private set
    var refreshingTravels by mutableStateOf(false)
        private set
    var artifactsByTravelId by mutableStateOf<Map<String, TravelArtifacts>>(emptyMap())
        private set
    var artifactLoadingTravelIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var artifactPendingTravelIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var artifactFailedTravelIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var artifactRefreshKey by mutableIntStateOf(0)
        private set
    var worldDetailsById by mutableStateOf<Map<String, DemoWorld>>(emptyMap())
        private set

    var activeTravel by mutableStateOf<ActiveTravel?>(null)
        private set
    var travelStatus by mutableStateOf<TravelStatusValue?>(null)
        private set
    var travelTransition by mutableStateOf(DemoTravelTransition())
        private set
    val pausing: Boolean get() = travelTransition.operation == DemoTravelTransition.Operation.Pause
    val recovering: Boolean get() = travelTransition.operation in setOf(
        DemoTravelTransition.Operation.Resume, DemoTravelTransition.Operation.Rewind,
    )
    var creatingWorld by mutableStateOf(false)
        private set
    var endingTravel by mutableStateOf(false)
        private set

    var createForm by mutableStateOf(CreateWorldForm())
    var instructText by mutableStateOf("")
    var sendingInstruct by mutableStateOf(false)
        private set
    var rewindToSec by mutableStateOf("8")
    var updateScriptPresetId by mutableStateOf<String?>(null)
    var updateScriptDraft by mutableStateOf("")
    var updatingScript by mutableStateOf(false)
        private set

    /** Bundled 45-turn ScriptList presets; empty when the asset fails to load. */
    val scriptListPresets: List<ScriptListPreset> by lazy {
        runCatching { ScriptListPresets.load(appContext) }
            .onFailure {
                SdkDemoLog.add(SdkDemoLogKind.ERROR, "scriptlist presets load", it.sdkDemoLogString())
            }
            .getOrDefault(emptyList())
    }

    var pendingAction by mutableStateOf<PendingWorldAction?>(null)
        private set
    var applyingConfiguration by mutableStateOf(false)
        private set
    val canChangeWorld get() = pendingAction == null && !creatingWorld && !applyingConfiguration && activeTravel == null
    private var awaitingFailureDetail = false
    private val worldBuildJobs = mutableMapOf<String, Job>()
    private val retainedCreatedWorldIds = mutableSetOf<String>()
    private val deletedWorldIds = mutableSetOf<String>()
    private var gatewayEpoch = 0L
    private var worldPager: DemoListPager<DemoWorld>? = null
    private var travelPager: DemoListPager<DemoTravel>? = null
    private var worldListJob: Job? = null
    private var travelListJob: Job? = null
    private val tabErrors = mutableStateMapOf<DemoTab, SdkDemoError>()
    private val loadingWorldDetailIds = mutableSetOf<String>()
    private var coverRequestedWorldIds by mutableStateOf<Set<String>>(emptySet())
    private var artifactRequestedTravelIds by mutableStateOf<Set<String>>(emptySet())
    private val inaccessibleWorldDetailIds = mutableSetOf<String>()
    private val downloadIds = mutableSetOf<Long>()
    private val coverRequestLimiter = Semaphore(permits = 2)
    private val worldDetailRequestLimiter = Semaphore(permits = 4)
    private var sdkListenerRegistered = false

    private var cachedLocalizedContext: Pair<SdkDemoLanguage, Context>? = null
    private val localizedContext: Context
        get() {
            val language = config.language
            cachedLocalizedContext
                ?.let { (cachedLanguage, context) -> if (cachedLanguage == language) return context }
            return appContext.withSdkDemoLanguage(language)
                .also { cachedLocalizedContext = language to it }
        }

    private val temporaryKeys = TravelKeyCache()
    private var cachedGatewayClient: DemoGatewayClient? = null
    private val gatewayClient: DemoGatewayClient?
        get() {
            if (!config.configured) return null
            return cachedGatewayClient ?: DemoGatewayClient(config.gatewayBaseUrl)
                .also { cachedGatewayClient = it }
        }

    private val listener = object : HappyOysterListener {
        override fun onStatusChanged(status: TravelStatusValue) {
            travelTransition = travelTransition.confirmed(status)
            travelStatus = status
            SdkDemoLog.add(SdkDemoLogKind.SDK_EVENT, "onStatusChanged", status.rawValue)
            if (status == TravelStatusValue.Completed || status == TravelStatusValue.Failed) {
                val hadActiveTravel = activeTravel != null
                awaitingFailureDetail = hadActiveTravel && status == TravelStatusValue.Failed
                leaveTravelScreen()
                if (hadActiveTravel && status == TravelStatusValue.Completed) {
                    toast(R.string.travel_auto_exited_completed, long = true)
                }
                refreshTravels(clearError = false)
            }
        }

        override fun onError(sdkError: SDKError) {
            val shouldLeaveTravel = activeTravel != null && sdkError.code.isFatalTravelError()
            val detail = sdkError.sdkDemoMessage(localizedContext)
            error = SdkDemoError.Sdk(
                code = sdkError.code,
                detail = detail,
            )
            if (awaitingFailureDetail || shouldLeaveTravel) {
                awaitingFailureDetail = false
                toast(detail, long = true)
            }
            if (shouldLeaveTravel) {
                leaveTravelScreen()
                refreshTravels(clearError = false)
            }
            SdkDemoLog.add(SdkDemoLogKind.ERROR, "onError", sdkError.sdkDemoLogString())
        }
    }

    private fun initializeSdkForWorld(mode: WorldKind, token: String) {
        val label = "HappyOyster.initialize"
        SdkDemoLog.add(SdkDemoLogKind.SDK_CALL, label, "mode=${mode.worldMode}, model=${mode.model}")
        awaitingFailureDetail = false
        sdkSession.initialize(config.sdkApiHostFor(mode), mode.model, token)
        // Re-initialization replaces the SDK runtime and clears its listeners.
        sdkListenerRegistered = false
        sdkSession.addListener(listener)
        sdkListenerRegistered = true
        SdkDemoLog.add(SdkDemoLogKind.SDK_RESULT, label, "ok")
    }

    fun disposeSdkListener() {
        worldBuildJobs.values.forEach { it.cancel() }
        worldBuildJobs.clear()
        if (!sdkListenerRegistered) return
        sdkSession.removeListener(listener)
        sdkListenerRegistered = false
    }

    fun applyEndpointConfiguration(gatewayBaseUrl: String, sdkApiHost: String, wanderSdkApiHost: String) {
        if (!canChangeWorld || !gatewayBaseUrl.isGatewayUrl() || !sdkApiHost.isApiHost()) return
        if (wanderSdkApiHost.isNotBlank() && !wanderSdkApiHost.isApiHost()) return
        val url = gatewayBaseUrl.trim().trimEnd('/')
        val host = sdkApiHost.trim()
        val wanderHost = wanderSdkApiHost.trim()
        applyingConfiguration = true
        tabErrors.remove(DemoTab.Profile)
        error = null
        scope.launch {
            try {
                val candidate = DemoGatewayClient(url)
                val mode = worldQuery().filter.kind ?: WorldKind.Wander
                val key = requestToken(candidate, mode)
                val next = config.copy(gatewayBaseUrl = url, sdkApiHost = host, wanderSdkApiHost = wanderHost)
                val changed = next != config
                if (changed) resetGatewayState()
                cachedGatewayClient = candidate
                temporaryKeys.clear()
                temporaryKeys[mode] = key
                persist(next)
                toast(R.string.config_applied_success)
                if (changed) selectTab(selectedTab)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cause: Exception) {
                tabErrors[DemoTab.Profile] = SdkDemoError.Action(
                    actionResId = R.string.apply_configuration,
                    detail = localizedContext.getString(R.string.gateway_connection_failed),
                )
                SdkDemoLog.add(
                    SdkDemoLogKind.ERROR,
                    localizedContext.getString(R.string.apply_configuration),
                    cause.sdkDemoLogString(),
                )
            } finally {
                applyingConfiguration = false
            }
        }
    }

    private fun resetGatewayState() {
        gatewayEpoch += 1
        worldListJob?.cancel()
        travelListJob?.cancel()
        worldPager = null
        travelPager = null
        listedWorldIds = null
        travelCache = DemoTravelListCache()
        tabErrors.clear()
        worldPageStatus = DemoPageStatus.Complete
        travelPageStatus = DemoPageStatus.Complete
        loadingWorldDetailIds.clear()
        worldBuildJobs.values.forEach { it.cancel() }
        worldBuildJobs.clear()
        retainedCreatedWorldIds.clear()
        deletedWorldIds.clear()
        worlds = emptyList()
        travels = emptyList()
        refreshingWorlds = false
        refreshingTravels = false
        artifactsByTravelId = emptyMap()
        artifactLoadingTravelIds = emptySet()
        artifactPendingTravelIds = emptySet()
        artifactFailedTravelIds = emptySet()
        artifactRequestedTravelIds = emptySet()
        worldDetailsById = emptyMap()
        coverRequestedWorldIds = emptySet()
        coverLoadingWorldIds = emptySet()
        inaccessibleWorldDetailIds.clear()
    }

    fun selectTab(tab: DemoTab) {
        if (tab != selectedTab) error = null
        selectedTab = tab
        if (!config.configured) return
        if (tab == DemoTab.Play) refreshWorlds()
        if (tab == DemoTab.History) refreshTravels()
    }

    fun persist(next: SdkDemoConfig) {
        config = next
        store.save(next)
    }

    fun refreshWorlds(showResultToast: Boolean = false, preserveWindow: Boolean = false) {
        val query = worldQuery()
        val previous = worldPager
        if (!preserveWindow && refreshingWorlds && previous?.query == query) return
        worldListJob?.cancel()
        if (previous?.query != query) listedWorldIds = null
        val windowSize = if (preserveWindow) {
            maxOf(previous?.windowSize ?: 0, visibleWorlds.count {
                query.filter.kind == null || it.mode.toWorldKindOrNull() == query.filter.kind
            })
        } else 0
        worldPager = DemoListPager(query, DemoWorld::encryptedWorldId, DemoWorld::mode, DemoWorld::createdAt,
            initialWindowSize = windowSize,
            fetch = { mode, page, size -> requireGatewayClient().listWorlds(mode, page, size) })
        tabErrors.remove(DemoTab.Play)
        if (viewingTab(DemoTab.Play)) error = null
        coverRequestedWorldIds = emptySet()
        refreshingWorlds = !preserveWindow
        loadWorldPage(showResultToast)
    }

    fun loadMoreWorlds() {
        if (worldPageStatus == DemoPageStatus.More || worldPageStatus == DemoPageStatus.Retry) loadWorldPage()
    }

    private fun loadWorldPage(showResultToast: Boolean = false) {
        val pager = worldPager ?: return
        val previousError = tabErrors[DemoTab.Play]
        worldPageStatus = DemoPageStatus.Loading
        worldListJob = scope.launch {
            SdkDemoLog.gatewayCall(
                label = "GET /server-api/worlds",
                render = { "count=${it.items.size}, hasMore=${it.hasMore}" },
            ) { pager.loadNext() }
                .onSuccess { page ->
                    if (worldPager !== pager) return@onSuccess
                    val listed = page.items.mapTo(mutableSetOf()) { it.encryptedWorldId } - deletedWorldIds
                    listedWorldIds = listed
                    if (tabErrors[DemoTab.Play] === previousError) tabErrors.remove(DemoTab.Play)
                    worlds = mergeWorldListSnapshot(
                        worlds, page.items, retainedCreatedWorldIds, deletedWorldIds,
                        complete = !page.hasMore, selectedMode = pager.query.filter.kind,
                    )
                    retainedCreatedWorldIds.removeAll(listed)
                    visibleWorlds.filter { it.needsBuildTracking() }.forEach(::trackWorldBuild)
                    if (refreshingWorlds) coverRefreshKey += 1
                    worldPageStatus = if (page.hasMore) DemoPageStatus.More else DemoPageStatus.Complete
                    if (showResultToast && viewingTab(DemoTab.Play)) toast(R.string.refresh_worlds_success)
                }
                .onFailure {
                    if (worldPager !== pager) return@onFailure
                    worldPageStatus = DemoPageStatus.Retry
                    report(R.string.action_load_worlds, it, DemoTab.Play)
                    if (showResultToast && viewingTab(DemoTab.Play)) toast(R.string.refresh_worlds_failed, long = true)
                }
            if (worldPager === pager) refreshingWorlds = false
        }
    }

    private fun trackWorldBuild(world: DemoWorld) {
        val worldId = world.encryptedWorldId
        if (!world.needsBuildTracking() || worldId in worldBuildJobs) return
        val mode = world.mode.toWorldKindOrNull() ?: return
        val client = gatewayClient ?: return
        val epoch = gatewayEpoch
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val completed = pollDemoWorldBuild(
                    query = {
                        coverRequestLimiter.withPermit { client.getBuildStatus(worldId, mode) }
                    },
                    onUpdate = { status ->
                        if (gatewayEpoch == epoch && worlds.any { it.encryptedWorldId == worldId }) {
                            worlds = worlds.replaceWorld(status)
                        }
                    },
                )
                if (!completed && gatewayEpoch == epoch) {
                    SdkDemoLog.add(SdkDemoLogKind.INFO, "world build", "still pending; refresh to check again")
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (cause: Exception) {
                if (gatewayEpoch == epoch) report(R.string.action_load_worlds, cause, DemoTab.Play)
            } finally {
                if (worldBuildJobs[worldId] === currentCoroutineContext()[Job]) worldBuildJobs.remove(worldId)
            }
        }
        worldBuildJobs[worldId] = job
        job.start()
    }

    suspend fun loadWorldCover(world: DemoWorld) {
        if (world.needsBuildTracking()) {
            trackWorldBuild(world)
            return
        }
        val epoch = gatewayEpoch
        val client = gatewayClient ?: return
        val worldId = world.encryptedWorldId
        if (!world.imageUrl.isNullOrBlank() || worldId in coverRequestedWorldIds || worldId in coverLoadingWorldIds) return
        coverLoadingWorldIds = coverLoadingWorldIds + worldId
        try {
            coverRequestLimiter.withPermit {
                if (gatewayEpoch != epoch) return
                SdkDemoLog.gatewayCall(
                    label = "GET /server-api/worlds/build-status",
                    render = { status -> "world=${status.encryptedWorldId}, firstFrame=${status.firstFrame != null}" },
                ) {
                    val mode = requireNotNull(world.mode.toWorldKindOrNull()) { "Unsupported world mode: ${world.mode}" }
                    client.getBuildStatus(worldId, mode)
                }
                    .onSuccess { status ->
                        if (gatewayEpoch != epoch || worlds.none { it.encryptedWorldId == worldId }) return@onSuccess
                        worlds = worlds.replaceWorld(status)
                    }
                    .onFailure {
                        if (gatewayEpoch != epoch) return@onFailure
                        SdkDemoLog.add(
                            SdkDemoLogKind.ERROR,
                            "cover status load",
                            "world=$worldId, ${it.sdkDemoLogString()}",
                        )
                    }
                // A completed lookup, even without a preview, waits for an explicit refresh.
                if (gatewayEpoch == epoch) coverRequestedWorldIds = coverRequestedWorldIds + worldId
            }
        } finally {
            if (gatewayEpoch == epoch) coverLoadingWorldIds = coverLoadingWorldIds - worldId
        }
    }

    fun refreshTravels(clearError: Boolean = true, showResultToast: Boolean = false) {
        val query = historyQuery()
        if (refreshingTravels && travelPager?.query == query) return
        travelListJob?.cancel()
        if (travelPager?.query != query) travels = travelCache.matching(query)
        travelPager = DemoListPager(query, DemoTravel::encryptedTravelId, DemoTravel::mode,
            time = { it.createdAt ?: it.endedAt },
            fetch = { mode, page, size -> requireGatewayClient().listTravels(mode, page, size) })
        if (clearError) {
            tabErrors.remove(DemoTab.History)
            if (viewingTab(DemoTab.History)) error = null
            artifactPendingTravelIds = emptySet()
            artifactFailedTravelIds = emptySet()
            artifactRequestedTravelIds = emptySet()
        }
        refreshingTravels = true
        loadTravelPage(showResultToast)
    }

    fun loadMoreTravels() {
        if (travelPageStatus == DemoPageStatus.More || travelPageStatus == DemoPageStatus.Retry) loadTravelPage()
    }

    private fun loadTravelPage(showResultToast: Boolean = false) {
        val pager = travelPager ?: return
        val previousError = tabErrors[DemoTab.History]
        travelPageStatus = DemoPageStatus.Loading
        travelListJob = scope.launch {
            SdkDemoLog.gatewayCall(
                label = "GET /server-api/travels",
                render = { "count=${it.items.size}, hasMore=${it.hasMore}" },
            ) { pager.loadNext() }
                .onSuccess { page ->
                    if (travelPager !== pager) return@onSuccess
                    if (tabErrors[DemoTab.History] === previousError) tabErrors.remove(DemoTab.History)
                    travelCache.remember(page, pager.query)
                    travels = page.items
                    if (refreshingTravels) artifactRefreshKey += 1
                    travelPageStatus = if (page.hasMore) DemoPageStatus.More else DemoPageStatus.Complete
                    if (showResultToast && viewingTab(DemoTab.History)) toast(R.string.refresh_travels_success)
                }
                .onFailure {
                    if (travelPager !== pager) return@onFailure
                    travelPageStatus = DemoPageStatus.Retry
                    report(R.string.action_load_travels, it, DemoTab.History)
                    if (showResultToast && viewingTab(DemoTab.History)) toast(R.string.refresh_travels_failed, long = true)
                }
            if (travelPager === pager) refreshingTravels = false
        }
    }

    fun loadTravelArtifacts(travel: DemoTravel, showError: Boolean = false) {
        val travelId = travel.encryptedTravelId
        if (
            travelId in artifactRequestedTravelIds ||
            travelId in artifactLoadingTravelIds ||
            artifactsByTravelId[travelId]?.video?.original?.url != null
        ) {
            return
        }
        val epoch = gatewayEpoch
        artifactRequestedTravelIds = artifactRequestedTravelIds + travelId
        artifactFailedTravelIds = artifactFailedTravelIds - travelId
        scope.launch {
            artifactLoadingTravelIds = artifactLoadingTravelIds + travelId
            SdkDemoLog.gatewayCall(
                label = "GET /server-api/travels/artifacts",
                render = { "video=${it.video?.original?.url != null}" },
            ) {
                val mode = requireNotNull(travel.mode.toWorldKindOrNull()) { "Unsupported travel mode: ${travel.mode}" }
                requireGatewayClient().getTravelArtifacts(travelId, mode)
            }
                .onSuccess { artifacts ->
                    if (gatewayEpoch != epoch) return@onSuccess
                    artifactsByTravelId = artifactsByTravelId + (travelId to artifacts)
                    artifactPendingTravelIds = if (artifacts.video?.original?.url.isNullOrBlank()) {
                        artifactPendingTravelIds + travelId
                    } else {
                        artifactPendingTravelIds - travelId
                    }
                }
                .onFailure {
                    if (gatewayEpoch != epoch) return@onFailure
                    if ((it as? DemoGatewayException)?.code == 404000) {
                        artifactPendingTravelIds = artifactPendingTravelIds + travelId
                        SdkDemoLog.add(
                            SdkDemoLogKind.INFO,
                            "travel artifact processing",
                            "travel=$travelId, ${it.sdkDemoLogString()}",
                        )
                    } else {
                        artifactFailedTravelIds = artifactFailedTravelIds + travelId
                        artifactRequestedTravelIds = artifactRequestedTravelIds - travelId
                        if (showError) report(R.string.action_load_artifacts, it, DemoTab.History)
                    }
                }
            if (gatewayEpoch == epoch) artifactLoadingTravelIds = artifactLoadingTravelIds - travelId
        }
    }

    fun downloadVideo(url: String) {
        runCatching {
            val uri = url.toUri()
            val fileName = uri.lastPathSegment
                ?.substringBefore('?')
                ?.takeIf { it.isNotBlank() }
                ?: "happy-oyster-travel.mp4"
            val request = DownloadManager.Request(uri)
                .setTitle(fileName)
                .setDescription(localizedContext.getString(R.string.download_artifact_video))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            val manager = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val downloadId = manager.enqueue(request)
            downloadIds += downloadId
            scope.launch { watchDownloadCompletion(manager, downloadId) }
            toast(R.string.download_started)
        }.onFailure {
            report(R.string.action_download_artifact_video, it)
        }
    }

    private suspend fun watchDownloadCompletion(manager: DownloadManager, downloadId: Long) {
        while (downloadId in downloadIds) {
            when (manager.queryDownloadStatus(downloadId)) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    downloadIds -= downloadId
                    toast(R.string.download_completed)
                    return
                }
                DownloadManager.STATUS_FAILED, null -> {
                    downloadIds -= downloadId
                    return
                }
            }
            delay(DOWNLOAD_STATUS_POLL_INTERVAL_MS)
        }
    }

    private fun DownloadManager.queryDownloadStatus(downloadId: Long): Int? {
        val query = DownloadManager.Query().setFilterById(downloadId)
        query(query)?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
            return if (statusIndex >= 0) cursor.getInt(statusIndex) else null
        }
        return null
    }

    fun createWorld() {
        if (!canChangeWorld || !config.configured) return
        tabErrors.remove(DemoTab.Create)
        creatingWorld = true
        val epoch = gatewayEpoch
        val form = createForm
        val isScriptList = form.worldKind == WorldKind.Story &&
            form.storyCreationModel == StoryCreationModel.ScriptList
        val preset = form.scriptListPresetId
            ?.let { id -> scriptListPresets.firstOrNull { it.id == id } }
        scope.launch {
            error = null
            try {
                SdkDemoLog.gatewayCall(
                    label = "POST /server-api/worlds",
                    render = { "world=${it.encryptedWorldId}, status=${it.status}" },
                ) {
                    requireGatewayClient().createWorld(
                        kind = form.worldKind,
                        prompt = form.prompt,
                        firstFrameImageUrl = form.firstFrameImageUrl,
                        cameraView = form.cameraView,
                        resolution = form.resolution,
                        actingAspectRatio = form.actingAspectRatio,
                        inputImages = form.referenceImages.map { it.value },
                        creationModel = if (isScriptList) StoryCreationModel.ScriptList else StoryCreationModel.Simple,
                        scriptList = if (isScriptList) {
                            val draft = ScriptListDrafts.parse(form.scriptListDraft)
                            draft.copy(
                                synopsis = form.scriptListSynopsis.trim(),
                                videoTitle = preset?.name ?: draft.videoTitle,
                            )
                        } else {
                            null
                        },
                    )
                }.onSuccess { created ->
                    if (gatewayEpoch == epoch) {
                        retainedCreatedWorldIds += created.encryptedWorldId
                        worlds = worlds.replaceWorld(created)
                        trackWorldBuild(created)
                        showCreatedMode(form.worldKind)
                        selectTab(DemoTab.Play)
                    }
                }.onFailure { if (gatewayEpoch == epoch) report(R.string.action_create_world, it, DemoTab.Create) }
            } finally {
                creatingWorld = false
            }
        }
    }

    fun selectUpdateScriptPreset(preset: ScriptListPreset) {
        updateScriptPresetId = preset.id
        updateScriptDraft = ScriptListDrafts.encode(preset.scriptList)
    }

    fun updateScript() {
        val travel = activeTravel ?: return
        val draft = updateScriptDraft
        if (!travelTransition.canUpdateScript(travelStatus, endingTravel, updatingScript)) return
        updatingScript = true
        scope.launch {
            error = null
            SdkDemoLog.gatewayCall(
                label = "POST /server-api/travels/update-script",
                render = { "accepted=${it.accepted}, turnCount=${it.turnCount}" },
            ) {
                requireGatewayClient().updateScript(
                    encryptedTravelId = travel.data.encryptedTravelId,
                    // Updates replace acts; subjects remain bound to the world.
                    scriptList = ScriptListPayload(acts = ScriptListDrafts.parse(draft).acts),
                    mode = requireNotNull(travel.world.mode.toWorldKindOrNull()) {
                        "Unsupported world mode: ${travel.world.mode}"
                    },
                )
            }
                .onSuccess {
                    if (activeTravel === travel && !endingTravel) {
                        toast(if (it.accepted == true) R.string.update_script_accepted else R.string.update_script_unconfirmed)
                    }
                }
                .onFailure { if (activeTravel === travel && !endingTravel) report(R.string.action_update_script, it) }
            if (activeTravel === travel) updatingScript = false
        }
    }

    private fun runWorldAction(action: PendingWorldAction, block: suspend (Long) -> Unit) {
        if (!canChangeWorld || action.worldId in deletedWorldIds) return
        pendingAction = action
        tabErrors.remove(DemoTab.Play)
        error = null
        val epoch = gatewayEpoch
        scope.launch {
            try {
                block(epoch)
            } finally {
                pendingAction = null
            }
        }
    }

    fun deleteWorld(world: DemoWorld) {
        runWorldAction(PendingWorldAction.Delete(world.encryptedWorldId)) { epoch ->
            SdkDemoLog.gatewayCall(
                label = "POST /server-api/worlds/delete",
                render = { "deleted" },
            ) {
                val mode = requireNotNull(world.mode.toWorldKindOrNull()) { "Unsupported world mode: ${world.mode}" }
                requireGatewayClient().deleteWorld(world.encryptedWorldId, mode)
            }
                .onSuccess {
                    if (gatewayEpoch != epoch) return@onSuccess
                    retainedCreatedWorldIds -= world.encryptedWorldId
                    deletedWorldIds += world.encryptedWorldId
                    listedWorldIds = listedWorldIds?.minus(world.encryptedWorldId)
                    worldBuildJobs.remove(world.encryptedWorldId)?.cancel()
                    worlds = worlds.filterNot { it.encryptedWorldId == world.encryptedWorldId }
                    // Deletion shifts offset pagination, including pages already in flight.
                    val filter = worldQuery().filter.kind
                    if (filter == null || filter == world.mode.toWorldKindOrNull()) refreshWorlds(preserveWindow = true)
                }
                .onFailure { if (gatewayEpoch == epoch) report(R.string.action_delete_world, it, DemoTab.Play) }
        }
    }

    fun startTravel(world: DemoWorld, maxExperienceTimeSec: Int?) {
        runWorldAction(PendingWorldAction.Enter(world.encryptedWorldId)) { epoch ->
            runCatching {
                val mode = requireNotNull(world.mode.toWorldKindOrNull()) {
                    "Unsupported world mode: ${world.mode}"
                }
                if (mode == WorldKind.Wander && mode.model != world.model) {
                    throw DemoGatewayException("Adventure route changed", errorCode = "MODEL_ROUTE_MISMATCH")
                }
                val travelSeconds = mode.tokenCoverageSeconds(maxExperienceTimeSec)
                entryKey(epoch, mode, travelSeconds)
                val credential = SdkDemoLog.gatewayCall(
                    label = "POST /server-api/travel-credential",
                    render = { "world=${it.encryptedWorldId}, expiresIn=${it.expiresIn}" },
                ) {
                    requireGatewayClient().getTravelCredential(world.encryptedWorldId, mode)
                }.getOrThrow()
                // A slow ticket exchange can use up the key's remaining margin.
                val key = entryKey(epoch, mode, travelSeconds)
                initializeSdkForWorld(mode, key.token)
                val started = SdkDemoLog.sdkCall(
                    label = "HappyOyster.startTravel(ticket, maxExperienceTimeSec=$maxExperienceTimeSec)",
                    render = { "travel=${it.encryptedTravelId}, mode=${it.mode.rawValue}, maxExperienceTimeSec=${it.maxExperienceTimeSec}, firstFrame=${!it.firstFrame.isNullOrBlank()}" },
                ) { sdkSession.startTravel(credential.ticket, maxExperienceTimeSec) }.getOrThrow()
                try {
                    ensureGatewayEpoch(epoch)
                    started.validateEntry(world.encryptedWorldId, mode)
                    val worldWithCover = world.withFirstFrame(started.firstFrame)
                    worlds = worlds.replaceWorld(worldWithCover)
                    ActiveTravel(
                        world = worldWithCover,
                        data = started,
                        videoView = sdkSession.attachVideo(),
                    )
                } catch (postStartError: Throwable) {
                    SdkDemoLog.sdkCall(
                        label = "HappyOyster.endTravel() (rollback)",
                        render = { "status=${it.status.rawValue}" },
                    ) { sdkSession.endTravel() }
                    throw postStartError
                }
            }.rethrowCancellation().onSuccess {
                activeTravel = it
                instructText = if (it.data.mode == ModeValue.Adventure) "" else localizedContext.getString(R.string.story_instruct_example)
                travelStatus = TravelStatusValue.Init
                travelTransition = travelTransition.clear()
                endingTravel = false
            }.onFailure { if (gatewayEpoch == epoch) reportStartTravelFailure(it) }
        }
    }

    fun endTravel() {
        val travel = activeTravel ?: return
        if (endingTravel) return
        error = null
        endingTravel = true
        scope.launch {
            if (activeTravel !== travel) return@launch
            val result = SdkDemoLog.sdkCall(
                label = "HappyOyster.endTravel()",
                render = { it.sdkDemoLogString() },
            ) { sdkSession.endTravel() }
            if (activeTravel !== travel) return@launch
            leaveTravelScreen()
            result.onSuccess {
                if (it.durationPending) toast(R.string.travel_ended_duration_pending)
                refreshTravels()
            }.onFailure { report(R.string.action_end_travel, it) }
        }
    }

    fun sendCommand(command: AdventureCommand, logSuccess: Boolean): Boolean {
        if (activeTravel == null || travelStatus != TravelStatusValue.Running || endingTravel) return false
        if (logSuccess) {
            error = null
        }
        val label = "HappyOyster.sendCommand($command)"
        val result = if (logSuccess) {
            SdkDemoLog.sdkCallSync(
                label = label,
                render = { "ok" },
            ) { sdkSession.sendCommand(command) }
        } else {
            runCatching { sdkSession.sendCommand(command) }
                .onFailure {
                    SdkDemoLog.add(
                        SdkDemoLogKind.ERROR,
                        label,
                        it.sdkDemoLogString(),
                    )
                }
        }
        result.onFailure { setError(R.string.action_send_command, it) }
        return result.isSuccess
    }

    fun sendInstruct() {
        val travel = activeTravel ?: return
        val content = instructText.trim()
        if (travel.data.mode == ModeValue.Adventure && !content.isValidAdventureInstruction()) return
        if (content.isEmpty() || sendingInstruct || endingTravel || pausing || recovering || !travel.data.canSendText(travelStatus)) return
        sendingInstruct = true
        error = null
        scope.launch {
            try {
                if (activeTravel !== travel || endingTravel) return@launch
                val result = SdkDemoLog.sdkCall(
                    label = "HappyOyster.sendInstruct(...)",
                    render = { "accepted=${it.accepted}" },
                ) { sdkSession.sendInstruct(content) }
                if (activeTravel !== travel || endingTravel) return@launch
                result.onSuccess {
                    toast(if (it.accepted) R.string.instruct_received else R.string.instruct_not_received)
                }.onFailure { report(R.string.action_send_instruct, it) }
            } finally {
                if (activeTravel === travel) sendingInstruct = false
            }
        }
    }

    fun pauseTravel() = runTravelTransition(
        DemoTravelTransition.Operation.Pause,
        R.string.action_pause_travel,
        "HappyOyster.pauseTravel()",
    ) { sdkSession.pauseTravel() }

    fun resumeTravel() = runTravelTransition(
        DemoTravelTransition.Operation.Resume,
        R.string.action_resume_travel,
        "HappyOyster.resumeTravel()",
    ) { sdkSession.resumeTravel() }

    fun rewindTravel() {
        val seconds = travelTransition.rewindToSec ?: rewindToSec.toDoubleOrNull() ?: return
        if (!seconds.isFinite() || seconds <= 0 || seconds % 4.0 != 0.0) return
        runTravelTransition(
            DemoTravelTransition.Operation.Rewind,
            R.string.action_rewind_travel,
            "HappyOyster.rewindTravel($seconds)",
            seconds,
        ) { sdkSession.rewindTravel(seconds) }
    }

    private fun runTravelTransition(
        next: DemoTravelTransition.Operation,
        @StringRes action: Int,
        label: String,
        rewindSeconds: Double? = null,
        operation: suspend () -> Any,
    ) {
        val travel = activeTravel ?: return
        if (endingTravel || !travelTransition.canStart(next, travelStatus)) return
        travelTransition = travelTransition.begin(next, rewindSeconds)
        val attempt = travelTransition.epoch
        error = null
        scope.launch {
            SdkDemoLog.sdkCall(label = label, render = { "accepted; awaiting status confirmation" }, block = operation)
                .onSuccess {
                    if (activeTravel === travel) travelTransition = travelTransition.accepted(attempt)
                }
                .onFailure {
                    if (activeTravel === travel && !endingTravel && travelTransition.epoch == attempt) {
                        travelTransition = travelTransition.failed(attempt)
                        report(action, it)
                    }
                }
        }
    }

    private fun leaveTravelScreen() {
        activeTravel = null
        instructText = ""
        sendingInstruct = false
        travelStatus = null
        travelTransition = travelTransition.clear()
        endingTravel = false
        updatingScript = false
        updateScriptPresetId = null
        updateScriptDraft = ""
    }

    private suspend fun entryKey(epoch: Long, mode: WorldKind, travelSeconds: Int): TempApiKey {
        ensureGatewayEpoch(epoch)
        temporaryKeys.fresh(mode, travelSeconds)?.let { return it }
        val key = requestToken(requireGatewayClient(), mode, travelSeconds)
        ensureGatewayEpoch(epoch)
        temporaryKeys[mode] = key
        return key
    }

    private suspend fun requestToken(client: DemoGatewayClient, mode: WorldKind, travelSeconds: Int = 0) =
        SdkDemoLog.gatewayCall(
            label = "POST /server-api/temp-api-key model=${mode.model}",
            render = { "expiresAt=${it.expiresAtSec}" },
        ) {
            client.mintTempApiKey(mode).also {
                if (!it.isFresh(travelSeconds = travelSeconds)) {
                    throw DemoGatewayException("Empty or expiring temporary key", errorCode = "TEMP_KEY_TOO_SHORT")
                }
            }
        }.getOrThrow()

    fun loadHistoryWorldDetail(travel: DemoTravel) {
        val worldId = travel.encryptedWorldId ?: return
        val mode = travel.mode.toWorldKindOrNull() ?: return
        val client = gatewayClient ?: return
        if (worldId in worldDetailsById || worldId in inaccessibleWorldDetailIds || !loadingWorldDetailIds.add(worldId)) return
        val epoch = gatewayEpoch
        scope.launch {
            try {
                val world = worldDetailRequestLimiter.withPermit {
                    ensureGatewayEpoch(epoch)
                    client.getWorldDetail(worldId, mode).copy(mode = mode.worldMode)
                }
                ensureGatewayEpoch(epoch)
                worldDetailsById = worldDetailsById + (worldId to world)
                SdkDemoLog.add(SdkDemoLogKind.GATEWAY, "GET /server-api/worlds/detail", "status=${world.status}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cause: Exception) {
                if (gatewayEpoch != epoch) return@launch
                if ((cause as? DemoGatewayException)?.code == 403001) {
                    inaccessibleWorldDetailIds += worldId
                } else {
                    SdkDemoLog.add(SdkDemoLogKind.ERROR, "world detail load", cause.sdkDemoLogString())
                }
            } finally {
                if (gatewayEpoch == epoch) loadingWorldDetailIds -= worldId
            }
        }
    }

    private fun ensureGatewayEpoch(epoch: Long) {
        if (gatewayEpoch != epoch) throw CancellationException("Gateway configuration changed")
    }

    private fun requireGatewayClient(): DemoGatewayClient =
        gatewayClient ?: throw IllegalArgumentException(localizedContext.getString(R.string.missing_gateway_base_url))

    private fun setError(@StringRes actionResId: Int, cause: Throwable, tab: DemoTab? = null) {
        val detail = when (cause) {
            is SDKError -> cause.sdkDemoMessage(localizedContext)
            is DemoGatewayException -> cause.sdkDemoMessage(localizedContext)
            else -> localizedContext.getString(R.string.gateway_error_generic)
        }
        val failure = SdkDemoError.Action(actionResId, detail)
        if (tab == null) error = failure else tabErrors[tab] = failure
    }

    fun dismissError() {
        if (error != null) error = null else tabErrors.remove(selectedTab)
    }

    private fun viewingTab(tab: DemoTab) = activeTravel == null && selectedTab == tab

    private fun report(@StringRes actionResId: Int, cause: Throwable, tab: DemoTab? = null) {
        setError(actionResId, cause, tab)
        SdkDemoLog.add(
            SdkDemoLogKind.ERROR,
            localizedContext.getString(actionResId),
            cause.sdkDemoLogString(),
        )
    }

    private fun reportStartTravelFailure(cause: Throwable) {
        if (cause.isTravelBusyError()) {
            tabErrors[DemoTab.Play] = SdkDemoError.Action(
                actionResId = R.string.action_start_travel,
                detail = localizedContext.getString(R.string.travel_already_active),
            )
            return
        }
        report(R.string.action_start_travel, cause, DemoTab.Play)
    }

    private fun toast(@StringRes resId: Int, long: Boolean = false) {
        toast(localizedContext.getString(resId), long)
    }

    private fun toast(message: String, long: Boolean = false) {
        Toast.makeText(
            localizedContext,
            message,
            if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT,
        ).show()
    }
}

internal fun visibleDemoError(
    global: SdkDemoError?,
    tab: DemoTab?,
    tabErrors: Map<DemoTab, SdkDemoError>,
): SdkDemoError? = global ?: tab?.let(tabErrors::get)

internal fun visibleWorldRows(
    cached: List<DemoWorld>,
    window: Set<String>?,
    retained: Set<String>,
    deleted: Set<String>,
): List<DemoWorld> = cached.filter { world ->
    val id = world.encryptedWorldId
    id !in deleted && (window == null || id in window || id in retained)
}
