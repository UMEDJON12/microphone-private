package com.microphone.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.microphone.app.R
import com.microphone.app.audio.dsp.EchoPreset
import java.util.Locale

@Composable
fun presetLabel(preset: EchoPreset): String = when (preset) {
    EchoPreset.DRY -> stringResource(R.string.preset_dry)
    EchoPreset.ROOM -> stringResource(R.string.preset_room)
    EchoPreset.STUDIO -> stringResource(R.string.preset_studio)
    EchoPreset.POETRY_HALL -> stringResource(R.string.preset_poetry_hall)
    EchoPreset.SOFT_ECHO -> stringResource(R.string.preset_soft_echo)
    EchoPreset.DEEP_ECHO -> stringResource(R.string.preset_deep_echo)
    EchoPreset.MOUNTAIN -> stringResource(R.string.preset_mountain)
    EchoPreset.DOME -> stringResource(R.string.preset_dome)
}

@Composable
fun ambientLabel(id: String, customName: String = ""): String = when (id) {
    "none" -> stringResource(R.string.ambient_none)
    "real_rain" -> stringResource(R.string.ambient_real_rain)
    "real_thunder_rain" -> stringResource(R.string.ambient_real_thunder_rain)
    "real_waterfall" -> stringResource(R.string.ambient_real_waterfall)
    "real_stream" -> stringResource(R.string.ambient_real_stream)
    "real_water" -> stringResource(R.string.ambient_real_water)
    "real_wind" -> stringResource(R.string.ambient_real_wind)
    "real_night" -> stringResource(R.string.ambient_real_night)
    "synth_rain" -> stringResource(R.string.ambient_synth_rain)
    "synth_waterfall" -> stringResource(R.string.ambient_synth_waterfall)
    "synth_stream" -> stringResource(R.string.ambient_synth_stream)
    "synth_wind" -> stringResource(R.string.ambient_synth_wind)
    "synth_campfire" -> stringResource(R.string.ambient_synth_campfire)
    "synth_night" -> stringResource(R.string.ambient_synth_night)
    "custom" -> customName.ifBlank { stringResource(R.string.ambient_custom) }
    else -> stringResource(R.string.ambient_none)
}

fun formatTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.ROOT, "%02d:%02d", mins, secs)
}
