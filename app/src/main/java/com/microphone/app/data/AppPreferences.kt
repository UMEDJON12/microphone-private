package com.microphone.app.data

import android.content.Context
import android.content.res.Configuration
import android.media.MediaRecorder
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Locale

private val Context.dataStore by preferencesDataStore(name = "microphone_prefs")

enum class AppLanguage(val code: String) {
    SYSTEM("system"),
    TG("tg"),
    RU("ru"),
    EN("en");

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code == code } ?: SYSTEM
    }
}

enum class ExportFormat(val ext: String, val mime: String) {
    M4A("m4a", "audio/mp4"),
    WAV("wav", "audio/wav");

    companion object {
        fun fromExt(ext: String?): ExportFormat =
            entries.firstOrNull { it.ext == ext } ?: M4A
    }
}

enum class MicSourceOption(val id: String, val androidSource: Int) {
    AUTO("auto", MediaRecorder.AudioSource.MIC),
    UNPROCESSED("unprocessed", MediaRecorder.AudioSource.UNPROCESSED),
    VOICE_RECOGNITION("voice", MediaRecorder.AudioSource.VOICE_RECOGNITION);

    companion object {
        fun fromId(id: String?): MicSourceOption =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

data class UserPrefs(
    val language: AppLanguage = AppLanguage.SYSTEM,
    val exportFormat: ExportFormat = ExportFormat.M4A,
    val micSource: MicSourceOption = MicSourceOption.AUTO,
    val liveMonitorEnabled: Boolean = true,
)

class AppPreferences(private val context: Context) {
    private object Keys {
        val LANG = stringPreferencesKey("language")
        val FORMAT = stringPreferencesKey("export_format")
        val MIC = stringPreferencesKey("mic_source")
        val LIVE_MON = booleanPreferencesKey("live_monitor")
    }

    val prefs: Flow<UserPrefs> = context.dataStore.data.map { p ->
        UserPrefs(
            language = AppLanguage.fromCode(p[Keys.LANG]),
            exportFormat = ExportFormat.fromExt(p[Keys.FORMAT]),
            micSource = MicSourceOption.fromId(p[Keys.MIC]),
            liveMonitorEnabled = p[Keys.LIVE_MON] ?: true,
        )
    }

    suspend fun setLanguage(lang: AppLanguage) {
        context.getSharedPreferences("mic_lang_sync", Context.MODE_PRIVATE)
            .edit().putString("language", lang.code).apply()
        context.dataStore.edit { it[Keys.LANG] = lang.code }
    }

    suspend fun setExportFormat(format: ExportFormat) {
        context.dataStore.edit { it[Keys.FORMAT] = format.ext }
    }

    suspend fun setMicSource(source: MicSourceOption) {
        context.dataStore.edit { it[Keys.MIC] = source.id }
    }

    suspend fun setLiveMonitor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.LIVE_MON] = enabled }
    }

    companion object {
        fun readLanguageSync(context: Context): AppLanguage {
            val sp = context.getSharedPreferences("mic_lang_sync", Context.MODE_PRIVATE)
            return AppLanguage.fromCode(sp.getString("language", "system"))
        }
    }
}

fun localizedBaseContext(base: Context, override: AppLanguage? = null): Context {
    val lang = override ?: AppPreferences.readLanguageSync(base)
    if (lang == AppLanguage.SYSTEM) return base
    val locale = Locale(lang.code)
    Locale.setDefault(locale)
    val config = Configuration(base.resources.configuration)
    config.setLocale(locale)
    return base.createConfigurationContext(config)
}
