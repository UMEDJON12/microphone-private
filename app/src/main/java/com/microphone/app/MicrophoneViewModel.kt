package com.microphone.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.microphone.app.audio.AmbientCatalog
import com.microphone.app.audio.ExportService
import com.microphone.app.audio.ExportState
import com.microphone.app.audio.LiveAudioEngine
import com.microphone.app.audio.OutputRoute
import com.microphone.app.audio.PlayerSnapshot
import com.microphone.app.audio.ProjectPlayer
import com.microphone.app.audio.RecorderSnapshot
import com.microphone.app.audio.RecorderStatus
import com.microphone.app.audio.RecordingService
import com.microphone.app.audio.dsp.AudioTranscoder
import com.microphone.app.audio.dsp.DspConfig
import com.microphone.app.audio.dsp.EchoPreset
import com.microphone.app.audio.dsp.WavIo
import com.microphone.app.data.AppLanguage
import com.microphone.app.data.AppPreferences
import com.microphone.app.data.ExportFormat
import com.microphone.app.data.MicDatabase
import com.microphone.app.data.MicSourceOption
import com.microphone.app.data.RecordingProject
import com.microphone.app.data.UserPrefs
import com.microphone.app.updates.UpdateState
import com.microphone.app.updates.Updates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MicrophoneViewModel(app: Application) : AndroidViewModel(app) {
    private val db = MicDatabase.get(app)
    private val prefsRepo = AppPreferences(app)
    private val recorder = LiveAudioEngine(app)
    private val player = ProjectPlayer()

    val projects: StateFlow<List<RecordingProject>> = db.projects().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val prefs: StateFlow<UserPrefs> = prefsRepo.prefs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPrefs())

    val updateState: StateFlow<UpdateState> = Updates.state
    val exportState: StateFlow<ExportState> = ExportService.state

    private val _recSnapshot = MutableStateFlow(RecorderSnapshot(route = recorder.detectOutputRoute()))
    val recSnapshot: StateFlow<RecorderSnapshot> = _recSnapshot.asStateFlow()

    private val _playerSnapshot = MutableStateFlow(PlayerSnapshot())
    val playerSnapshot: StateFlow<PlayerSnapshot> = _playerSnapshot.asStateFlow()

    // Draft settings used while recording a brand-new poem
    private val _draftConfig = MutableStateFlow(DspConfig())
    val draftConfig: StateFlow<DspConfig> = _draftConfig.asStateFlow()

    private val _draftBackingPath = MutableStateFlow("")
    val draftBackingPath: StateFlow<String> = _draftBackingPath.asStateFlow()
    private val _draftBackingName = MutableStateFlow("")
    val draftBackingName: StateFlow<String> = _draftBackingName.asStateFlow()

    private val _draftCustomAmbPath = MutableStateFlow("")
    val draftCustomAmbPath: StateFlow<String> = _draftCustomAmbPath.asStateFlow()
    private val _draftCustomAmbName = MutableStateFlow("")
    val draftCustomAmbName: StateFlow<String> = _draftCustomAmbName.asStateFlow()

    // Active project open in Studio tab
    private val _activeProjectId = MutableStateFlow<Long?>(null)
    val activeProjectId: StateFlow<Long?> = _activeProjectId.asStateFlow()

    private val _studioConfig = MutableStateFlow(DspConfig())
    val studioConfig: StateFlow<DspConfig> = _studioConfig.asStateFlow()

    private val _isLoadingAudio = MutableStateFlow(false)
    val isLoadingAudio: StateFlow<Boolean> = _isLoadingAudio.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    init {
        recorder.setSnapshotListener { _recSnapshot.value = it }
        player.setSnapshotListener { _playerSnapshot.value = it }
        viewModelScope.launch {
            prefs.collect { p ->
                recorder.setLiveMonitorEnabled(p.liveMonitorEnabled)
            }
        }
        viewModelScope.launch {
            projects.collect { list ->
                if (_activeProjectId.value == null && list.isNotEmpty()) {
                    selectProject(list.first().id)
                }
            }
        }
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun refreshRoute() {
        _recSnapshot.value = _recSnapshot.value.copy(route = recorder.detectOutputRoute())
    }

    fun setDraftPreset(preset: EchoPreset) {
        val next = _draftConfig.value.withPreset(preset)
        _draftConfig.value = next
        recorder.updateConfig(next)
    }

    fun setDraftAmbient(id: String) {
        val next = _draftConfig.value.copy(ambientId = id)
        _draftConfig.value = next
        recorder.updateConfig(next)
        viewModelScope.launch(Dispatchers.IO) {
            val realPcm = resolveAmbientPcm(id, _draftCustomAmbPath.value)
            val backPcm = _draftBackingPath.value.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
            recorder.setTracks(backPcm, realPcm)
        }
    }

    fun updateDraftConfig(transform: (DspConfig) -> DspConfig) {
        val next = transform(_draftConfig.value).sanitized()
        _draftConfig.value = next
        recorder.updateConfig(next)
    }

    fun clearDraftBacking() {
        _draftBackingPath.value = ""
        _draftBackingName.value = ""
        viewModelScope.launch(Dispatchers.IO) {
            val realPcm = resolveAmbientPcm(_draftConfig.value.ambientId, _draftCustomAmbPath.value)
            recorder.setTracks(null, realPcm)
        }
    }

    fun startRecording() {
        if (recorder.isRecording()) return
        stopPlayback()
        val app = getApplication<Application>()
        viewModelScope.launch {
            val stamp = System.currentTimeMillis()
            val wavFile = File(File(app.filesDir, "projects/$stamp").apply { mkdirs() }, "voice.wav")
            val realPcm = withContext(Dispatchers.IO) {
                resolveAmbientPcm(_draftConfig.value.ambientId, _draftCustomAmbPath.value)
            }
            val backPcm = _draftBackingPath.value.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
            recorder.updateConfig(_draftConfig.value)
            recorder.setTracks(backPcm, realPcm)
            val ok = recorder.startRecording(wavFile, prefs.value.micSource.androidSource)
            if (ok) {
                runCatching {
                    ContextCompat.startForegroundService(
                        app,
                        Intent(app, RecordingService::class.java).setAction(RecordingService.ACTION_START)
                    )
                }
            } else {
                _toastMessage.value = app.getString(R.string.record_error)
            }
        }
    }

    fun togglePauseRecording() {
        recorder.togglePause()
    }

    fun stopRecording(onSaved: (Long) -> Unit = {}) {
        if (!recorder.isRecording()) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) { recorder.stopRecording() }
            runCatching {
                app.startService(Intent(app, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
            }
            if (file != null) {
                val dur = withContext(Dispatchers.IO) { WavIo.readDurationMs(file) }
                val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())
                val title = app.getString(R.string.default_project_title, fmt)
                val cfg = _draftConfig.value
                val project = RecordingProject(
                    title = title,
                    voicePath = file.absolutePath,
                    durationMs = dur,
                    createdAt = System.currentTimeMillis(),
                    backingPcmPath = _draftBackingPath.value,
                    backingName = _draftBackingName.value,
                    customAmbientPcmPath = _draftCustomAmbPath.value,
                    customAmbientName = _draftCustomAmbName.value,
                    dspJson = RecordingProject.encodeDsp(cfg),
                )
                val id = withContext(Dispatchers.IO) { db.projects().insert(project) }
                _activeProjectId.value = id
                _studioConfig.value = cfg
                _toastMessage.value = app.getString(R.string.record_saved_toast, title)
                onSaved(id)
            }
        }
    }

    fun selectProject(projectId: Long) {
        viewModelScope.launch {
            val p = withContext(Dispatchers.IO) { db.projects().getById(projectId) } ?: return@launch
            _activeProjectId.value = p.id
            _studioConfig.value = p.dspConfig()
        }
    }

    fun updateStudioConfig(transform: (DspConfig) -> DspConfig) {
        val next = transform(_studioConfig.value).sanitized()
        _studioConfig.value = next
        player.updateConfig(next)
        val pid = _activeProjectId.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val existing = db.projects().getById(pid) ?: return@launch
            db.projects().update(existing.copy(dspJson = RecordingProject.encodeDsp(next)))
            if (next.ambientId != existing.dspConfig().ambientId) {
                val backFile = existing.backingPcmPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
                val ambFile = resolveAmbientPcm(next.ambientId, existing.customAmbientPcmPath)
                player.updateTracks(backFile, ambFile)
            }
        }
    }

    fun applyStudioPreset(preset: EchoPreset) {
        updateStudioConfig { it.withPreset(preset) }
    }

    fun togglePlayProject(project: RecordingProject) {
        if (_playerSnapshot.value.isPlaying && _playerSnapshot.value.filePath == project.voicePath) {
            stopPlayback()
            return
        }
        val voiceFile = File(project.voicePath)
        if (!voiceFile.exists()) return
        val cfg = if (_activeProjectId.value == project.id) _studioConfig.value else project.dspConfig()
        viewModelScope.launch(Dispatchers.IO) {
            val backFile = project.backingPcmPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
            val ambFile = resolveAmbientPcm(cfg.ambientId, project.customAmbientPcmPath)
            player.play(voiceFile, backFile, ambFile, cfg)
        }
    }

    fun seekBy(deltaMs: Long) {
        val snap = _playerSnapshot.value
        if (!snap.isPlaying) return
        player.seekToMs((snap.positionMs + deltaMs).coerceIn(0L, snap.durationMs))
    }

    fun seekTo(ms: Long) {
        player.seekToMs(ms)
    }

    fun stopPlayback() {
        player.stop()
    }

    fun importBackingTrack(uri: Uri, forStudio: Boolean) {
        importAudioFile(uri, isAmbient = false, forStudio = forStudio)
    }

    fun importCustomAmbient(uri: Uri, forStudio: Boolean) {
        importAudioFile(uri, isAmbient = true, forStudio = forStudio)
    }

    private fun importAudioFile(uri: Uri, isAmbient: Boolean, forStudio: Boolean) {
        val app = getApplication<Application>()
        _isLoadingAudio.value = true
        viewModelScope.launch {
            val displayName = withContext(Dispatchers.IO) { queryDisplayName(uri) }
            val dir = File(app.filesDir, if (isAmbient) "custom_ambient" else "backing_tracks").apply { mkdirs() }
            val outWav = File(dir, "track_${System.currentTimeMillis()}.wav")
            val ok = withContext(Dispatchers.IO) {
                AudioTranscoder.decodeUriToStereoPcm(app, uri, outWav, maxSeconds = 600)
            }
            _isLoadingAudio.value = false
            if (!ok) {
                _toastMessage.value = app.getString(R.string.backing_load_failed)
                return@launch
            }
            if (forStudio) {
                val pid = _activeProjectId.value ?: return@launch
                withContext(Dispatchers.IO) {
                    val p = db.projects().getById(pid) ?: return@withContext
                    val updated = if (isAmbient) {
                        val cfg = _studioConfig.value.copy(ambientId = AmbientCatalog.CUSTOM)
                        _studioConfig.value = cfg
                        p.copy(customAmbientPcmPath = outWav.absolutePath, customAmbientName = displayName, dspJson = RecordingProject.encodeDsp(cfg))
                    } else {
                        p.copy(backingPcmPath = outWav.absolutePath, backingName = displayName)
                    }
                    db.projects().update(updated)
                    val backFile = updated.backingPcmPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
                    val ambFile = resolveAmbientPcm(updated.dspConfig().ambientId, updated.customAmbientPcmPath)
                    player.updateTracks(backFile, ambFile)
                    player.updateConfig(updated.dspConfig())
                }
            } else {
                if (isAmbient) {
                    _draftCustomAmbPath.value = outWav.absolutePath
                    _draftCustomAmbName.value = displayName
                    setDraftAmbient(AmbientCatalog.CUSTOM)
                } else {
                    _draftBackingPath.value = outWav.absolutePath
                    _draftBackingName.value = displayName
                    val ambPcm = withContext(Dispatchers.IO) {
                        resolveAmbientPcm(_draftConfig.value.ambientId, _draftCustomAmbPath.value)
                    }
                    recorder.setTracks(outWav, ambPcm)
                }
            }
        }
    }

    fun clearStudioBacking() {
        val pid = _activeProjectId.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val p = db.projects().getById(pid) ?: return@launch
            val updated = p.copy(backingPcmPath = "", backingName = "")
            db.projects().update(updated)
            val ambFile = resolveAmbientPcm(updated.dspConfig().ambientId, updated.customAmbientPcmPath)
            player.updateTracks(null, ambFile)
        }
    }

    fun exportProject(projectId: Long, format: ExportFormat) {
        val app = getApplication<Application>()
        val intent = Intent(app, ExportService::class.java)
            .setAction(ExportService.ACTION_EXPORT)
            .putExtra(ExportService.EXTRA_PROJECT_ID, projectId)
            .putExtra(ExportService.EXTRA_FORMAT, format.ext)
        ContextCompat.startForegroundService(app, intent)
    }

    fun shareFile(localPath: String, mime: String) {
        val app = getApplication<Application>()
        val file = File(localPath)
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        app.startActivity(Intent.createChooser(share, app.getString(R.string.share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun renameProject(project: RecordingProject, newTitle: String) {
        val clean = newTitle.trim().take(80)
        if (clean.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            db.projects().update(project.copy(title = clean))
        }
    }

    fun deleteProject(project: RecordingProject) {
        if (_playerSnapshot.value.filePath == project.voicePath) stopPlayback()
        viewModelScope.launch(Dispatchers.IO) {
            db.projects().delete(project)
            runCatching { File(project.voicePath).parentFile?.deleteRecursively() }
            if (project.lastExportPath.isNotBlank()) runCatching { File(project.lastExportPath).delete() }
            if (_activeProjectId.value == project.id) _activeProjectId.value = null
        }
    }

    fun setLanguage(lang: AppLanguage, onChanged: () -> Unit) {
        viewModelScope.launch {
            prefsRepo.setLanguage(lang)
            onChanged()
        }
    }

    fun setExportFormat(format: ExportFormat) {
        viewModelScope.launch { prefsRepo.setExportFormat(format) }
    }

    fun setMicSource(source: MicSourceOption) {
        viewModelScope.launch { prefsRepo.setMicSource(source) }
    }

    fun setLiveMonitor(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setLiveMonitor(enabled) }
    }

    fun checkForUpdates() = Updates.checkAsync(getApplication(), manual = true)
    fun downloadUpdate() = Updates.download(getApplication())
    fun cancelUpdateDownload() = Updates.cancelDownload()

    private fun resolveAmbientPcm(ambientId: String, customPath: String): File? {
        val app = getApplication<Application>()
        return when {
            ambientId == AmbientCatalog.CUSTOM -> customPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
            ambientId.startsWith("real_") -> AmbientCatalog.resolveRealPcm(app, ambientId)
            else -> null
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        val cr = getApplication<Application>().contentResolver
        runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0) ?: "audio"
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "audio"
    }

    override fun onCleared() {
        player.stop()
        if (recorder.isRecording()) recorder.stopRecording()
        super.onCleared()
    }
}
