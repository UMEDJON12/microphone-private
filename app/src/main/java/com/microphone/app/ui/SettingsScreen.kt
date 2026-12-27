package com.microphone.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.microphone.app.BuildConfig
import com.microphone.app.MicrophoneViewModel
import com.microphone.app.R
import com.microphone.app.data.AppLanguage
import com.microphone.app.data.ExportFormat
import com.microphone.app.data.MicSourceOption
import com.microphone.app.updates.UpdateStage
import com.microphone.app.updates.UpdateState

@Composable
fun SettingsScreen(
    vm: MicrophoneViewModel,
    onLanguageChanged: () -> Unit,
) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val upd by vm.updateState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current

    // Announce download progress milestones every 25% for TalkBack / Jieshuo+
    var lastSpokenStep by remember { mutableIntStateOf(-1) }
    LaunchedEffect(upd) {
        val current = upd
        if (current is UpdateState.Downloading && current.stage == UpdateStage.DOWNLOADING && current.percent >= 0) {
            val step = (current.percent / 25) * 25
            if (step > lastSpokenStep && step in listOf(25, 50, 75, 100)) {
                lastSpokenStep = step
                view.announceForAccessibility(context.getString(R.string.updates_downloading, step))
            }
        } else if (current !is UpdateState.Downloading) {
            lastSpokenStep = -1
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.tab_settings),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )

        // Language
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        AppLanguage.TG to R.string.lang_tg,
                        AppLanguage.RU to R.string.lang_ru,
                        AppLanguage.EN to R.string.lang_en,
                    ).forEach { (lang, res) ->
                        FilterChip(
                            selected = prefs.language == lang,
                            onClick = { vm.setLanguage(lang, onLanguageChanged) },
                            label = { Text(stringResource(res)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                FilterChip(
                    selected = prefs.language == AppLanguage.SYSTEM,
                    onClick = { vm.setLanguage(AppLanguage.SYSTEM, onLanguageChanged) },
                    label = { Text(stringResource(R.string.lang_system)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }

        // Audio options
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.live_monitor_label), modifier = Modifier.weight(1f))
                    Switch(checked = prefs.liveMonitorEnabled, onCheckedChange = { vm.setLiveMonitor(it) })
                }

                Text(stringResource(R.string.settings_export_format), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = prefs.exportFormat == fmt,
                            onClick = { vm.setExportFormat(fmt) },
                            label = { Text(fmt.ext.uppercase()) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }

                Text(stringResource(R.string.settings_mic_source), style = MaterialTheme.typography.titleMedium)
                listOf(
                    MicSourceOption.AUTO to R.string.mic_auto,
                    MicSourceOption.UNPROCESSED to R.string.mic_unprocessed,
                    MicSourceOption.VOICE_RECOGNITION to R.string.mic_voice,
                ).forEach { (opt, labelRes) ->
                    FilterChip(
                        selected = prefs.micSource == opt,
                        onClick = { vm.setMicSource(opt) },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
        }

        // App Updates (SmartVoice TJ standard)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.updates_title), style = MaterialTheme.typography.titleMedium)

                when (val s = upd) {
                    is UpdateState.Idle -> {
                        Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME))
                    }
                    is UpdateState.Checking -> {
                        Text(
                            stringResource(R.string.updates_checking),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is UpdateState.UpToDate -> {
                        Text(
                            stringResource(R.string.updates_up_to_date, s.versionName),
                            color = MicSuccess,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    is UpdateState.Available -> {
                        Text(
                            stringResource(R.string.updates_available, s.info.versionName),
                            color = MicAccent,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        val notes = s.info.notes(prefs.language)
                        if (notes.isNotBlank()) Text(notes, style = MaterialTheme.typography.bodyMedium)
                        Button(
                            onClick = { vm.downloadUpdate() },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        ) {
                            Text(stringResource(R.string.updates_download))
                        }
                    }
                    is UpdateState.Downloading -> {
                        val txt = when (s.stage) {
                            UpdateStage.VERIFYING -> stringResource(R.string.updates_verifying)
                            else -> stringResource(R.string.updates_downloading, s.percent.coerceAtLeast(0))
                        }
                        Text(txt)
                        if (s.percent >= 0) {
                            LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        OutlinedButton(
                            onClick = { vm.cancelUpdateDownload() },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.cancel)) }
                    }
                    is UpdateState.Installing -> {
                        Text(
                            stringResource(R.string.updates_installing),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    is UpdateState.Installed -> {
                        Text(
                            stringResource(R.string.updates_installed, s.versionName),
                            color = MicSuccess,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    is UpdateState.Failed -> {
                        val msg = if (s.reason == "permission") R.string.updates_permission else R.string.updates_failed
                        Text(
                            stringResource(msg),
                            color = MicDanger,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        if (s.reason == "permission") {
                            OutlinedButton(
                                onClick = {
                                    context.startActivity(
                                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                                            .setData(Uri.parse("package:${context.packageName}"))
                                    )
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) { Text(stringResource(R.string.updates_open_settings)) }
                        }
                    }
                }

                if (upd !is UpdateState.Checking && upd !is UpdateState.Downloading) {
                    OutlinedButton(
                        onClick = { vm.checkForUpdates() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.updates_check)) }
                }
            }
        }

        // About & credits
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MicSurface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.settings_about), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.settings_credits), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
