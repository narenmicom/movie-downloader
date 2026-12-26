package house.movies

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.awt.Desktop
import java.net.URI
import kotlinx.coroutines.*

@Composable
internal fun JackettPanel(saved: String, save: (String) -> Unit) {
    var expanded by remember { mutableStateOf(saved.isEmpty()) }
    var key by remember(saved) { mutableStateOf(saved) }
    var status by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var manualInstaller by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun open(url: String) {
        runCatching { Desktop.getDesktop().browse(URI(url)) }
            .onFailure { status = "Open $url in your browser." }
    }

    fun persist(value: String) {
        try {
            if (saved != value) save(value)
            status =
                if (value.isBlank()) "Search fallback disabled." else JackettStatus.READY.message
        } catch (_: Exception) {
            status = "Couldn’t save Jackett settings. Check permissions and retry."
        }
    }

    fun setup(install: Boolean = false, manual: Boolean = false) {
        if (working) return
        working = true
        scope.launch {
            try {
                if (install) {
                    status =
                        "Finish the Windows installer. Choose the Windows service for automatic startup."
                    try {
                        withContext(Dispatchers.IO) { installJackett() }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        manualInstaller = true
                        status =
                            "WinGet couldn’t confirm installation. Use the official installer or try an existing Jackett."
                        return@launch
                    }
                }
                status =
                    if (manual) "Checking TamilMV search…" else "Setting up TamilMV in Jackett…"
                val candidate =
                    if (manual) key
                    else
                        withContext(Dispatchers.IO) {
                            if (install) {
                                repeat(10) {
                                    try {
                                        return@withContext configureJackett()
                                    } catch (_: java.net.ConnectException) {
                                        delay(1000)
                                    }
                                }
                            }
                            configureJackett()
                        }
                val result = withContext(Dispatchers.IO) { Jackett(candidate).check() }
                if (result == JackettStatus.READY) persist(candidate) else status = result.message
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                status =
                    when {
                        e is java.net.ConnectException -> JackettStatus.OFFLINE.message
                        e is Status && e.status in listOf(401, 403) ->
                            "Sign in on the dashboard, add TamilMV and paste the API key below."
                        else -> "Automatic setup failed. Check TamilMV in the dashboard and retry."
                    }
            } finally {
                working = false
            }
        }
    }

    HorizontalDivider()
    Text("Jackett search fallback · ${if (saved.isEmpty()) "Off" else "On"}")
    if (!expanded) {
        TextButton({ expanded = true }) { Text("Manage Jackett") }
        return
    }
    Text(
        "Recommended if direct search fails. Setup adds TamilMV if needed and tests search on this PC."
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (saved.isEmpty()) {
            Button({ setup(install = true) }, enabled = !working) { Text("Install Jackett") }
        }
        Button({ setup() }, enabled = !working) { Text("Set up TamilMV") }
        TextButton(
            {
                key = saved
                status = ""
                expanded = false
            },
            enabled = !working,
        ) {
            Text(if (saved.isEmpty()) "Skip" else "Done")
        }
    }
    if (working) LinearProgressIndicator()
    if (status.isNotEmpty()) Text(status)
    if (manualInstaller) {
        TextButton({ open("https://github.com/Jackett/Jackett/releases/latest") }) {
            Text("Official Windows installer")
        }
    }
    TextButton({ open("http://127.0.0.1:9117/") }) { Text("Open Jackett dashboard") }
    OutlinedTextField(
        key,
        {
            key = it.trim()
            status = ""
        },
        enabled = !working,
        singleLine = true,
        label = { Text("Manual setup · Jackett API key") },
        visualTransformation = PasswordVisualTransformation(),
    )
    Row {
        TextButton({ setup(manual = true) }, enabled = key.isNotBlank() && !working) {
            Text(if (key == saved) "Test Jackett" else "Test and save key")
        }
        if (saved.isNotEmpty()) {
            TextButton({ persist("") }, enabled = !working) { Text("Disable fallback") }
        }
    }
}
