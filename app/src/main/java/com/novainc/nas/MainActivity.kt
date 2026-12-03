package com.novainc.nas

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.novainc.nas.store.Store
import com.novainc.nas.theme.NasTheme
import com.novainc.nas.ui.NasApp
import com.novainc.nas.ui.NasViewModel

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_OPEN_TAB = "open_tab"
    }

    private val vm: NasViewModel by viewModels()

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val exportPicker =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) vm.exportBackupTo(uri)
        }

    private val importPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) vm.importBackupFrom(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(this)
        // The decryption key arrives baked into the build (GitHub secret);
        // provision it into Keystore-wrapped storage. No paste step.
        store.provisionBakedIdentity()
        // Realtime publish pushes: subscribe to the updates topic.
        com.novainc.nas.core.NasMessagingService.subscribeToUpdateTopic()
        // The guardian keeps NAS resident so checks survive the
        // phone sleeping; opening NAS (re)starts it.
        com.novainc.nas.core.GuardianService.start(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        vm.backupExportLauncher = { exportPicker.launch("nas-backup.json") }
        vm.backupImportLauncher = { importPicker.launch(arrayOf("application/json")) }
        val openTab = intent?.getStringExtra(EXTRA_OPEN_TAB)
        setContent {
            val state by vm.state.collectAsState()
            NasTheme(mode = state.settings.theme) {
                NasApp(vm, initialTab = openTab)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Returning to NAS refreshes installed state (an install the owner
        // confirmed in the system sheet lands here).
        vm.refreshViews()
    }

    /** Opens the system grant screen for "install unknown apps", the one
     *  grant Android reserves to the user (spec §5.4). */
    fun openInstallGrant() {
        startActivity(
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName"),
            )
        )
    }
}
