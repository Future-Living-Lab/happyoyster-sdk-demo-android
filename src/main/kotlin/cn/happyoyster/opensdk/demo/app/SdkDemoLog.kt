package cn.happyoyster.opensdk.demo.app

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import cn.happyoyster.opensdk.EndTravelData
import cn.happyoyster.opensdk.SDKError
import cn.happyoyster.opensdk.demo.BuildConfig
import cn.happyoyster.opensdk.demo.gateway.DemoGatewayException
import kotlinx.coroutines.CancellationException

internal const val SDK_DEMO_LOG_TAG = "HappyOysterSdkDemo"
private const val MAX_LOG_ENTRIES = 200
private val SAFE_ERROR_CODE = Regex("[A-Za-z0-9_]{1,128}")

internal enum class SdkDemoLogKind {
    SDK_CALL,
    SDK_RESULT,
    SDK_EVENT,
    GATEWAY,
    ERROR,
    INFO,
}

internal data class SdkDemoLogEntry(
    val time: Long,
    val kind: SdkDemoLogKind,
    val label: String,
    val detail: String? = null,
)

internal object SdkDemoLog {
    private val mainHandler = Handler(Looper.getMainLooper())
    val entries = mutableStateListOf<SdkDemoLogEntry>()

    fun add(kind: SdkDemoLogKind, label: String, detail: String? = null) {
        val entry = SdkDemoLogEntry(
            time = System.currentTimeMillis(),
            kind = kind,
            label = label,
            detail = detail,
        )
        if (Looper.myLooper() == Looper.getMainLooper()) {
            appendEntry(entry)
        } else {
            mainHandler.post { appendEntry(entry) }
        }
        if (BuildConfig.DEBUG) {
            val line = if (detail == null) label else "$label | $detail"
            Log.i(SDK_DEMO_LOG_TAG, "[${kind.name}] $line")
        }
    }

    fun clear() {
        entries.clear()
    }

    private fun appendEntry(entry: SdkDemoLogEntry) {
        entries.add(entry)
        while (entries.size > MAX_LOG_ENTRIES) {
            entries.removeAt(0)
        }
    }

    suspend fun <T> sdkCall(
        label: String,
        render: (T) -> String,
        block: suspend () -> T,
    ): Result<T> {
        add(SdkDemoLogKind.SDK_CALL, label)
        return runCatching { block() }
            .rethrowCancellation()
            .also { logSdkResult(label, render, it) }
    }

    fun <T> sdkCallSync(
        label: String,
        render: (T) -> String,
        block: () -> T,
    ): Result<T> {
        add(SdkDemoLogKind.SDK_CALL, label)
        return runCatching { block() }.also { logSdkResult(label, render, it) }
    }

    private fun <T> logSdkResult(label: String, render: (T) -> String, result: Result<T>) {
        result.onSuccess { add(SdkDemoLogKind.SDK_RESULT, label, render(it)) }
            .onFailure { add(SdkDemoLogKind.ERROR, label, it.sdkDemoLogString()) }
    }

    suspend fun <T> gatewayCall(
        label: String,
        render: (T) -> String,
        block: suspend () -> T,
    ): Result<T> {
        val startMs = SystemClock.elapsedRealtime()
        return runCatching { block() }.rethrowCancellation().also { result ->
            val elapsedMs = SystemClock.elapsedRealtime() - startMs
            result.onSuccess { add(SdkDemoLogKind.GATEWAY, label, "ok, ${render(it)}, elapsed=${elapsedMs}ms") }
                .onFailure { add(SdkDemoLogKind.ERROR, label, "${it.sdkDemoLogString()}, elapsed=${elapsedMs}ms") }
        }
    }
}

internal fun <T> Result<T>.rethrowCancellation(): Result<T> {
    exceptionOrNull()?.let { if (it is CancellationException) throw it }
    return this
}

internal fun EndTravelData.sdkDemoLogString(): String {
    val result = "status=${status.rawValue}"
    return when {
        durationPending -> "$result, duration=pending"
        durationSec > 0 -> "$result, duration=${durationSec}s"
        else -> result
    }
}

internal fun Throwable.sdkDemoLogString(): String =
    when (this) {
        is SDKError -> "SDKError(code=$code, rawType=${raw?.javaClass?.simpleName ?: "null"})"
        is DemoGatewayException -> {
            val safeErrorCode = errorCode?.takeIf { it.matches(SAFE_ERROR_CODE) }
            "GatewayError(code=$code, errorCode=$safeErrorCode)"
        }
        // Exception messages can contain signed URLs and raw response payloads.
        else -> javaClass.simpleName
    }
