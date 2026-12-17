package cn.happyoyster.opensdk.demo.config

import android.content.Context
import androidx.core.content.edit
import cn.happyoyster.opensdk.demo.BuildConfig
import cn.happyoyster.opensdk.demo.gateway.WorldKind
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class SdkDemoConfig(
    val gatewayBaseUrl: String,
    val sdkApiHost: String,
    val language: SdkDemoLanguage,
    val wanderSdkApiHost: String = "",
) {
    val configured get() = gatewayBaseUrl.isNotBlank() && sdkApiHost.isNotBlank()

    fun sdkApiHostFor(kind: WorldKind): String =
        if (kind == WorldKind.Wander && wanderSdkApiHost.isNotBlank()) wanderSdkApiHost else sdkApiHost
}

internal fun String.isGatewayUrl(allowHttp: Boolean = BuildConfig.DEBUG): Boolean {
    val value = trim()
    if (!value.startsWith("https://", true) && !(allowHttp && value.startsWith("http://", true))) return false
    if (value.any(Char::isWhitespace) || '\\' in value || value.substringAfter("://").startsWith('/')) return false
    val url = value.toHttpUrlOrNull() ?: return false
    return url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null
}

private val apiHost = Regex(
    """[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+""",
    RegexOption.IGNORE_CASE,
)

internal fun String.isApiHost(): Boolean = apiHost.matches(trim())

internal enum class SdkDemoLanguage(val storageValue: String) {
    Chinese("zh"),
    English("en"),
    ;

    val locale: Locale
        get() = when (this) {
            Chinese -> Locale.SIMPLIFIED_CHINESE
            English -> Locale.US
        }
}

internal class SdkDemoConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        // Discard obsolete preferences on upgrade. Temporary keys live only in memory.
        prefs.edit {
            remove("adventure_model")
            remove("directing_model")
            remove("acting_model")
            remove("token")
            remove("token_expires_at_sec")
        }
    }

    fun load(): SdkDemoConfig =
        SdkDemoConfig(
            gatewayBaseUrl = prefs.getString(KEY_GATEWAY_BASE_URL, null)?.takeIf { it.isGatewayUrl() }.orEmpty(),
            sdkApiHost = prefs.getString(KEY_SDK_API_HOST, null)?.takeIf { it.isApiHost() }.orEmpty(),
            wanderSdkApiHost = prefs.getString(KEY_WANDER_SDK_API_HOST, null)?.takeIf { it.isApiHost() }.orEmpty(),
            language = prefs.languageOrDefault(),
        )

    fun save(config: SdkDemoConfig) {
        prefs.edit {
            putString(KEY_GATEWAY_BASE_URL, config.gatewayBaseUrl)
            putString(KEY_SDK_API_HOST, config.sdkApiHost)
            putString(KEY_WANDER_SDK_API_HOST, config.wanderSdkApiHost)
            putString(KEY_LANGUAGE, config.language.storageValue)
        }
    }

    private companion object {
        private const val PREFS_NAME = "happy_oyster_sdk_demo"
        private const val KEY_GATEWAY_BASE_URL = "gateway_base_url"
        private const val KEY_SDK_API_HOST = "sdk_api_host"
        private const val KEY_WANDER_SDK_API_HOST = "wander_sdk_api_host"
        private const val KEY_LANGUAGE = "language"

        private fun android.content.SharedPreferences.languageOrDefault(): SdkDemoLanguage {
            val value = getString(KEY_LANGUAGE, SdkDemoLanguage.Chinese.storageValue)
            return SdkDemoLanguage.entries.firstOrNull { it.storageValue == value }
                ?: SdkDemoLanguage.Chinese
        }
    }
}
