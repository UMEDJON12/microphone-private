package com.microphone.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.microphone.app.MicrophoneViewModel
import com.microphone.app.R
import com.microphone.app.audio.AmbientCatalog
import com.microphone.app.audio.OutputRoute
import com.microphone.app.audio.RecorderStatus
import com.microphone.app.audio.dsp.EchoPreset

@Composable
fun RecordScreen(
    vm: MicrophoneViewModel,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onOpenStudio: () -> Unit,
) {
    val rec by vm.recSnapshot.collectAsStateWithLifecycle()
    val cfg by vm.draftConfig.collectAsStateWithLifecycle()
    val backingName by vm.draftBackingName.collectAsStateWithLifecycle()
    val customAmbName by vm.draftCustomAmbName.collectAsStateWithLifecycle()
    val loading by vm.isLoadingAudio.collectAsStateWithLifecycle()

    val backingPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importBackingTrack(uri, forStudio = false)
    }
    val ambientPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importCustomAmbient(uri, forStudio = false)
    }

    val statusText = when (rec.status) {
        RecorderStatus.IDLE -> stringResource(R.string.record_status_idle)
        RecorderStatus.RECORDING -> stringResource(R.string.record_status_recording)
        RecorderStatus.PAUSED -> stringResource(R.string.record_status_paused)
    }
    val routeText = when (rec.route) {
        OutputRoute.WIRED_HEADPHONES -> stringResource(R.string.route_wired)
        OutputRoute.BLUETOOTH -> stringResource(R.string.route_bluetooth)
        OutputRoute.SPEAKER -> stringResource(R.string.route_speaker)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )

        // Status + Timer card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(20.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (rec.status == RecorderStatus.RECORDING) MicDanger else MicText,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Text(
                    text = formatTimeMs(rec.elapsedMs),
                    fontSize = 42.sp,
                    fontWeight = FontWeight.Bold,
                    color = MicText,
                )
                val levelPct = (rec.level * 100).toInt().coerceIn(0, 100)
                val levelDesc = stringResource(R.string.record_level_desc, levelPct)
                LinearProgressIndicator(
                    progress = { rec.level },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .semantics { contentDescription = levelDesc },
                    color = if (rec.clipped) MicDanger else MicAccent,
                    trackColor = MicSurfaceHigh,
                )
                if (rec.clipped) {
                    Text(
                        text = stringResource(R.string.record_clipped),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MicDanger,
                        textAlign = TextAlign.Center,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Headphones,
                        contentDescription = null,
                        tint = if (rec.route == OutputRoute.WIRED_HEADPHONES) MicSuccess else MicTextMuted,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = routeText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (rec.route == OutputRoute.WIRED_HEADPHONES) MicSuccess else MicTextMuted,
                    )
                }
            }
        }

        if (!hasMicPermission) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MicSurfaceHigh),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.record_permission_needed), textAlign = TextAlign.Center)
                    Button(onClick = onRequestMicPermission, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                        Text(stringResource(R.string.record_permission_button))
                    }
                }
            }
        } else {
            // Big accessible Record / Pause / Stop controls
            Row(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (rec.status != RecorderStatus.IDLE) {
                    val pauseLabel = stringResource(if (rec.status == RecorderStatus.PAUSED) R.string.resume else R.string.pause)
                    OutlinedButton(
                        onClick = { vm.togglePauseRecording() },
                        shape = CircleShape,
                        modifier = Modifier
                            .size(64.dp)
                            .semantics { contentDescription = pauseLabel },
                    ) {
                        Icon(
                            imageVector = if (rec.status == RecorderStatus.PAUSED) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }

                val mainLabel = stringResource(
                    if (rec.status == RecorderStatus.IDLE) R.string.record_start else R.string.record_stop
                )
                Button(
                    onClick = {
                        if (rec.status == RecorderStatus.IDLE) vm.startRecording()
                        else vm.stopRecording { onOpenStudio() }
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (rec.status == RecorderStatus.IDLE) MicAccent else MicDanger,
                        contentColor = if (rec.status == RecorderStatus.IDLE) MicBg else androidx.compose.ui.graphics.Color.White,
                    ),
                    modifier = Modifier
                        .size(96.dp)
                        .semantics { contentDescription = mainLabel },
                ) {
                    Icon(
                        imageVector = if (rec.status == RecorderStatus.IDLE) Icons.Filled.Mic else Icons.Filled.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                    )
                }
            }
            Text(
                text = stringResource(if (rec.status == RecorderStatus.IDLE) R.string.record_start else R.string.record_stop),
                style = MaterialTheme.typography.labelLarge,
                color = MicTextMuted,
            )
        }

        // Echo & Reverb Presets quick row
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = MicAccent)
                    Text(stringResource(R.string.preset_section_title), style = MaterialTheme.typography.titleMedium)
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EchoPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = cfg.presetId == preset.id,
                            onClick = { vm.setDraftPreset(preset) },
                            label = { Text(presetLabel(preset)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
        }

        // Quick Backing Track selector
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.MusicNote, contentDescription = null, tint = MicAccent)
                    Text(stringResource(R.string.backing_title), style = MaterialTheme.typography.titleMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = backingName.ifBlank { stringResource(R.string.backing_none) },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (backingName.isNotBlank()) {
                        IconButton(onClick = { vm.clearDraftBacking() }) {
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
                if (backingName.isNotBlank()) {
                    Text(stringResource(R.string.backing_volume, (cfg.backingVolume * 100).toInt()))
                    Slider(
                        value = cfg.backingVolume,
                        onValueChange = { v -> vm.updateDraftConfig { it.copy(backingVolume = v) } },
                        valueRange = 0f..1.2f,
                    )
                }
            }
        }

        // Quick Nature Sound selector
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.WaterDrop, contentDescription = null, tint = MicAccent)
                    Text(stringResource(R.string.ambient_title), style = MaterialTheme.typography.titleMedium)
                }
                Text(stringResource(R.string.ambient_group_real), style = MaterialTheme.typography.bodyMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = cfg.ambientId == AmbientCatalog.NONE,
                        onClick = { vm.setDraftAmbient(AmbientCatalog.NONE) },
                        label = { Text(ambientLabel(AmbientCatalog.NONE)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                    AmbientCatalog.realTracks.forEach { t ->
                        FilterChip(
                            selected = cfg.ambientId == t.id,
                            onClick = { vm.setDraftAmbient(t.id) },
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
                            onClick = { vm.setDraftAmbient(t.id) },
                            label = { Text(ambientLabel(t.id)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                    FilterChip(
                        selected = cfg.ambientId == AmbientCatalog.CUSTOM,
                        onClick = { ambientPicker.launch(arrayOf("audio/*")) },
                        label = { Text(ambientLabel(AmbientCatalog.CUSTOM, customAmbName)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
                if (cfg.ambientId != AmbientCatalog.NONE) {
                    Text(stringResource(R.string.ambient_volume, (cfg.ambientVolume * 100).toInt()))
                    Slider(
                        value = cfg.ambientVolume,
                        onValueChange = { v -> vm.updateDraftConfig { it.copy(ambientVolume = v) } },
                        valueRange = 0f..1.2f,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
