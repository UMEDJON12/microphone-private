package com.microphone.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.microphone.app.MicrophoneViewModel
import com.microphone.app.R
import com.microphone.app.audio.AmbientCatalog
import com.microphone.app.audio.ExportState
import com.microphone.app.audio.dsp.EchoPreset
import com.microphone.app.data.ExportFormat
import java.io.File

@Composable
fun StudioScreen(vm: MicrophoneViewModel) {
    val projects by vm.projects.collectAsStateWithLifecycle()
    val activeId by vm.activeProjectId.collectAsStateWithLifecycle()
    val cfg by vm.studioConfig.collectAsStateWithLifecycle()
    val player by vm.playerSnapshot.collectAsStateWithLifecycle()
    val exportState by vm.exportState.collectAsStateWithLifecycle()
    val loading by vm.isLoadingAudio.collectAsStateWithLifecycle()

    val project = projects.firstOrNull { it.id == activeId }

    val backingPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importBackingTrack(uri, forStudio = true)
    }
    val ambientPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importCustomAmbient(uri, forStudio = true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.tab_studio),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )

        if (project == null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MicSurface),
            ) {
                Text(
                    text = stringResource(R.string.studio_no_project),
                    modifier = Modifier.padding(20.dp),
                    textAlign = TextAlign.Center,
                )
            }
            return@Column
        }

        // Live DSP Preview Transport
        val isThisPlaying = player.isPlaying && player.filePath == project.voicePath
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.studio_active_project, project.title),
                    style = MaterialTheme.typography.titleMedium,
                )
                val dur = if (isThisPlaying && player.durationMs > 0L) player.durationMs else project.durationMs
                val pos = if (isThisPlaying) player.positionMs else 0L
                Slider(
                    value = if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f,
                    onValueChange = { frac -> if (isThisPlaying) vm.seekTo((frac * dur).toLong()) },
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatTimeMs(pos), style = MaterialTheme.typography.bodyMedium)
                    Text(formatTimeMs(dur), style = MaterialTheme.typography.bodyMedium)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val backDesc = stringResource(R.string.seek_back)
                    IconButton(onClick = { vm.seekBy(-5000L) }, modifier = Modifier.semantics { contentDescription = backDesc }) {
                        Icon(Icons.Filled.FastRewind, contentDescription = null)
                    }
                    Spacer(Modifier.width(12.dp))
                    Button(
                        onClick = { vm.togglePlayProject(project) },
                        modifier = Modifier.heightIn(min = 52.dp),
                    ) {
                        Icon(if (isThisPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(if (isThisPlaying) R.string.stop else R.string.play))
                    }
                    Spacer(Modifier.width(12.dp))
                    val fwdDesc = stringResource(R.string.seek_forward)
                    IconButton(onClick = { vm.seekBy(5000L) }, modifier = Modifier.semantics { contentDescription = fwdDesc }) {
                        Icon(Icons.Filled.FastForward, contentDescription = null)
                    }
                }
            }
        }

        // Echo & Reverb presets
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.preset_section_title), style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EchoPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = cfg.presetId == preset.id,
                            onClick = { vm.applyStudioPreset(preset) },
                            label = { Text(presetLabel(preset)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
        }

        // Fine-tune DSP Sliders
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.studio_sliders_title), style = MaterialTheme.typography.titleMedium)

                Text(stringResource(R.string.slider_voice_gain, (cfg.voiceGain * 100).toInt()))
                Slider(cfg.voiceGain, { v -> vm.updateStudioConfig { it.copy(voiceGain = v) } }, valueRange = 0.2f..2.2f)

                Text(stringResource(R.string.slider_echo_mix, (cfg.echoMix * 100).toInt()))
                Slider(cfg.echoMix, { v -> vm.updateStudioConfig { it.copy(echoMix = v) } }, valueRange = 0f..0.85f)

                Text(stringResource(R.string.slider_echo_delay, cfg.echoDelayMs.toInt()))
                Slider(cfg.echoDelayMs, { v -> vm.updateStudioConfig { it.copy(echoDelayMs = v) } }, valueRange = 80f..750f)

                Text(stringResource(R.string.slider_echo_feedback, (cfg.echoFeedback * 100).toInt()))
                Slider(cfg.echoFeedback, { v -> vm.updateStudioConfig { it.copy(echoFeedback = v) } }, valueRange = 0f..0.75f)

                Text(stringResource(R.string.slider_reverb_mix, (cfg.reverbMix * 100).toInt()))
                Slider(cfg.reverbMix, { v -> vm.updateStudioConfig { it.copy(reverbMix = v) } }, valueRange = 0f..0.88f)

                Text(stringResource(R.string.slider_reverb_size, (cfg.reverbSize * 100).toInt()))
                Slider(cfg.reverbSize, { v -> vm.updateStudioConfig { it.copy(reverbSize = v) } }, valueRange = 0.15f..0.95f)

                Text(stringResource(R.string.slider_warmth, cfg.warmthDb))
                Slider(cfg.warmthDb, { v -> vm.updateStudioConfig { it.copy(warmthDb = v) } }, valueRange = -4f..7f)

                Text(stringResource(R.string.slider_presence, cfg.presenceDb))
                Slider(cfg.presenceDb, { v -> vm.updateStudioConfig { it.copy(presenceDb = v) } }, valueRange = -4f..7f)

                Text(stringResource(R.string.slider_compressor, (cfg.compressorAmount * 100).toInt()))
                Slider(cfg.compressorAmount, { v -> vm.updateStudioConfig { it.copy(compressorAmount = v) } }, valueRange = 0f..1f)

                Text(stringResource(R.string.slider_noise_gate, cfg.noiseGateDb.toInt()))
                Slider(cfg.noiseGateDb, { v -> vm.updateStudioConfig { it.copy(noiseGateDb = v) } }, valueRange = -65f..-26f)

                Text(stringResource(R.string.slider_fade_in, cfg.fadeInSec))
                Slider(cfg.fadeInSec, { v -> vm.updateStudioConfig { it.copy(fadeInSec = v) } }, valueRange = 0f..8f)

                Text(stringResource(R.string.slider_fade_out, cfg.fadeOutSec))
                Slider(cfg.fadeOutSec, { v -> vm.updateStudioConfig { it.copy(fadeOutSec = v) } }, valueRange = 0f..10f)
            }
        }

        // Backing track mixer
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.backing_title), style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(project.backingName.ifBlank { stringResource(R.string.backing_none) }, modifier = Modifier.weight(1f))
                    if (project.backingName.isNotBlank()) {
                        IconButton(onClick = { vm.clearStudioBacking() }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.backing_clear))
                        }
                    }
                }
                OutlinedButton(
                    onClick = { backingPicker.launch(arrayOf("audio/*")) },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(stringResource(if (loading) R.string.backing_loading else R.string.backing_pick))
                }
                if (project.backingPcmPath.isNotBlank()) {
                    Text(stringResource(R.string.backing_volume, (cfg.backingVolume * 100).toInt()))
                    Slider(cfg.backingVolume, { v -> vm.updateStudioConfig { it.copy(backingVolume = v) } }, valueRange = 0f..1.4f)
                    Text(stringResource(R.string.backing_ducking, (cfg.backingDucking * 100).toInt()))
                    Slider(cfg.backingDucking, { v -> vm.updateStudioConfig { it.copy(backingDucking = v) } }, valueRange = 0f..0.85f)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = cfg.backingLoop, onCheckedChange = { b -> vm.updateStudioConfig { it.copy(backingLoop = b) } })
                        Text(stringResource(R.string.backing_loop))
                    }
                }
            }
        }

        // Nature Sound mixer
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ambient_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.ambient_group_real), style = MaterialTheme.typography.bodyMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = cfg.ambientId == AmbientCatalog.NONE,
                        onClick = { vm.updateStudioConfig { it.copy(ambientId = AmbientCatalog.NONE) } },
                        label = { Text(ambientLabel(AmbientCatalog.NONE)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                    AmbientCatalog.realTracks.forEach { t ->
                        FilterChip(
                            selected = cfg.ambientId == t.id,
                            onClick = { vm.updateStudioConfig { it.copy(ambientId = t.id) } },
                            label = { Text(ambientLabel(t.id)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                Text(stringResource(R.string.ambient_group_synth), style = MaterialTheme.typography.bodyMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AmbientCatalog.synthTracks.forEach { t ->
                        FilterChip(
                            selected = cfg.ambientId == t.id,
                            onClick = { vm.updateStudioConfig { it.copy(ambientId = t.id) } },
                            label = { Text(ambientLabel(t.id)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                    FilterChip(
                        selected = cfg.ambientId == AmbientCatalog.CUSTOM,
                        onClick = { ambientPicker.launch(arrayOf("audio/*")) },
                        label = { Text(ambientLabel(AmbientCatalog.CUSTOM, project.customAmbientName)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
                OutlinedButton(
                    onClick = { ambientPicker.launch(arrayOf("audio/*")) },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.ambient_pick_custom))
                }
                if (cfg.ambientId != AmbientCatalog.NONE) {
                    Text(stringResource(R.string.ambient_volume, (cfg.ambientVolume * 100).toInt()))
                    Slider(cfg.ambientVolume, { v -> vm.updateStudioConfig { it.copy(ambientVolume = v) } }, valueRange = 0f..1.4f)
                    Text(stringResource(R.string.ambient_ducking, (cfg.ambientDucking * 100).toInt()))
                    Slider(cfg.ambientDucking, { v -> vm.updateStudioConfig { it.copy(ambientDucking = v) } }, valueRange = 0f..0.85f)
                }
            }
        }

        // Export card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurfaceHigh),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val busy = exportState is ExportState.Working
                if (exportState is ExportState.Working) {
                    val pct = (exportState as ExportState.Working).percent
                    Text(
                        stringResource(R.string.export_working, pct),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth().height(8.dp))
                } else if (exportState is ExportState.Done) {
                    val done = exportState as ExportState.Done
                    Text(
                        stringResource(R.string.export_done),
                        color = MicSuccess,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (File(done.outputPath).exists()) {
                        Button(
                            onClick = { vm.shareFile(done.outputPath, done.mime) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.share))
                        }
                    }
                } else if (exportState is ExportState.Failed) {
                    Text(
                        stringResource(R.string.export_failed),
                        color = MicDanger,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }

                Button(
                    onClick = { vm.exportProject(project.id, ExportFormat.M4A) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    Icon(Icons.Filled.Save, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.export_button_m4a))
                }
                OutlinedButton(
                    onClick = { vm.exportProject(project.id, ExportFormat.WAV) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.export_button_wav))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
