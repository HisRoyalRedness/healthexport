package nz.home.healthexport

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.launch
import java.time.ZoneId

class MainActivity : ComponentActivity() {

    private val prefs by lazy { Prefs(this) }
    private var hcStatus by mutableStateOf("Checking…")
    private var hcOk by mutableStateOf(false)
    private var driveStatus by mutableStateOf("Not connected")
    private var refreshTick by mutableStateOf(0)
    private var exportHour by mutableStateOf(9)
    private var exportMinute by mutableStateOf(0)

    private fun pickExportTime() {
        android.app.TimePickerDialog(this, { _, hour, minute ->
            prefs.exportHour = hour
            prefs.exportMinute = minute
            ExportWorker.reschedule(this)
            refresh()
        }, prefs.exportHour, prefs.exportMinute, true).show()
    }

    private val hcPermissionLauncher =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { refresh() }

    private val notificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val driveConsentLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
            runCatching {
                val result = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(res.data)
                prefs.account = Auth.accountEmail(result) ?: prefs.account ?: "connected"
            }.onFailure { driveStatus = "Sign-in failed: ${it.message}" }
            refresh()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        ExportWorker.scheduleDaily(this)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { Screen() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        refreshTick++
        exportHour = prefs.exportHour
        exportMinute = prefs.exportMinute
        if (!HealthReader.isAvailable(this)) {
            hcOk = false
            hcStatus = "Health Connect isn't available on this phone."
        } else {
            lifecycleScope.launch {
                val reader = HealthReader(this@MainActivity, ZoneId.systemDefault())
                val granted = reader.grantedPermissions()
                val missingData = HealthReader.DATA_PERMISSIONS - granted
                val missingExtra = HealthReader.ALL_PERMISSIONS - HealthReader.DATA_PERMISSIONS - granted
                hcOk = missingData.isEmpty()
                hcStatus = when {
                    missingData.isNotEmpty() -> "${missingData.size} data permissions not granted."
                    !reader.backgroundReadSupported() -> "Granted, but this Health Connect version can't read in the background."
                    missingExtra.isNotEmpty() -> "Data granted. Still needed: " +
                        missingExtra.joinToString { it.substringAfterLast('.').lowercase().replace('_', ' ') }
                    else -> "All permissions granted, including background and history."
                }
            }
        }
        driveStatus = prefs.account?.let { acct ->
            "Connected ($acct). Folder: ${Exporter.FOLDER_NAME}" + if (prefs.folderId == null) " (created on first export)" else ""
        } ?: "Not connected"
    }

    private fun connectDrive() {
        lifecycleScope.launch {
            runCatching { Auth.authorize(this@MainActivity) }
                .onSuccess { result ->
                    val pi = result.pendingIntent
                    if (result.hasResolution() && pi != null) {
                        driveConsentLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                    } else {
                        prefs.account = Auth.accountEmail(result) ?: "connected"
                        refresh()
                    }
                }
                .onFailure { driveStatus = "Sign-in failed: ${it.message}" }
        }
    }

    @Composable
    private fun Screen() {
        val work by WorkManager.getInstance(this).getWorkInfosForUniqueWorkLiveData(ExportWorker.NOW).observeAsState()
        val running = work?.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED } == true
        val daily by WorkManager.getInstance(this).getWorkInfosForUniqueWorkLiveData(ExportWorker.DAILY).observeAsState()
        @Suppress("UNUSED_VARIABLE") val tick = refreshTick + (work?.hashCode() ?: 0)

        Column(
            Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("HealthExport", style = MaterialTheme.typography.headlineMedium)

            Section("Health Connect") {
                Text(hcStatus)
                Button(onClick = { hcPermissionLauncher.launch(HealthReader.ALL_PERMISSIONS) }) { Text("Grant") }
            }

            Section("Google Drive") {
                Text(driveStatus)
                Button(onClick = { connectDrive() }) { Text("Connect") }
            }

            Section("Daily export") {
                Text("Runs every day at about %02d:%02d. Android may start it a little later.".format(exportHour, exportMinute))
                val booked = daily?.firstOrNull { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
                val next = booked?.nextScheduleTimeMillis?.takeIf { it != Long.MAX_VALUE }
                    ?.let { java.time.Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()) }
                    ?: if (booked != null) ExportWorker.nextRunTime(this@MainActivity) else null
                Text(
                    next?.let { "Next run: " + it.toLocalDateTime().withSecond(0).withNano(0).toString().replace('T', ' ') }
                        ?: "Not scheduled.",
                )
                OutlinedButton(onClick = { pickExportTime() }) { Text("Change time") }
            }

            Section("Last export") {
                Text(
                    prefs.lastRunTime?.let {
                        "${prefs.lastRunTime} (${prefs.lastRunTrigger}): ${prefs.lastRunResult}\n${prefs.lastRunMessage}"
                    } ?: "No export yet.",
                )
                if (running) Text("Export running…")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(enabled = !running && hcOk, onClick = { ExportWorker.runNow(this@MainActivity, Trigger.MANUAL) }) {
                    Text("Export now")
                }
                OutlinedButton(enabled = !running && hcOk, onClick = { ExportWorker.runNow(this@MainActivity, Trigger.FULL) }) {
                    Text("Full re-export")
                }
            }
            Text(
                "Export now re-reads the last ${Exporter.WINDOW_DAYS} days. Full re-export rebuilds every file from ${Exporter.FULL_START}.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    @Composable
    private fun Section(title: String, content: @Composable () -> Unit) {
        Card(Modifier.padding(0.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                content()
            }
        }
    }
}
