package cn.happyoyster.opensdk.demo.gateway

import cn.happyoyster.opensdk.demo.config.ADVENTURE_15_MODEL
import cn.happyoyster.opensdk.demo.config.ADVENTURE_MODEL
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal class DemoGatewayClient(
    baseUrl: String,
    private val client: OkHttpClient = DEFAULT_CLIENT,
    private val adventureModel: String = ADVENTURE_MODEL,
) {
    init {
        require(adventureModel == ADVENTURE_MODEL || adventureModel == ADVENTURE_15_MODEL)
    }

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        isLenient = true
    }
    private val baseHttpUrl = baseUrl.trimEnd('/').toHttpUrl()

    suspend fun mintTempApiKey(expireSeconds: Int = 1800): TempApiKey =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(
                    baseHttpUrl.newBuilder()
                        .addPathSegment("temp-api-key")
                        .addQueryParameter("expire_in_seconds", expireSeconds.toString())
                        .build(),
                )
                .post(ByteArray(0).toRequestBody(JSON_MEDIA_TYPE))
                .gatewayHeaders()
                .build()
            executeRoot(request) { root ->
                json.decodeFromJsonElement(TempApiKey.serializer(), root)
            }
        }

    suspend fun createWorld(
        kind: WorldKind,
        prompt: String,
        firstFrameImageUrl: String,
        cameraView: CameraView,
        resolution: StoryResolution,
        actingAspectRatio: String = "9:16",
        creationModel: StoryCreationModel = StoryCreationModel.Simple,
        scriptList: ScriptListPayload? = null,
        inputImages: List<String> = emptyList(),
    ): DemoWorld {
        val body = buildCreateWorldRequest(
            kind, prompt, firstFrameImageUrl, cameraView, resolution,
            actingAspectRatio, creationModel, scriptList, inputImages, adventureModel,
        )
        return postData("worlds", body, kind) { data, route ->
            json.decodeFromJsonElement(DemoWorld.serializer(), data).forRoute(kind, route)
        }
    }

    suspend fun updateScript(
        encryptedTravelId: String,
        scriptList: ScriptListPayload,
        mode: WorldKind,
    ): UpdateScriptResult =
        postData(
            "travels/update-script",
            UpdateScriptRequest(
                encryptedTravelId = encryptedTravelId,
                scriptList = scriptList,
                userAgent = USER_AGENT,
            ),
            mode,
        ) { data, _ ->
            json.decodeFromJsonElement(UpdateScriptResult.serializer(), data)
        }

    suspend fun listWorlds(mode: WorldKind, page: Int, pageSize: Int): DemoPage<DemoWorld> {
        return getData(
            "worlds", mode, "page" to page.toString(), "pageSize" to pageSize.toString(),
            "mode" to mode.serverMode.toString(),
        ) { data, route ->
            val result = json.decodeFromJsonElement(WorldsPage.serializer(), data)
            DemoPage(
                result.items.map { it.forRoute(mode, route) },
                hasNextPage(result.pagination, result.items.size, pageSize),
            )
        }
    }

    suspend fun getBuildStatus(encryptedWorldId: String, mode: WorldKind): DemoWorld =
        getData(
            "worlds/build-status",
            mode,
            "encryptedWorldId" to encryptedWorldId,
        ) { data, route ->
            json.decodeFromJsonElement(DemoWorld.serializer(), data).forRoute(mode, route)
        }

    suspend fun getWorldDetail(encryptedWorldId: String, mode: WorldKind): DemoWorld =
        getData("worlds/detail", mode, "encryptedWorldId" to encryptedWorldId) { data, route ->
            json.decodeFromJsonElement(DemoWorld.serializer(), data).forRoute(mode, route)
        }

    private fun DemoWorld.forRoute(kind: WorldKind, route: String?): DemoWorld = copy(
        mode = kind.worldMode,
        model = routedModel(kind, model, route),
    )

    private fun routedModel(kind: WorldKind, reported: String?, route: String?): String? {
        if (kind != WorldKind.Wander) return reported
        // Legacy gateways ignore the model header. Never promote an unidentified 1.0 row to 1.5.
        val model = reported?.takeIf(String::isNotBlank) ?: route ?: ADVENTURE_MODEL
        if (model != adventureModel || (route != null && route != adventureModel)) {
            throw fail("Unconfirmed Adventure route", errorCode = "MODEL_ROUTE_MISMATCH")
        }
        return model
    }

    suspend fun getTravelCredential(encryptedWorldId: String, mode: WorldKind): TravelCredential =
        postData("travel-credential", WorldIdRequest(encryptedWorldId), mode) { data, _ ->
            json.decodeFromJsonElement(TravelCredential.serializer(), data)
        }

    suspend fun listTravels(mode: WorldKind, page: Int, pageSize: Int): DemoPage<DemoTravel> {
        return getData(
            "travels", mode, "page" to page.toString(), "pageSize" to pageSize.toString(),
        ) { data, route ->
            val result = json.decodeFromJsonElement(TravelsPage.serializer(), data)
            DemoPage(
                result.items.map { it.copy(mode = mode.worldMode, model = routedModel(mode, it.model, route)) },
                hasNextPage(result.pagination, result.items.size, pageSize),
            )
        }
    }

    private fun hasNextPage(pagination: PageInfo?, count: Int, pageSize: Int): Boolean {
        if (pagination?.hasMore == true && count == 0) throw fail("Invalid gateway pagination")
        return pagination?.hasMore ?: (count == pageSize)
    }

    suspend fun getTravelArtifacts(encryptedTravelId: String, mode: WorldKind): TravelArtifacts =
        getData(
            "travels/artifacts",
            mode,
            "encryptedTravelId" to encryptedTravelId,
        ) { data, _ ->
            json.decodeFromJsonElement(TravelArtifacts.serializer(), data)
        }

    suspend fun deleteWorld(encryptedWorldId: String, mode: WorldKind): Unit =
        postData("worlds/delete", WorldIdRequest(encryptedWorldId), mode) { _, _ -> }

    private suspend fun <R> getData(
        pathSegments: String,
        mode: WorldKind,
        vararg query: Pair<String, String>,
        decode: (JsonElement, String?) -> R,
    ): R = withContext(Dispatchers.IO) {
        val url = baseHttpUrl.newBuilder().addPathSegments(pathSegments)
        query.forEach { (name, value) -> url.addQueryParameter(name, value) }
        if (mode == WorldKind.Wander && adventureModel == ADVENTURE_15_MODEL &&
            (pathSegments == "worlds" || pathSegments == "travels")
        ) {
            url.addQueryParameter("model", adventureModel)
        }
        val request = Request.Builder()
            .url(url.build())
            .get()
            .gatewayHeaders(mode)
            .build()
        executeData(request, decode)
    }

    private suspend inline fun <reified T : Any, R> postData(
        pathSegments: String,
        body: T,
        mode: WorldKind,
        noinline decode: (JsonElement, String?) -> R,
    ): R = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(baseHttpUrl.newBuilder().addPathSegments(pathSegments).build())
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA_TYPE))
            .gatewayHeaders(mode)
            .build()
        executeData(request, decode)
    }

    private fun Request.Builder.gatewayHeaders(mode: WorldKind? = null): Request.Builder {
        header("Accept", "application/json")
        header("Content-Type", "application/json")
        header("User-Agent", USER_AGENT)
        if (mode != null) header("X-Happy-Oyster-Mode", mode.serverMode.toString())
        if (mode == WorldKind.Wander) header(MODEL_HEADER, adventureModel)
        return this
    }

    private fun <T> executeRoot(request: Request, decode: (JsonElement) -> T): T {
        val (root, _) = readJson(request)
        failIfLocalError(root)
        return try {
            decode(root)
        } catch (error: SerializationException) {
            throw fail("Unexpected gateway response", cause = error)
        }
    }

    private fun <T> executeData(request: Request, decode: (JsonElement, String?) -> T): T {
        val (root, route) = readJson(request)
        failIfLocalError(root)
        val envelopeRoot = (root as? JsonObject)?.get("output") ?: root
        val envelope = try {
            json.decodeFromJsonElement(ApiEnvelope.serializer(), envelopeRoot)
        } catch (error: SerializationException) {
            throw fail("Invalid gateway envelope", cause = error)
        }
        val rawCode = (envelope.code as? JsonPrimitive)?.content
            ?: throw fail("Invalid gateway code")
        val code = rawCode.toIntOrNull()
            ?: throw fail(
                "Gateway business error $rawCode: ${envelope.message.orEmpty()}",
                errorCode = rawCode,
            )
        if (code != 0) {
            throw fail(
                rawMessage = "Gateway business error $code: ${envelope.message.orEmpty()}",
                code = code,
            )
        }
        val data = envelope.data ?: JsonObject(emptyMap())
        return try {
            decode(data, route)
        } catch (error: SerializationException) {
            throw fail("Unexpected gateway data", cause = error)
        }
    }

    private fun readJson(request: Request): Pair<JsonElement, String?> {
        val response = try {
            client.newCall(request).execute().use { result ->
                HttpResponse(result.code, result.isSuccessful, result.body?.string().orEmpty(), result.header(MODEL_HEADER))
            }
        } catch (error: IOException) {
            throw fail("Network error", cause = error)
        }
        val root = try {
            json.parseToJsonElement(response.body)
        } catch (error: SerializationException) {
            throw fail("Invalid JSON response (HTTP ${response.statusCode})", cause = error)
        }
        if (!response.isSuccessful) {
            throw fail("HTTP ${response.statusCode}")
        }
        return root to response.route
    }

    private fun failIfLocalError(root: JsonElement) {
        val obj = root as? JsonObject ?: return
        val success = (obj["success"] as? JsonPrimitive)?.content
        if (success == "false") {
            throw fail(
                rawMessage = "${obj.string("errorCode").orEmpty()}: ${obj.string("message").orEmpty()}",
                errorCode = obj.string("errorCode"),
            )
        }
    }

    private fun fail(
        rawMessage: String,
        code: Int? = null,
        errorCode: String? = null,
        cause: Throwable? = null,
    ): DemoGatewayException {
        return DemoGatewayException(rawMessage, code = code, errorCode = errorCode, cause = cause)
    }

    private companion object {
        private const val MODEL_HEADER = "X-Happy-Oyster-Model"
        private const val USER_AGENT = "happy-oyster-sdk-demo/android/1.0"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val DEFAULT_CLIENT = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()

        private fun JsonObject.string(name: String): String? =
            (get(name) as? JsonPrimitive)?.content
    }
}

internal class DemoGatewayException(
    message: String,
    val code: Int? = null,
    val errorCode: String? = null,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

@Serializable
private data class ApiEnvelope(
    val code: JsonElement? = null,
    val message: String? = null,
    val data: JsonElement? = null,
)

private data class HttpResponse(
    val statusCode: Int,
    val isSuccessful: Boolean,
    val body: String,
    val route: String?,
)

/** Builds only the fields accepted by the selected OpenAPI creation mode. */
internal fun buildCreateWorldRequest(
    kind: WorldKind,
    prompt: String,
    firstFrameImageUrl: String,
    cameraView: CameraView,
    resolution: StoryResolution,
    actingAspectRatio: String = "9:16",
    creationModel: StoryCreationModel = StoryCreationModel.Simple,
    scriptList: ScriptListPayload? = null,
    inputImages: List<String> = emptyList(),
    adventureModel: String = ADVENTURE_MODEL,
): CreateWorldRequest {
    val isScriptList = kind == WorldKind.Story && creationModel == StoryCreationModel.ScriptList
    val trimmedPrompt = prompt.trim()
    if (!isScriptList) {
        require(trimmedPrompt.codePointCount(0, trimmedPrompt.length) in 1..2000) {
            "A prompt of 1 to 2000 characters is required"
        }
    }
    val requiresFirstFrame = kind != WorldKind.Story || isScriptList
    val imageRef = if (requiresFirstFrame) {
        require(firstFrameImageUrl.isNotBlank()) { "A first-frame image is required" }
        firstFrameImageUrl.trim().toDemoImageRef()
    } else null
    return when {
        kind == WorldKind.Acting -> {
            require(actingAspectRatio == "9:16" || actingAspectRatio == "16:9") {
                "Acting requires a 9:16 or 16:9 aspect ratio"
            }
            CreateWorldRequest(
                mode = kind.serverMode, prompt = trimmedPrompt, uploadMode = "first_frame",
                firstFrameImage = imageRef, resolution = resolution.wireValue,
                aspectRatio = actingAspectRatio,
            )
        }
        isScriptList -> {
            require(scriptList != null) { "ScriptList content is required" }
            CreateWorldRequest(
                mode = kind.serverMode, creationModel = creationModel.wireValue,
                resolution = resolution.wireValue, firstFrameImage = imageRef,
                scriptList = scriptList,
            )
        }
        kind == WorldKind.Story -> {
            val references = inputImages.map(String::trim).filter(String::isNotEmpty)
            require(references.size <= MAX_STORY_REFERENCE_IMAGES) {
                "Story supports at most $MAX_STORY_REFERENCE_IMAGES reference images"
            }
            CreateWorldRequest(
                mode = kind.serverMode, creationModel = StoryCreationModel.Simple.wireValue,
                prompt = trimmedPrompt, resolution = resolution.wireValue,
                inputImages = references.map { it.toDemoImageRef() }.takeIf { it.isNotEmpty() },
            )
        }
        else -> CreateWorldRequest(
            mode = kind.serverMode, model = adventureModel.takeIf { it == ADVENTURE_15_MODEL },
            creationModel = StoryCreationModel.Simple.wireValue,
            prompt = trimmedPrompt, perspective = cameraView.wireValue, uploadMode = "first_frame",
            firstFrameImage = imageRef, resolution = resolution.wireValue.takeIf { adventureModel == ADVENTURE_15_MODEL },
        )
    }
}

private fun String.toDemoImageRef(): DemoImageRef =
    if (startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)) {
        DemoImageRef(url = this, referenceType = "default")
    } else {
        DemoImageRef(base64 = this)
    }
