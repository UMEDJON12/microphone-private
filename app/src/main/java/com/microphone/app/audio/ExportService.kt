package com.microphone.app.audio

import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.microphone.app.MainActivity
import com.microphone.app.NotificationChannels
import com.microphone.app.R
import com.microphone.app.audio.dsp.AudioTranscoder
import com.microphone.app.data.ExportFormat
import com.microphone.app.data.MicDatabase
import com.microphone.app.data.localizedBaseContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

sealed interface ExportState {
    data object Idle : ExportState
    data class Working(val percent: Int, val stage: String) : ExportState
    data class Done(val projectId: Long, val outputPath: String, val shareUri: String, val mime: String) : ExportState
    data class Failed(val reason: String) : ExportState
}

/**
 * Foreground export service: renders full DSP mix + backing track + nature sound to WAV or M4A
 * and saves cleanly to Music/Microphone/ via MediaStore (scoped storage, no dangerous permissions).
 */
class ExportService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelled = AtomicBoolean(false)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(localizedBaseContext(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            cancelled.set(true)
            return START_NOT_STICKY
        }
        val projectId = intent?.getLongExtra(EXTRA_PROJECT_ID, -1L) ?: -1L
        val formatExt = intent?.getStringExtra(EXTRA_FORMAT) ?: ExportFormat.M4A.ext
        val format = ExportFormat.fromExt(formatExt)
        if (projectId <= 0L) {
            stopSelf()
            return START_NOT_STICKY
        }
        NotificationChannels.ensure(this)
        cancelled.set(false)
        _state.value = ExportState.Working(0, "mix")
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotif(0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }
        scope.launch {
            runExport(projectId, format)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelled.set(true)
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun runExport(projectId: Long, format: ExportFormat) {
        val db = MicDatabase.get(this)
        val project = db.projects().getById(projectId)
        if (project == null) {
            _state.value = ExportState.Failed("missing")
            return
        }
        val voiceFile = File(project.voicePath)
        if (!voiceFile.exists()) {
            _state.value = ExportState.Failed("missing")
            return
        }
        val config = project.dspConfig()
        val backingFile = project.backingPcmPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
        val ambientRealFile = when {
            config.ambientId == AmbientCatalog.CUSTOM ->
                project.customAmbientPcmPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
            config.ambientId.startsWith("real_") ->
                AmbientCatalog.resolveRealPcm(this, config.ambientId)
            else -> null
        }

        val exportDir = File(filesDir, "exports").apply { mkdirs() }
        val safeTitle = project.title.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").trim('_').ifBlank { "recording" }
        val fileName = "${safeTitle}_${System.currentTimeMillis() / 1000}.${format.ext}"
        val mixWav = File(cacheDir, "mix_temp_${projectId}.wav")
        val localOut = File(exportDir, fileName)

        try {
            val mixedOk = ProjectMixer.renderMixToWav(
                voiceWav = voiceFile,
                backingPcm = backingFile,
                ambientRealPcm = ambientRealFile,
                configRaw = config,
                outputWav = mixWav,
                isCancelled = { cancelled.get() },
                onProgress = { pct ->
                    val scaled = if (format == ExportFormat.M4A) (pct * 70) / 100 else pct
                    _state.value = ExportState.Working(scaled, "mix")
                    updateNotif(scaled)
                },
            )
            if (!mixedOk || cancelled.get()) {
                _state.value = ExportState.Failed(if (cancelled.get()) "cancelled" else "mix")
                return
            }

            if (format == ExportFormat.M4A) {
                val encOk = AudioTranscoder.encodeWavToM4a(mixWav, localOut) { pct ->
                    val scaled = 70 + (pct * 30) / 100
                    _state.value = ExportState.Working(scaled, "encode")
                    updateNotif(scaled)
                }
                if (!encOk || !localOut.exists()) {
                    _state.value = ExportState.Failed("encode")
                    return
                }
            } else {
                if (localOut.exists()) localOut.delete()
                mixWav.copyTo(localOut, overwrite = true)
            }

            val savedUri = saveToMediaStore(localOut, fileName, format.mime)
            db.projects().update(project.copy(lastExportPath = localOut.absolutePath))
            val uriStr = savedUri?.toString().orEmpty()
            _state.value = ExportState.Done(projectId, localOut.absolutePath, uriStr, format.mime)
            postDoneNotif(project.title)
        } catch (_: Throwable) {
            _state.value = ExportState.Failed("io")
        } finally {
            runCatching { mixWav.delete() }
        }
    }

    private fun saveToMediaStore(file: File, displayName: String, mime: String): Uri? {
        return runCatching {
            val resolver = contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Audio.Media.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Microphone")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { inp -> inp.copyTo(out, 65_536) }
            }
            if (Build.VERSION.SDK_INT >= 29) {
                resolver.update(uri, ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }, null, null)
            }
            uri
        }.getOrNull()
    }

    private fun buildNotif(percent: Int) = NotificationCompat.Builder(this, NotificationChannels.EXPORT)
        .setSmallIcon(R.drawable.ic_stat_mic)
        .setContentTitle(getString(R.string.notif_export_title))
        .setContentText(getString(R.string.notif_update_percent, percent))
        .setProgress(100, percent, false)
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setSilent(true)
        .build()

    private fun updateNotif(percent: Int) {
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotif(percent)) }
    }

    private fun postDoneNotif(title: String) {
        val open = PendingIntent.getActivity(
            this, 21,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(this, NotificationChannels.EXPORT)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(getString(R.string.notif_export_done))
            .setContentText(title)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(DONE_ID, n) }
    }

    companion object {
        const val ACTION_EXPORT = "com.microphone.app.action.EXPORT"
        const val ACTION_CANCEL = "com.microphone.app.action.EXPORT_CANCEL"
        const val EXTRA_PROJECT_ID = "project_id"
        const val EXTRA_FORMAT = "format"
        const val NOTIFICATION_ID = 42
        const val DONE_ID = 43

        private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
        val state: StateFlow<ExportState> = _state.asStateFlow()

        fun resetState() {
            _state.value = ExportState.Idle
        }
    }
}
