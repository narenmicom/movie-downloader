package house.movies.setup

import android.net.nsd.*
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.viewmodel.compose.viewModel
import house.movies.*
import house.movies.downloads.DownloadsModel
import kotlinx.coroutines.*

@Composable
fun Setup(
    vm: Movies,
    tv: Boolean,
    model: SetupModel = viewModel(),
    downloads: DownloadsModel = viewModel(),
) {
    FeatureMessage(model)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val library by model.library.collectAsState()
    val permission =
        rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) {}
    var prefer by rememberSaveable { mutableStateOf(false) }
    var companion by rememberSaveable { mutableStateOf(true) }
    var address by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("9443") }
    var user by rememberSaveable { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    val url = "https://$address:$port"
    var cert by remember(url, companion) { mutableStateOf("") }
    var scan by remember { mutableIntStateOf(1) }
    val visit = rememberSaveable { uid() }
    val pairing by model.state.collectAsState()
    LaunchedEffect(pairing, visit) {
        val connection = pairing.connection ?: return@LaunchedEffect
        if (pairing.visit != visit) return@LaunchedEffect
        val release = vm.pending
        if (
            Build.VERSION.SDK_INT >= 33 &&
                library.pcs.size <= 1 &&
                (library.completed || library.failures)
        )
            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        if (release != null) downloads.enqueue(connection.pc, release)
        if (connection.needsFolder) vm.go("PC library", connection.pc.id)
        else vm.go(if (release == null) "Home" else "Details")
    }
    val found = remember { mutableStateMapOf<String, String>() }
    DisposableEffect(scan) {
        val nsd = context.getSystemService(NsdManager::class.java)
        val listener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(t: String) {}

                override fun onDiscoveryStopped(t: String) {}

                override fun onStartDiscoveryFailed(t: String, e: Int) {}

                override fun onStopDiscoveryFailed(t: String, e: Int) {}

                override fun onServiceLost(s: NsdServiceInfo) {
                    found.remove(s.serviceName)
                }

                override fun onServiceFound(s: NsdServiceInfo) {
                    nsd.resolveService(
                        s,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(
                                serviceInfo: NsdServiceInfo,
                                errorCode: Int,
                            ) {}

                            override fun onServiceResolved(info: NsdServiceInfo) {
                                info.host?.hostAddress?.let { found[info.serviceName] = it }
                            }
                        },
                    )
                }
            }
        runCatching {
            nsd.discoverServices("_familymovies._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        }
        onDispose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }
    Note("Connect both devices to the same home network. Wake the PC and open the companion.")
    Strip {
        Pill("Windows PC", companion) {
            companion = true
            cert = ""
            secret = ""
            port = "9443"
        }
        Pill("Manual qBittorrent", !companion) {
            companion = false
            cert = ""
            secret = ""
            port = "8080"
        }
    }
    if (companion) {
        found.forEach { (name, ip) ->
            Pill(name) {
                address = ip
                cert = ""
                secret = ""
            }
        }
        if (found.isEmpty()) Note("No computers found yet. You can enter the PC address below.")
        Pill("Search again") {
            found.clear()
            scan++
        }
    } else Note("Use a trusted HTTPS Web UI. Family sync requires the companion.")
    OutlinedTextField(
        address,
        {
            address = it.trim().removePrefix("https://")
            cert = ""
        },
        singleLine = true,
        label = { Text("Host or IP address") },
    )
    OutlinedTextField(
        port,
        {
            port = it
            cert = ""
        },
        singleLine = true,
        label = { Text("HTTPS port") },
    )
    if (companion && cert.isEmpty())
        Pill("Check PC identity", true) {
            scope.launch { model.attempt { cert = model.fingerprint(url) } }
        }
    else {
        if (companion) {
            Text("Compare with the PC before pairing. Stop if any group differs.")
            Text(cert.chunked(4).joinToString(" "), color = mint)
        } else
            OutlinedTextField(user, { user = it }, singleLine = true, label = { Text("Username") })
        OutlinedTextField(
            secret,
            { secret = it },
            singleLine = true,
            label = { Text(if (companion) "Six-digit PIN" else "Password") },
            visualTransformation = PasswordVisualTransformation(),
        )
        if (library.destination != null) {
            Pill(
                if (prefer) "✓ Use for future downloads"
                else "Keep ${library.destination?.name} as preferred",
                prefer,
            ) {
                prefer = !prefer
            }
        }
        if (!pairing.busy)
            Pill(if (companion) "Fingerprint matches · Pair" else "Test and connect", true) {
                model.connect(
                    visit,
                    url,
                    cert,
                    user,
                    secret,
                    if (tv) "Android TV" else Build.MODEL,
                    prefer = prefer || vm.pending != null,
                )
            }
    }
    Pill(if (vm.pending == null) "Browse movies first" else "Cancel") { vm.back() }
}
