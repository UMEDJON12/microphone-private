package com.microphone.app.updates

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.microphone.app.BuildConfig
import com.microphone.app.data.AppLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

const val UPDATE_REPO = "https://github.com/UMEDJON12/microphone-updates/releases/"
const val UPDATE_JSON_URL = UPDATE_REPO + "latest/download/update.json"
const val UPDATE_CERT_SHA256 = "337967c6bc56ba4eb69f8b21ff0715e6b8282bec34ab0f4a91d0dca61b650360"
const val MAX_UPDATE_APK = 128L * 1024 * 1024

data class UpdateInfo(
    val versionName: String,
    val versionCode: Long,
    val apkUrl: String,
    val sha256: String,
    val size: Long,
    val minSdk: Int,
    val changelog: String,
    val changelogs: Map<String, String>,
    val rawJson: String,
    val certificateSha256: String,
) {
    fun notes(language: AppLanguage): String {
        val code = when (language) {
            AppLanguage.RU -> "ru"
            AppLanguage.TG -> "tg"
            AppLanguage.EN -> "en"
            AppLanguage.SYSTEM -> Locale.getDefault().language
        }
        return changelogs[code]?.takeIf { it.isNotBlank() } ?: changelog
    }

    companion object {
        fun parse(json: String): UpdateInfo? {
            val root = JSONObject(json)
            require(root.getString("packageName") == BuildConfig.APPLICATION_ID)
            val cert = root.getString("certificateSha256").lowercase(Locale.ROOT)
            require(cert == UPDATE_CERT_SHA256)
            val name = root.getString("versionName")
            val code = root.getLong("versionCode")
            val minSdk = root.optInt("minSdk", 26)
            require(name.matches(Regex("[0-9A-Za-z._-]{1,64}")))
            if (code <= BuildConfig.VERSION_CODE.toLong() || (Build.VERSION.SDK_INT > 0 && minSdk > Build.VERSION.SDK_INT)) return null
            val apkUrl = root.getString("apkUrl")
            require(apkUrl == UPDATE_REPO + "download/v$name/Microphone-$name.apk")
            val hash = root.getString("sha256").lowercase(Locale.ROOT)
            require(hash.matches(Regex("[0-9a-f]{64}")))
            val size = root.getLong("size")
            require(size in 1..MAX_UPDATE_APK)
            val fallback = root.optString("changelog")
            val map = mutableMapOf<String, String>()
            root.optJSONObject("changelogs")?.let { notes ->
                for (language in listOf("ru", "tg", "en")) {
                    val value = notes.optString(language).takeIf { it.isNotBlank() }
                    if (value != null) map[language] = value
                }
            }
            return UpdateInfo(name, code, apkUrl, hash, size, minSdk, fallback, map, json, cert)
        }
    }
}

enum class UpdateStage { PREPARING, DOWNLOADING, VERIFYING, WAITING }

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val versionName: String) : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val stage: UpdateStage, val percent: Int) : UpdateState
    data class Installing(val info: UpdateInfo?) : UpdateState
    data class Failed(val reason: String, val info: UpdateInfo? = null) : UpdateState
    data class Installed(val versionName: String) : UpdateState
}

internal object UpdateHttp {
    private val assetHosts = setOf(
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
        "github.com",
    )

    val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun trusted(url: HttpUrl, redirect: Boolean = false): Boolean {
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return false
        val host = url.host.lowercase(Locale.ROOT)
        if (host !in assetHosts) return false
        if (redirect) return true
        return url.toString() == UPDATE_JSON_URL || url.toString().startsWith(UPDATE_REPO + "download/")
    }

    fun getText(url: String, maxBytes: Long): String {
        var target = url.toHttpUrlOrNull() ?: throw MicUpdateException()
        var redirects = 0
        while (true) {
            if (++redirects > 6 || !trusted(target, redirects > 1)) throw MicUpdateException()
            val req = Request.Builder()
                .url(target)
                .header("User-Agent", "Microphone/${BuildConfig.VERSION_NAME} (Android)")
                .header("Accept", "application/json,application/octet-stream")
                .header("Accept-Encoding", "identity")
                .header("Cache-Control", "no-cache")
                .build()
            val resp = client.newCall(req).execute()
            try {
                if (resp.isRedirect) {
                    val loc = resp.header("Location") ?: throw MicUpdateException()
                    target = target.resolve(loc) ?: throw MicUpdateException()
                    continue
                }
                if (!resp.isSuccessful) throw MicUpdateException()
                val body = resp.body ?: throw MicUpdateException()
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16_384)
                var total = 0L
                body.byteStream().use { inp ->
                    while (true) {
                        val c = inp.read(buf)
                        if (c < 0) break
                        total += c
                        if (total > maxBytes) throw MicUpdateException()
                        out.write(buf, 0, c)
                    }
                }
                return out.toByteArray().toString(Charsets.UTF_8)
            } finally {
                resp.close()
            }
        }
    }
}

class MicUpdateException : Exception()

object Updates {
    private const val PREFS = "microphone_updates"
    private const val KEY_INFO = "cached_info"
    private const val KEY_LAST_CHECK = "last_check"
    private val mutex = Mutex()
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        initialized = true
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cached = prefs.getString(KEY_INFO, null)
        if (!cached.isNullOrBlank()) {
            val info = runCatching { UpdateInfo.parse(cached) }.getOrNull()
            if (info != null) {
                _state.value = UpdateState.Available(info)
                return
            }
        }
        if (prefs.getLong(KEY_LAST_CHECK, 0L) > 0L) {
            _state.value = UpdateState.UpToDate(BuildConfig.VERSION_NAME)
        }
    }

    fun due(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return System.currentTimeMillis() - prefs.getLong(KEY_LAST_CHECK, 0L) >= 24L * 60L * 60L * 1000L
    }

    fun enqueueIfDue(context: Context) {
        if (!due(context)) return
        val req = OneTimeWorkRequestBuilder<UpdateCheckWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        runCatching {
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("microphone-update-check", ExistingWorkPolicy.KEEP, req)
        }
    }

    fun checkAsync(context: Context, manual: Boolean) {
        val app = context.applicationContext
        scope.launch { check(app, manual) }
    }

    suspend fun check(context: Context, manual: Boolean): UpdateState {
        val app = context.applicationContext
        if (!mutex.tryLock()) return _state.value
        return try {
            val previous = _state.value
            if (previous is UpdateState.Downloading || previous is UpdateState.Installing) return previous
            _state.value = UpdateState.Checking
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    UpdateInfo.parse(UpdateHttp.getText(UPDATE_JSON_URL, 256L * 1024))
                }
            }
            val next = result.fold(
                onSuccess = { info ->
                    if (info == null) {
                        prefs.edit().remove(KEY_INFO).apply()
                        UpdateState.UpToDate(BuildConfig.VERSION_NAME)
                    } else {
                        prefs.edit().putString(KEY_INFO, info.rawJson).apply()
                        UpdateState.Available(info)
                    }
                },
                onFailure = {
                    if (manual || previous !is UpdateState.Available) {
                        UpdateState.Failed("check", (previous as? UpdateState.Available)?.info)
                    } else previous
                }
            )
            _state.value = next
            next
        } finally {
            mutex.unlock()
        }
    }

    fun download(context: Context, info: UpdateInfo? = null) {
        val current = _state.value
        if (current is UpdateState.Downloading || current is UpdateState.Installing) return
        val target = info ?: (current as? UpdateState.Available)?.info ?: return
        _state.value = UpdateState.Downloading(target, UpdateStage.PREPARING, -1)
        val intent = Intent(context, UpdateDownloadService::class.java)
            .setAction(UpdateDownloadService.ACTION_START)
            .putExtra(UpdateDownloadService.EXTRA_INFO, target.rawJson)
        runCatching {
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }.onFailure {
            _state.value = UpdateState.Failed("download", target)
        }
    }

    fun cancelDownload() {
        UpdateDownloadService.cancelActive()
    }

    internal fun publish(state: UpdateState) {
        _state.value = state
    }

    internal fun cachedInfo(context: Context): UpdateInfo? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_INFO, null)?.let { runCatching { UpdateInfo.parse(it) }.getOrNull() }
    }
}
