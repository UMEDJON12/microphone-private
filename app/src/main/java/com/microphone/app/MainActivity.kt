package com.microphone.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.microphone.app.data.localizedBaseContext
import com.microphone.app.ui.LibraryScreen
import com.microphone.app.ui.MicSurface
import com.microphone.app.ui.MicrophoneTheme
import com.microphone.app.ui.RecordScreen
import com.microphone.app.ui.SettingsScreen
import com.microphone.app.ui.StudioScreen

class MainActivity : ComponentActivity() {
    private val vm: MicrophoneViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(localizedBaseContext(newBase))
    }

    override fun onResume() {
        super.onResume()
        vm.refreshRoute()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MicrophoneTheme {
                var selectedTab by remember { mutableIntStateOf(0) }
                var hasMic by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    )
                }
                val snack = remember { SnackbarHostState() }
                val toast by vm.toastMessage.collectAsStateWithLifecycle()

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { grants ->
                    hasMic = grants[Manifest.permission.RECORD_AUDIO] == true ||
                        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                }

                LaunchedEffect(Unit) {
                    val perms = buildList {
                        if (!hasMic) add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    if (perms.isNotEmpty()) permissionLauncher.launch(perms.toTypedArray())
                }

                LaunchedEffect(toast) {
                    val msg = toast ?: return@LaunchedEffect
                    snack.showSnackbar(msg)
                    vm.clearToast()
                }

                Scaffold(
                    snackbarHost = { SnackbarHost(snack) },
                    bottomBar = {
                        NavigationBar(containerColor = MicSurface) {
                            val items = listOf(
                                Triple(0, R.string.tab_record, Icons.Filled.Mic),
                                Triple(1, R.string.tab_studio, Icons.Filled.Tune),
                                Triple(2, R.string.tab_library, Icons.Filled.LibraryMusic),
                                Triple(3, R.string.tab_settings, Icons.Filled.Settings),
                            )
                            items.forEach { (idx, labelRes, icon) ->
                                NavigationBarItem(
                                    selected = selectedTab == idx,
                                    onClick = { selectedTab = idx },
                                    icon = { Icon(icon, contentDescription = null) },
                                    label = { Text(stringResource(labelRes)) },
                                )
                            }
                        }
                    },
                ) { padding ->
                    Box(modifier = Modifier.padding(padding)) {
                        when (selectedTab) {
                            0 -> RecordScreen(
                                vm = vm,
                                hasMicPermission = hasMic,
                                onRequestMicPermission = {
                                    permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                                },
                                onOpenStudio = { selectedTab = 1 },
                            )
                            1 -> StudioScreen(vm = vm)
                            2 -> LibraryScreen(vm = vm, onOpenStudio = { selectedTab = 1 })
                            3 -> SettingsScreen(vm = vm, onLanguageChanged = { recreate() })
                        }
                    }
                }
            }
        }
    }
}
