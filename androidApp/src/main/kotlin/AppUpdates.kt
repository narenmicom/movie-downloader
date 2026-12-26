package house.movies

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.work.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*

@Composable
fun UpdateSettings(updates: AppUpdates) {
    val state by updates.state.collectAsState()
    val scope = rememberCoroutineScope()
    Note("Family Movies ${updates.version}")
    if (state.offer == null && state.message.isNotEmpty()) Note(state.message)
    Pill("Check for updates") { scope.launch { updates.check() } }
}

@Composable
fun UpdatePrompt(updates: AppUpdates) {
    val state by updates.state.collectAsState()
    val offer = state.offer ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var permissionHint by remember(offer) { mutableStateOf("") }

    fun install() {
        scope.launch {
            updates.install(context.cacheDir.resolve("updates")) { file ->
                val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
                check(info?.packageName == context.packageName && info.versionName == offer.version)
                val uri = FileProvider.getUriForFile(context, "house.movies.updates", file)
                context.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                )
            }
        }
    }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (context.packageManager.canRequestPackageInstalls()) install()
            else permissionHint = "Allow installs from Family Movies to continue."
        }
    AlertDialog(
        onDismissRequest = updates::later,
        title = { Text("Family Movies ${offer.version} is available") },
        text = {
            Column {
                if (state.busy) LinearProgressIndicator()
                Text(
                    state.message.ifEmpty {
                        permissionHint.ifEmpty {
                            "Download and verify this update, then open the Android installer?"
                        }
                    }
                )
            }
        },
        confirmButton = {
            if (!state.busy)
                TextButton({
                    permissionHint = ""
                    if (context.packageManager.canRequestPackageInstalls()) install()
                    else
                        runCatching {
                                permission.launch(
                                    Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        "package:${context.packageName}".toUri(),
                                    )
                                )
                            }
                            .onFailure {
                                permissionHint =
                                    "Open Android settings and allow Family Movies to install apps."
                            }
                }) {
                    Text("Download and install")
                }
        },
        dismissButton = { if (!state.busy) TextButton(updates::later) { Text("Later") } },
    )
}

fun scheduleUpdates(context: Context) {
    WorkManager.getInstance(context)
        .enqueueUniquePeriodicWork(
            "app-updates",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .build(),
        )
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return Result.success()
        val offer =
            try {
                withContext(Dispatchers.IO) { checkUpgrade("android") }
            } catch (_: java.io.IOException) {
                return if (runAttemptCount < 3) Result.retry() else Result.success()
            } ?: return Result.success()
        val tv =
            context.getSystemService(UiModeManager::class.java).currentModeType ==
                Configuration.UI_MODE_TYPE_TELEVISION
        val target = if (tv) Television::class.java else Phone::class.java
        val intent = Intent(context, target).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        manager.createNotificationChannel(
            NotificationChannel("updates", "App updates", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val notification =
            Notification.Builder(context, "updates")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Family Movies ${offer.version} is available")
                .setContentText("Open the app to review the update.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        try {
            manager.notify("updates", 1, notification)
        } catch (_: SecurityException) {
            // Notifications can be revoked while the network request is running.
        }
        return Result.success()
    }
}
