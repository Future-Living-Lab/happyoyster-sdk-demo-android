package cn.happyoyster.opensdk.demo.gateway

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal class DemoGatewayClient(
    baseUrl: String,
    private val client: OkHttpClient = DEFAULT_CLIENT,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        isLenient = true
    }
    private val baseHttpUrl = baseUrl.trimEnd('/').toHttpUrl()

    suspend fun mintTempApiKey(mode: WorldKind, expireSeconds: Int = 1800): TempApiKey =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(
                    baseHttpUrl.newBuilder()
                        .addPathSegment("temp-api-key")
                        .addQueryParameter("expire_in_seconds", expireSeconds.toString())
                        .build(),
                )
                .post(ByteArray(0).toRequestBody(JSON_MEDIA_TYPE))
                .gatewayHeaders(mode, includeLegacyMode = false)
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
            actingAspectRatio, creationModel, scriptList, inputImages,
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
            json.decodeFromJsonElement(DemoWorld.serializer(), data).forRoute(mode, route, encryptedWorldId)
        }

    suspend fun getWorldDetail(encryptedWorldId: String, mode: WorldKind): DemoWorld =
        getData("worlds/detail", mode, "encryptedWorldId" to encryptedWorldId) { data, route ->
            json.decodeFromJsonElement(DemoWorld.serializer(), data).forRoute(mode, route, encryptedWorldId)
        }

    private fun DemoWorld.forRoute(kind: WorldKind, route: String?, expectedId: String? = null): DemoWorld {
        checkWorldId(encryptedWorldId, expectedId)
        return copy(mode = kind.worldMode, model = routedModel(kind, mode, model, route))
    }

    private fun checkWorldId(actual: String, expected: String?) {
        if (actual.isBlank() || (expected != null && actual != expected)) {
            throw fail("Unexpected world ID", errorCode = "WORLD_ID_MISMATCH")
        }
    }

    private fun routedModel(kind: WorldKind, mode: String?, reported: String?, route: String?): String? {
        if (mode != null && mode != "unknown" && mode.toWorldKindOrNull() != kind) {
            throw fail("Unexpected gateway mode", errorCode = "MODE_MISMATCH")
        }
        if (kind != WorldKind.Wander) return reported
        val model = reported?.takeIf(String::isNotBlank) ?: route
        if (model != kind.model) {
            throw fail("Unconfirmed Adventure route", errorCode = "MODEL_ROUTE_MISMATCH")
        }
        return model
    }

    suspend fun getTravelCredential(encryptedWorldId: String, mode: WorldKind): TravelCredential =
        postData("travel-credential", WorldIdRequest(encryptedWorldId), mode) { data, _ ->
            json.decodeFromJsonElement(TravelCredential.serializer(), data).also {
                checkWorldId(it.encryptedWorldId, encryptedWorldId)
                if (it.ticket.isBlank() || (it.expiresIn != null && it.expiresIn <= 0)) {
                    throw fail("Invalid travel ticket", errorCode = "INVALID_TRAVEL_TICKET")
                }
            }
        }

    suspend fun listTravels(mode: WorldKind, page: Int, pageSize: Int): DemoPage<DemoTravel> {
        return getData(
            "travels", mode, "page" to page.toString(), "pageSize" to pageSize.toString(),
        ) { data, route ->
            val result = json.decodeFromJsonElement(TravelsPage.serializer(), data)
            DemoPage(
                result.items.map { it.copy(mode = mode.worldMode, model = routedModel(mode, it.mode, it.model, route)) },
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
        if (mode == WorldKind.Wander && (pathSegments == "worlds" || pathSegments == "travels")) {
            url.addQueryParameter("model", mode.model)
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

    private fun Request.Builder.gatewayHeaders(mode: WorldKind, includeLegacyMode: Boolean = true): Request.Builder {
        header("Accept", "application/json")
        header("Content-Type", "application/json")
        header("User-Agent", USER_AGENT)
        header(MODEL_HEADER, mode.model)
        if (includeLegacyMode) header("X-Happy-Oyster-Mode", mode.serverMode.toString())
        return this
    }

    private suspend fun <T> executeRoot(request: Request, decode: (JsonElement) -> T): T {
        val (root, _) = readJson(request)
        return try {
            decode(root)
        } catch (error: SerializationException) {
            throw fail("Unexpected gateway response", cause = error)
        }
    }

    private suspend fun <T> executeData(request: Request, decode: (JsonElement, String?) -> T): T {
        val (envelope, route) = readJson(request)
        if ("code" !in envelope) throw fail("Invalid gateway code")
        val data = envelope["data"]?.takeUnless { it is JsonNull } ?: JsonObject(emptyMap())
        return try {
            decode(data, route)
        } catch (error: SerializationException) {
            throw fail("Unexpected gateway data", cause = error)
        }
    }

    // Cancelling a page load or replacing the gateway should also release its network call.
    private suspend fun fetch(request: Request): HttpResponse = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(fail("Network error", cause = e))
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use { HttpResponse(it.code, it.body?.string().orEmpty(), it.header(MODEL_HEADER)) }
                    continuation.resume(result)
                } catch (e: IOException) {
                    onFailure(call, e)
                }
            }
        })
    }

    private suspend fun readJson(request: Request): Pair<JsonObject, String?> {
        val response = fetch(request)
        val root = try {
            json.parseToJsonElement(response.body)
        } catch (error: SerializationException) {
            if (response.statusCode !in 200..299) throw fail("HTTP ${response.statusCode}")
            throw fail("Invalid JSON response (HTTP ${response.statusCode})", cause = error)
        }
        // The key endpoint returns a bare token on success but the same error envelopes as World requests.
        val obj = root as? JsonObject ?: throw fail("Invalid gateway envelope")
        checkGatewayResult(obj)
        val envelope = obj["output"]?.let {
            val output = it as? JsonObject ?: throw fail("Invalid gateway envelope")
            checkGatewayResult(output)
            output
        } ?: obj
        if (response.statusCode !in 200..299) throw fail("HTTP ${response.statusCode}")
        if (response.route != null && response.route != request.header(MODEL_HEADER)) {
            throw fail("Unexpected gateway route", errorCode = "MODEL_ROUTE_MISMATCH")
        }
        return envelope to response.route
    }

    private fun checkGatewayResult(obj: JsonObject) {
        val failed = obj.string("success") == "false"
        if (!failed && "code" !in obj) return
        val raw = (if (failed) obj.string("errorCode") else null) ?: obj.string("code")
        if (raw == null || !raw.matches(ERROR_CODE)) throw fail("Invalid gateway code")
        val numeric = raw.toIntOrNull()
        if (!failed && numeric == 0) return
        throw fail(
            "Gateway business error $raw: ${obj.string("message").orEmpty()}",
            code = numeric,
            errorCode = raw.takeIf { numeric == null },
        )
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
        private val ERROR_CODE = Regex("[A-Za-z0-9_.-]{1,128}")
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val DEFAULT_CLIENT = OkHttpClient.Builder()
            .followRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()

        private fun JsonObject.string(name: String): String? =
            (get(name) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
    }
}

internal class DemoGatewayException(
    message: String,
    val code: Int? = null,
    val errorCode: String? = null,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

private data class HttpResponse(
    val statusCode: Int,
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
            mode = kind.serverMode, model = kind.model,
            creationModel = StoryCreationModel.Simple.wireValue,
            prompt = trimmedPrompt, perspective = cameraView.wireValue, uploadMode = "first_frame",
            firstFrameImage = imageRef, resolution = resolution.wireValue,
        )
    }
}

private fun String.toDemoImageRef(): DemoImageRef =
    if (startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)) {
        DemoImageRef(url = this, referenceType = "default")
    } else {
        DemoImageRef(base64 = this)
    }
