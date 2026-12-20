package house.movies

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.net.*
import java.time.Instant
import javax.jmdns.*
import javax.swing.JFileChooser
import kotlinx.coroutines.*
import kotlinx.serialization.*

@Serializable
data class Config(
    val user: String = "",
    val password: String = "",
    val port: String = "8080",
    val folder: String = "",
    val key: String = "",
)

fun startup(enable: Boolean) {
    val exe = System.getProperty("jpackage.app-path") ?: error("Requires MSI")
    val key = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    val args =
        if (enable) listOf("add", key, "/v", "FamilyMovies", "/d", "\"$exe\" --tray", "/f")
        else listOf("delete", key, "/v", "FamilyMovies", "/f")
    check(ProcessBuilder(listOf("reg.exe") + args).start().waitFor() == 0)
}

internal fun privateAddress(addresses: List<InetAddress>) =
    addresses.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }

fun launchQbit() {
    val exe = File(System.getenv("ProgramFiles"), "qBittorrent/qbittorrent.exe")
    if (
        exe.exists() &&
            ProcessHandle.allProcesses().noneMatch {
                it.info().command().orElse("").endsWith("qbittorrent.exe", true)
            }
    )
        ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-NonInteractive",
                "-Command",
                "Start-Process -WindowStyle Minimized -FilePath \$env:FM_QBIT",
            )
            .apply { environment()["FM_QBIT"] = exe.path }
            .start()
}

fun main(args: Array<String>) {
    val windows = System.getProperty("os.name").startsWith("Windows")
    val home =
        File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "FamilyMovies")
            .apply { mkdirs() }
    val lock =
        java.io.RandomAccessFile(home.resolve("running.lock"), "rw").channel.tryLock() ?: return
    val store = Store(home)
    val config = home.resolve("settings.bin")
    fun saveConfig(next: Config) {
        val temp = home.resolve("new-settings.bin")
        temp.writeBytes(Crypt32Util.cryptProtectData(json.encodeToString(next).toByteArray()))
        java.nio.file.Files.move(
            temp.toPath(),
            config.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE,
        )
    }
    val initial =
        runCatching {
                json.decodeFromString<Config>(
                    Crypt32Util.cryptUnprotectData(config.readBytes()).decodeToString()
                )
            }
            .getOrNull()
    application {
        val scope = rememberCoroutineScope()
        var show by remember { mutableStateOf("--tray" !in args || initial == null) }
        var c by remember { mutableStateOf(initial ?: Config()) }
        var status by remember {
            mutableStateOf(
                "Enable Web UI in qBittorrent 5 → Options → Web UI. Use loopback (127.0.0.1)."
            )
        }
        var update by remember { mutableStateOf<Upgrade?>(null) }
        LaunchedEffect(windows) {
            while (windows) {
                update =
                    withContext(Dispatchers.IO) {
                        runCatching { checkUpgrade("windows", "1.0.0") }.getOrNull()
                    }
                if (update != null) show = true
                delay(86400000)
            }
        }
        var checking by remember { mutableStateOf(false) }
        var jackettStatus by remember { mutableStateOf("") }
        var pin by remember { mutableStateOf("") }
        var cert by remember { mutableStateOf("") }
        var running by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var start by remember { mutableStateOf(store.read("startup") == "yes") }
        var devices by remember { mutableStateOf(store.roster()) }
        var backups by remember { mutableStateOf(store.backups()) }
        var restore by remember { mutableStateOf<File?>(null) }
        var warning by remember { mutableStateOf("") }
        fun toggle() {
            runCatching {
                    startup(!start)
                    start = !start
                    store.put("startup", if (start) "yes" else "no")
                }
                .onFailure { warning = "Sign-in startup requires the installed Windows app." }
        }
        var movies by remember { mutableStateOf<MovieLibrary?>(null) }
        fun connect() {
            if (busy || running) return
            busy = true
            val values = c
            scope.launch {
                runCatching {
                        withContext(Dispatchers.IO) {
                            require(windows)
                            val library = MovieLibrary(values.folder, movieFolders()) { folder ->
                                val updated = values.copy(folder = folder)
                                saveConfig(updated)
                                c = updated
                            }
                            val q =
                                Qbit(
                                    "http://127.0.0.1:${values.port.toInt()}",
                                    values.user,
                                    values.password,
                                    libraryFolder = library::root,
                                )
                            q.login()
                            q.snapshot()
                            val adapter =
                                NetworkInterface.getNetworkInterfaces()
                                    .toList()
                                    .first {
                                        it.isUp &&
                                            !it.isLoopback &&
                                            privateAddress(it.inetAddresses.toList()) != null
                                    }
                                    .name
                            fun address() =
                                NetworkInterface.getByName(adapter)
                                    ?.takeIf { it.isUp }
                                    ?.let { privateAddress(it.inetAddresses.toList()) }
                            saveConfig(values)
                            val server = Server(store, q, values.key, library)
                            var ip = requireNotNull(address())
                            var engine = server.start(ip.hostAddress, 9443)
                            cert = server.cert
                            movies = library
                            running = true
                            scope.launch(Dispatchers.IO) {
                                // Keep the chosen adapter. Never fall back to a wildcard listener
                                // or another network.
                                while (isActive) {
                                    status =
                                        "Connected  •  https://${ip.hostAddress}:9443"
                                    var dns: JmDNS? = null
                                    try {
                                        runCatching {
                                                val service = JmDNS.create(ip)
                                                dns = service
                                                service.registerService(
                                                    ServiceInfo.create(
                                                        "_familymovies._tcp.local.",
                                                        InetAddress.getLocalHost().hostName,
                                                        9443,
                                                        "api=1",
                                                    )
                                                )
                                            }
                                            .onFailure {
                                                warning =
                                                    "Discovery unavailable. Enter the address manually."
                                            }
                                        do {
                                            delay(10000)
                                        } while (runCatching { address() }.getOrNull() == ip)
                                    } finally {
                                        runCatching { dns?.close() }
                                        engine.stop(250, 1500)
                                    }
                                    status = "Waiting for the home network…"
                                    while (isActive) {
                                        val next = runCatching { address() }.getOrNull()
                                        if (next != null) {
                                            val rebound =
                                                runCatching { server.start(next.hostAddress, 9443) }
                                                    .getOrNull()
                                            if (rebound != null) {
                                                engine = rebound
                                                ip = next
                                                break
                                            }
                                        }
                                        delay(10000)
                                    }
                                }
                            }
                        }
                        if (store.read("startup") == null) toggle()
                    }
                    .onFailure {
                        status =
                            "Check qBittorrent, login, folder and private network. Port 9443 must be available."
                        show = true
                    }
                busy = false
            }
        }
        LaunchedEffect(Unit) {
            if (windows && initial != null && "--setup" !in args)
                withContext(Dispatchers.IO) {
                    runCatching { launchQbit() }
                    delay(3500)
                }
            if (initial != null && "--setup" !in args) connect()
            while (true) {
                withContext(Dispatchers.IO) {
                    runCatching { store.backup() }
                        .onFailure { warning = "Backup failed. Check disk space." }
                    backups = store.backups()
                    devices = store.roster()
                    if (!store.valid()) pin = ""
                }
                delay(2000)
            }
        }
        if (isTraySupported)
            Tray(
                ColorPainter(Color(0xff21b59c)),
                tooltip = "Family Movies",
                onAction = { show = true },
                menu = {
                    Item("Open companion", onClick = { show = true })
                    Item(
                        "Pair a device",
                        enabled = running,
                        onClick = {
                            pin = store.issue()
                            show = true
                        },
                    )
                    Item("Manage paired devices", onClick = { show = true })
                    CheckboxItem("Start at sign-in", start, onCheckedChange = { toggle() })
                    Item(
                        "Exit companion",
                        onClick = {
                            lock.release()
                            exitApplication()
                        },
                    )
                },
            )
        if (show)
            Window(
                onCloseRequest = { if (isTraySupported) show = false else exitApplication() },
                title = "Family Movies",
            ) {
                MaterialTheme(
                    colorScheme =
                        darkColorScheme(primary = Color(0xff73e3c4), surface = Color(0xff101722))
                ) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.verticalScroll(rememberScrollState()).padding(32.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                if (running) "Pair a device" else "Connect this PC",
                                style = MaterialTheme.typography.headlineLarge,
                            )
                            update?.let { release ->
                                Text("Companion ${release.version} is available")
                                Row {
                                    Button({
                                        update = null
                                        scope.launch {
                                            runCatching {
                                                    val installer =
                                                        withContext(Dispatchers.IO) {
                                                            release.installFile(
                                                                home.resolve("updates")
                                                            )
                                                        }
                                                    java.awt.Desktop.getDesktop().open(installer)
                                                }
                                                .onFailure {
                                                    warning =
                                                        "Could not download or verify this installer."
                                                }
                                        }
                                    }) {
                                        Text("Download, verify and open installer")
                                    }
                                    TextButton({ update = null }) { Text("Later") }
                                }
                            }
                            Text(status)
                            if (running && c.key.isNotBlank())
                                Text("Jackett · TamilMV fallback configured")
                            if (warning.isNotEmpty())
                                Text(warning, color = MaterialTheme.colorScheme.error)
                            if (!running) {
                                Text(
                                    "Automatic setup · First run qBittorrent once, then exit it. This backs up an unconfigured profile and enables a loopback-only Web UI. Existing Web UI settings require manual setup."
                                )
                                Button(
                                    {
                                        busy = true
                                        scope.launch {
                                            runCatching {
                                                    val fresh =
                                                        withContext(Dispatchers.IO) { autoSetup() }
                                                    c = fresh.copy(folder = c.folder, key = c.key)
                                                    saveConfig(c)
                                                    launchQbit()
                                                    delay(4000)
                                                    busy = false
                                                    connect()
                                                }
                                                .onFailure {
                                                    busy = false
                                                    warning =
                                                        "Check installation and exit qBittorrent. If Web UI already exists, use manual setup."
                                                }
                                        }
                                    },
                                    enabled = windows && !busy,
                                ) {
                                    Text("Allow automatic setup")
                                }
                                Text("Manual setup")
                                OutlinedTextField(
                                    c.port,
                                    { c = c.copy(port = it) },
                                    label = { Text("Web UI port") },
                                )
                                OutlinedTextField(
                                    c.user,
                                    { c = c.copy(user = it) },
                                    label = { Text("Username") },
                                )
                                OutlinedTextField(
                                    c.password,
                                    { c = c.copy(password = it) },
                                    label = { Text("Password") },
                                    visualTransformation = PasswordVisualTransformation(),
                                )
                                if (c.folder.isNotEmpty()) Text(c.folder)
                                else Button({
                                    val fc =
                                        JFileChooser().apply {
                                            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                                        }
                                    if (fc.showOpenDialog(null) == JFileChooser.APPROVE_OPTION &&
                                        validFolder(fc.selectedFile))
                                        c = c.copy(folder = fc.selectedFile.path)
                                }) {
                                    Text("Choose family folder")
                                }
                                Text(
                                    "Optional search fallback · Configure TamilMV in local Jackett on port 9117"
                                )
                                TextButton({
                                    java.awt.Desktop.getDesktop()
                                        .browse(URI("https://github.com/Jackett/Jackett/releases"))
                                }) {
                                    Text("Get Jackett")
                                }
                                OutlinedTextField(
                                    c.key,
                                    {
                                        c = c.copy(key = it.trim())
                                        jackettStatus = ""
                                    },
                                    label = { Text("Jackett API key") },
                                    visualTransformation = PasswordVisualTransformation(),
                                )
                                Button({ connect() }, enabled = windows && !busy) {
                                    Text(if (busy) "Checking…" else "Test and connect")
                                }
                            } else {
                                Text("Verify this fingerprint before entering your PIN")
                                Text(
                                    cert.chunked(4).joinToString(" "),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    pin.chunked(3).joinToString(" "),
                                    style = MaterialTheme.typography.displayMedium,
                                )
                                Button({ pin = store.issue() }) { Text("New PIN · 2 minutes") }
                                Text("Paired devices", style = MaterialTheme.typography.titleLarge)
                                devices
                                    .filterValues { !it.revoked }
                                    .forEach { (id, d) ->
                                        var name by remember(id) { mutableStateOf(d.name) }
                                        Row {
                                            OutlinedTextField(
                                                name,
                                                { name = it },
                                                singleLine = true,
                                            )
                                            TextButton({ store.manage(id, name) }) {
                                                Text("Rename")
                                            }
                                            TextButton({ store.manage(id) }) { Text("Revoke") }
                                        }
                                        Text(
                                            if (System.currentTimeMillis() - d.last < 60000)
                                                "Online"
                                            else "Last seen ${Instant.ofEpochMilli(d.last)}"
                                        )
                                    }
                                val currentFolder = c.folder
                                Text(currentFolder.ifEmpty { "Choose a folder here or in PC library on Android." })
                                TextButton({
                                    val chooser =
                                        JFileChooser().apply {
                                            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                                        }
                                    if (
                                        chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION
                                    ) {
                                        runCatching {
                                            checkNotNull(movies).set(currentFolder, chooser.selectedFile)
                                        }.onFailure {
                                            warning = "Folder changed or unavailable. Check the current folder."
                                        }
                                    }
                                }) {
                                    Text(if (currentFolder.isEmpty()) "Choose family folder" else "Change folder for future downloads")
                                }
                                TextButton({
                                    show = true
                                    warning =
                                        "Exit, then start the companion with --setup to edit connection settings."
                                }) {
                                    Text("Connection help")
                                }
                            }
                            Row {
                                TextButton({
                                    runCatching {
                                            java.awt.Desktop.getDesktop()
                                                .browse(URI("http://127.0.0.1:9117/"))
                                        }
                                        .onFailure {
                                            jackettStatus =
                                                "Open Jackett at 127.0.0.1 on port 9117."
                                        }
                                }) {
                                    Text("Open Jackett dashboard")
                                }
                                TextButton(
                                    {
                                        val key = c.key
                                        checking = true
                                        scope.launch {
                                            val result =
                                                withContext(Dispatchers.IO) { Jackett(key).check() }
                                            if (c.key == key) jackettStatus = result
                                            checking = false
                                        }
                                    },
                                    enabled = c.key.isNotBlank() && !checking,
                                ) {
                                    Text(if (checking) "Checking…" else "Test Jackett")
                                }
                            }
                            if (jackettStatus.isNotBlank()) Text(jackettStatus)
                            Text("Daily backups · Watchlist and preference recovery")
                            backups.forEach { f -> TextButton({ restore = f }) { Text(f.name) } }
                            restore?.let { f ->
                                AlertDialog(
                                    { restore = null },
                                    title = { Text("Restore ${f.name}?") },
                                    text = {
                                        Text(
                                            "Newer shared edits may be lost. Access and downloads stay unchanged."
                                        )
                                    },
                                    confirmButton = {
                                        Button({
                                            runCatching { store.restore(f) }
                                                .onFailure { warning = "Invalid backup" }
                                            restore = null
                                        }) {
                                            Text("Restore")
                                        }
                                    },
                                    dismissButton = {
                                        TextButton({ restore = null }) { Text("Cancel") }
                                    },
                                )
                            }
                        }
                    }
                }
            }
    }
}
