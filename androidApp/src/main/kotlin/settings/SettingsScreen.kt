package house.movies.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.viewmodel.compose.viewModel
import house.movies.*
import house.movies.downloads.Storage

@Composable
fun Settings(vm: Movies, s: Library, model: SettingsModel = viewModel()) {
    FeatureMessage(model)
    if (LocalTv.current) {
        TvSettings(vm, s, model)
        return
    }
    Heading("Devices")
    DeviceSettings(vm, s, model)
    Heading("Download preferences")
    PreferenceSettings(model, s)
    Heading("Notifications")
    NotificationSettings(model, s)
    Heading("Storage")
    Pill("Manage storage") { vm.go("PC library") }
    Heading("App updates")
    UpdateSettings(vm.updates)
}

@Composable
private fun DeviceSettings(vm: Movies, s: Library, model: SettingsModel) {
    var switch by remember { mutableStateOf<Destination?>(null) }
    val primary = s.migrated?.pc ?: s.primary
    s.migrated?.let { Note("Family host · ${it.url}") }
    s.pcs.forEach { d ->
        Pill(d.name + (if (d.id == primary) " · Family host" else ""), s.preferred == d.id) {
            model.prefer(d)
        }
        if (
            d.cert.isNotBlank() &&
                d.id != primary &&
                (s.migration == null || s.migration.target.pc == d.id)
        )
            Pill(
                if (s.migration == null) "Move family sync to ${d.name}"
                else "Retry family transfer"
            ) {
                switch = d
            }
    }
    switch?.let { d ->
        AlertDialog(
            { switch = null },
            title = { Text("Move family sync to ${d.name}?") },
            text = {
                Text(
                    "Both PCs must be online. Use an empty household on the new PC. Download destinations and personal bookmarks stay unchanged."
                )
            },
            confirmButton = {
                TextButton({
                    switch = null
                    model.move(d)
                }) {
                    Text("Move family sync")
                }
            },
            dismissButton = { TextButton({ switch = null }) { Text("Cancel") } },
        )
    }
    Pill("Add or reconnect") { vm.go("Setup") }
}

@Composable
private fun PreferenceSettings(model: SettingsModel, s: Library) {
    choices.forEach { (key, options) ->
        Cycle(key, s.prefs.getValue(key), options) { value -> model.preference(key, value) }
    }
    Pill("Automatic retry · ${if(s.automatic)"up to 3" else "off"}", s.automatic) {
        model.toggleRetry()
    }
    Heading("Share preferences")
    val peers = s.peers
    if (peers == null) Note("Connect to the primary Windows companion to share preferences.")
    else {
        if (peers.invite.isNotEmpty()) {
            Text("${peers.devices[peers.invite]} · ${peers.mode}")
            peers.values
                .filter { s.prefs[it.key] != it.value }
                .forEach { (k, v) -> Note("$k · ${s.prefs[k]} → $v") }
            ActionButtons {
                listOf("Accept", "Decline").forEach { cmd ->
                    Pill(cmd) { model.share(cmd, peers.invite) }
                }
            }
        }
        if (peers.peer.isNotEmpty())
            Pill("Stop syncing with ${peers.devices[peers.peer]}") { model.share("Disconnect") }
        peers.devices
            .filterKeys { it != peers.peer }
            .forEach { (id, name) ->
                Text(name)
                ActionButtons {
                    listOf("Copy once", "Keep in sync").forEach { cmd ->
                        Pill(cmd) { model.share(cmd, id) }
                    }
                }
            }
    }
}

@Composable
private fun NotificationSettings(model: SettingsModel, s: Library) {
    val permission =
        rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) {}
    if (Build.VERSION.SDK_INT >= 33)
        Pill("Allow notifications") {
            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    Pill("Completed · ${if(s.completed)"on" else "off"}", s.completed) { model.toggleCompleted() }
    Pill("Failures · ${if(s.failures)"on" else "off"}", s.failures) { model.toggleFailures() }
}

@Composable
private fun TvSettings(vm: Movies, s: Library, model: SettingsModel) {
    var category by remember { mutableStateOf("Devices") }
    TvPanes(
        0.55f,
        category,
        { controls ->
            listOf("Devices", "Preferences", "Notifications", "Storage", "App updates").forEach {
                name ->
                TvChoice(name, category == name, controls) { category = name }
            }
        },
    ) {
        when (category) {
            "Devices" -> DeviceSettings(vm, s, model)
            "Preferences" -> PreferenceSettings(model, s)
            "Notifications" -> NotificationSettings(model, s)
            "App updates" -> UpdateSettings(vm.updates)
            "Storage" -> {
                val pc = s.destination
                if (pc == null) Pill("Connect a computer") { vm.go("Setup") }
                else {
                    Heading(pc.name)
                    Storage(vm, pc, s.snapshots[pc.id])
                    if (pc.cert.isEmpty()) Pill("Manage downloads") { vm.go("Downloads") }
                }
            }
        }
    }
}
