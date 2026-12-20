package house.movies

import android.app.Application
import android.content.Intent
import android.net.nsd.*
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.FileProvider
import androidx.lifecycle.*
import coil.compose.AsyncImage
import java.util.Date
import kotlinx.coroutines.*
import kotlinx.serialization.*

class Phone : MoviesActivity()

class Television : MoviesActivity()

open class MoviesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val vm by viewModels<Movies>()
        schedule(this, true)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    vm.repo.poll()
                    delay(6000)
                }
            }
        }
        setContent {
            MaterialTheme(
                colorScheme =
                    darkColorScheme(
                        background = Color(0xff101722),
                        surface = Color(0xff192435),
                        primary = mint,
                        onPrimary = Color(0xff072c25),
                        secondaryContainer = Color(0xff293b52),
                    )
            ) {
                Surface(color = MaterialTheme.colorScheme.background, contentColor = Color.White) {
                    CompositionLocalProvider(LocalTv provides (this@MoviesActivity is Television)) {
                        App(vm, LocalTv.current)
                    }
                }
            }
        }
    }
}

class Movies(app: Application) : AndroidViewModel(app) {
    val repo = Repository.of(app)
    var upgrade by mutableStateOf<Upgrade?>(null)

    init {
        viewModelScope.launch {
            while (isActive) {
                upgrade =
                    withContext(Dispatchers.IO) {
                        runCatching { checkUpgrade("android", "0.1.2") }.getOrNull()
                    }
                delay(86400000)
            }
        }
    }

    var libraryPc by mutableStateOf("")
    var screen by mutableStateOf("")
    var previous by mutableStateOf("Home")
    var query by mutableStateOf("")
    var submitted by mutableStateOf("")
    var lastHome = 0L
    var home by mutableStateOf<Page?>(null)
    var localMovies by mutableStateOf<List<MovieFile>>(emptyList())
    var localStatus by mutableStateOf("")
    var results by mutableStateOf<Page?>(null)
    var details by mutableStateOf<Page?>(null)
    var movie by mutableStateOf<Movie?>(null)
    var chosen by mutableStateOf<Release?>(null)
    var pending by mutableStateOf<Release?>(null)
    var message by mutableStateOf("")
    var loading by mutableStateOf(false)
    var page by mutableIntStateOf(1)
    var searchJob: Job? = null
    var filters by mutableStateOf(mapOf<String, String>())
    var list by mutableStateOf(false)
    var more by mutableStateOf(false)
    var sort by mutableStateOf("Smart")
    var language by mutableStateOf("All")

    init {
        viewModelScope.launch { go(if (repo.change { it }.first) "Setup" else "Home") }
    }

    fun work(block: suspend () -> Unit) =
        viewModelScope.launch {
            message = ""
            try {
                block()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                message =
                    when ((e as? Status)?.status) {
                        401,
                        403 -> "Access denied. Check credentials or pair again."
                        else ->
                            "Could not confirm. Check the connection and refresh before trying again."
                    }
            }
        }

    fun change(block: (Library) -> Library) {
        work { repo.change(block) }
    }

    fun go(to: String, pc: String = "") {
        libraryPc = pc
        searchJob?.cancel()
        message = ""
        screen = to
        loading = false
        if (
            to == "Home" &&
                (home == null ||
                    home?.stale != null ||
                    System.currentTimeMillis() - lastHome > 600000)
        )
            fetch()
        if (to == "Search" && submitted.isNotEmpty()) {
            if (results == null) fetch()
            else searchJob = viewModelScope.launch { checkLibrary() }
        }
    }

    fun back() {
        if (screen == "Setup") {
            change { it.copy(first = false) }
            val target = if (pending != null) "Details" else "Home"
            pending = null
            go(target)
        } else if (screen == "Details") go(previous) else go("Home")
    }

    fun open(m: Movie, versions: List<Release> = emptyList(), pick: Release? = null) {
        previous = screen
        movie = m
        chosen = pick
        details = null
        go("Details")
        if (versions.isEmpty()) fetch() else show(Page(listOf(m), versions))
    }

    private fun show(data: Page) {
        details = data
        val prefs = repo.state.value.prefs
        if (chosen == null && prefs["Selection"] == "Automatic")
            chosen = data.releases.filter { it.matches(prefs) }.maxByOrNull { it.rank(prefs) }
    }

    private suspend fun checkLibrary() {
        localMovies = emptyList()
        val pc = repo.state.value.destination
        if (pc == null) {
            localStatus = "Connect a PC to check for existing copies."
            return
        }
        if (pc.cert.isEmpty()) {
            localStatus = "PC library unavailable on a direct connection."
            return
        }
        localStatus = "Checking ${pc.name}…"
        val library = runCatching { repo.pcLibrary(pc) }.getOrNull()
        currentCoroutineContext().ensureActive()
        localMovies = library?.matches(submitted).orEmpty()
        localStatus = when {
            library == null -> "Library unavailable on ${pc.name}."
            library.folder.isEmpty() -> "Choose a folder in PC library to check for existing copies."
            localMovies.isEmpty() -> "No matching files on ${pc.name}."
            else -> "On ${pc.name}"
        }
    }

    fun fetch() {
        searchJob?.cancel()
        val target = screen
        searchJob =
            viewModelScope.launch {
                if (target == "Search") checkLibrary()
                var wait = 15000L
                while (isActive) {
                    loading = true
                    message = ""
                    val lookup = runCatching {
                        if (target == "Details") {
                            val selected = requireNotNull(movie)
                            val topics =
                                (listOf(selected) +
                                        when (previous) {
                                            "Home" -> home?.movies.orEmpty()
                                            "Search" -> results?.movies.orEmpty()
                                            else -> emptyList()
                                        })
                                    .filter { it.key == selected.key }
                                    .distinctBy { it.id }
                            val versions = mutableListOf<Release>()
                            var latest: Page? = null
                            var failure: VersionLookupError? = null
                            for (topic in topics) {
                                ensureActive()
                                val page =
                                    try {
                                        repo.browse("", topic)
                                    } catch (e: VersionLookupError) {
                                        failure = failure ?: e
                                        continue
                                    }
                                versions.addAll(page.releases)
                                latest =
                                    Page(
                                        topics,
                                        versions.distinctBy { it.hash },
                                        listOfNotNull(latest?.stale, page.stale).minOrNull(),
                                    )
                                show(latest)
                            }
                            latest
                                ?: throw (failure
                                    ?: VersionLookupError("No versions available for this movie."))
                        } else if (target == "Home") repo.browse("")
                        else repo.browse(submitted, page = page)
                    }
                    val data = lookup.getOrNull()
                    ensureActive()
                    loading = false
                    if (data == null)
                        message =
                            if (target == "Details")
                                (lookup.exceptionOrNull() as? VersionLookupError)?.message
                                    ?: "Couldn’t load versions for this movie. Retry."
                            else "Search unavailable"
                    else {
                        when (target) {
                            "Home" -> {
                                home = data
                                lastHome = System.currentTimeMillis()
                            }
                            "Details" -> show(data)
                            else -> results = data
                        }
                        if (data.stale == null) break
                    }
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(300000)
                }
            }
    }

    fun enqueue(r: Release) {
        val d = repo.state.value.destination
        if (d == null) {
            pending = r
            go("Setup")
            return
        }
        work {
            repo.change { s ->
                if (s.queue.any { it.pc == d.id && it.release.hash == r.hash }) s
                else s.copy(queue = s.queue + Ticket(uid(), d.id, r))
            }
            schedule(getApplication(), false)
            repo.poll()
        }
    }
}

val LocalTv = staticCompositionLocalOf { false }
val mint = Color(0xff79e2c6)
val muted = Color(0xffafc1d7)

@Composable
fun Pill(
    label: String,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    click: () -> Unit,
) {
    if (LocalTv.current) {
        androidx.tv.material3.Button(
            onClick = click,
            modifier = modifier,
            colors =
                androidx.tv.material3.ButtonDefaults.colors(
                    containerColor = if (selected) mint else Color(0xff253449),
                    contentColor = if (selected) Color(0xff062e27) else Color.White,
                    focusedContainerColor = Color.White,
                    focusedContentColor = Color(0xff101722),
                ),
        ) {
            androidx.tv.material3.Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    var focus by remember { mutableStateOf(false) }
    Button(
        click,
        modifier
            .onFocusChanged { focus = it.isFocused }
            .border(
                if (focus) 3.dp else 0.dp,
                if (focus) Color.White else Color.Transparent,
                RoundedCornerShape(16.dp),
            ),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(12.dp, 9.dp),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = if (selected) mint else Color(0xff253449),
                contentColor = if (selected) Color(0xff062e27) else Color.White,
            ),
    ) {
        Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Strip(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
fun Heading(label: String) =
    Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)

@Composable
fun Note(label: String) = Text(label, color = muted, style = MaterialTheme.typography.bodyMedium)

@Composable
fun Cycle(label: String, current: String, options: List<String>, set: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Pill("$label · $current", current !in listOf("All", "Any")) { expanded = true }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { s ->
                DropdownMenuItem(
                    { Text(s) },
                    {
                        set(s)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
fun App(vm: Movies, tv: Boolean) {
    val s by vm.repo.state.collectAsState()
    val online by vm.repo.online.collectAsState()
    val errors by vm.repo.problems.collectAsState()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm.screen, s.pcs) {
        if (vm.screen in listOf("Details", "Downloads"))
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                s.pcs.filter { it.cert.isNotBlank() }.forEach { d -> launch { vm.repo.events(d) } }
            }
    }
    BackHandler(vm.screen != "Home") { vm.back() }
    vm.upgrade?.let { update ->
        AlertDialog(
            { vm.upgrade = null },
            title = { Text("Family Movies ${update.version} is available") },
            text = { Text("Download and verify the APK, then open the Android installer?") },
            confirmButton = {
                TextButton({
                    vm.upgrade = null
                    vm.work {
                        val context = vm.repo.context
                        val file =
                            withContext(Dispatchers.IO) {
                                update.installFile(context.cacheDir.resolve("updates"))
                            }
                        val uri = FileProvider.getUriForFile(context, "house.movies.updates", file)
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW)
                                .setDataAndType(uri, "application/vnd.android.package-archive")
                                .addFlags(
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                        Intent.FLAG_ACTIVITY_NEW_TASK
                                )
                        )
                    }
                }) {
                    Text("Download")
                }
            },
            dismissButton = { TextButton({ vm.upgrade = null }) { Text("Later") } },
        )
    }
    val tabs = listOf("Home", "Search", "Downloads", "PC library", "Settings")
    val destination = if (vm.screen == "PC library" && vm.libraryPc.isNotEmpty())
        s.pcs.find { it.id == vm.libraryPc } else s.destination
    @Composable
    fun Nav() {
        val homeFocus = remember { FocusRequester() }
        tabs.forEach { tab ->
            Pill(
                tab,
                vm.screen == tab,
                if (tab == "Home") Modifier.focusRequester(homeFocus) else Modifier,
            ) {
                vm.go(tab)
            }
        }
        LaunchedEffect(vm.screen) { if (tv && vm.screen == "Home") homeFocus.requestFocus() }
    }
    Row(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .padding(if (tv) 24.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        if (tv && vm.screen != "Setup")
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Nav() }
        Column(Modifier.weight(1f)) {
            val split = tv && vm.screen in listOf("Downloads", "Settings")
            key(vm.screen) {
                Column(
                    Modifier.weight(1f)
                        .fillMaxWidth()
                        .then(
                            if (split || vm.screen == "PC library") Modifier
                            else Modifier.verticalScroll(rememberScrollState())
                        )
                        .padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (vm.screen.isNotEmpty())
                        Text(
                            when (vm.screen) {
                                "Home" -> "Discover"
                                "Setup" -> "Choose a computer"
                                "Details" -> vm.movie?.name.orEmpty()
                                else -> vm.screen
                            },
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    destination?.let { d ->
                        Text(
                            "●  ${d.name}  ·  ${if(d.id in online)"Online" else errors[d.id] ?: "Connecting"}",
                            color = if (d.id in online) mint else muted,
                        )
                    }
                    if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (vm.message.isNotEmpty()) {
                        Text(vm.message, color = MaterialTheme.colorScheme.error)
                        if (vm.screen in listOf("Home", "Details", "Search"))
                            Pill("Retry") { vm.fetch() }
                    }
                    when (vm.screen) {
                        "Setup" -> Setup(vm, tv)
                        "Home" -> {
                            if (!tv) Pill("Search movies") { vm.go("Search") }
                            Strip {
                                (listOf("All") + languages).forEach { l ->
                                    Pill(l, vm.language == l) { vm.language = l }
                                }
                            }
                            Heading("Latest releases")
                            Cached(vm.home)
                            Shelf(
                                vm,
                                vm.home
                                    ?.movies
                                    .orEmpty()
                                    .filter {
                                        vm.language == "All" || it.title.contains(vm.language, true)
                                    }
                                    .distinctBy { it.key },
                                vm.home,
                            )
                            s.snapshots[s.preferred]
                                ?.items
                                ?.firstOrNull { it.group == "Active" }
                                ?.let {
                                    Pill("${it.name.take(28)} · ${(it.progress*100).toInt()}%") {
                                        vm.go("Downloads")
                                    }
                                }
                            listOf("Personal" to s.personal, "Family" to s.family).forEach {
                                (name, movies) ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Heading(name)
                                    Pill("View all ›") { vm.go(name) }
                                }
                                Shelf(vm, movies)
                            }
                        }
                        "Search" -> Search(vm, s)
                        "Family",
                        "Personal" ->
                            (if (vm.screen == "Family") s.family else s.personal).forEach { m ->
                                Pill(m.title) { vm.open(m) }
                            }
                        "Details" -> Details(vm, s)
                        "Downloads" -> Downloads(vm, s)
                        "PC library" -> key(destination) { LibraryScreen(vm, destination) }
                        "Settings" -> Settings(vm, s)
                    }
                }
            }
            if (!tv && vm.screen != "Setup")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    tabs.forEach { tab ->
                        TextButton(
                            { vm.go(tab) },
                            Modifier.weight(if (tab == "Downloads" || tab == "PC library") 1.3f else 1f),
                            contentPadding = PaddingValues(1.dp),
                        ) {
                            Text(
                                tab,
                                color = if (vm.screen == tab) mint else muted,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
        }
    }
}

@Composable
fun Cached(page: Page?) {
    page?.stale?.let { Note("Saved results · ${Date(it)}") }
}

@Composable
fun Shelf(vm: Movies, movies: List<Movie>, page: Page? = null) {
    if (movies.isEmpty()) Note(if (vm.loading) "Loading…" else "Nothing here yet")
    else
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(movies) { m ->
                var focus by remember { mutableStateOf(false) }
                val shape = RoundedCornerShape(16.dp)
                val colors = listOf(0xff274953, 0xff634245, 0xff45426d, 0xff705334)
                Column(
                    Modifier.width(148.dp)
                        .onFocusChanged { focus = it.isFocused }
                        .border(3.dp, if (focus) mint else Color.Transparent, shape)
                        .clickable {
                            vm.open(m, page?.releases.orEmpty().filter { it.movie.key == m.key })
                        }
                        .padding(5.dp)
                ) {
                    Box(
                        Modifier.fillMaxWidth()
                            .height(160.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(colors[m.id.hashCode().mod(4)]), Color(0xff182234))
                                ),
                                shape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            m.name.uppercase(),
                            Modifier.padding(10.dp),
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Black,
                        )
                        if (m.poster.startsWith("$SOURCE/"))
                            AsyncImage(
                                m.poster,
                                null,
                                Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                    }
                    Text(
                        m.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Bold,
                    )
                    Note(
                        listOf(
                                m.year,
                                languages.firstOrNull { m.title.contains(it, true) }.orEmpty(),
                            )
                            .filter(String::isNotEmpty)
                            .joinToString(" · ")
                    )
                }
            }
        }
}

@Composable
fun Setup(vm: Movies, tv: Boolean) {
    val library by vm.repo.state.collectAsState()
    val permission =
        rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) {}
    var prefer by remember { mutableStateOf(false) }
    var companion by remember { mutableStateOf(true) }
    var address by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("9443") }
    var user by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var cert by remember { mutableStateOf("") }
    var scan by remember { mutableIntStateOf(1) }
    var busy by remember { mutableStateOf(false) }
    val found = remember { mutableStateMapOf<String, String>() }
    DisposableEffect(scan) {
        val nsd = vm.repo.context.getSystemService(NsdManager::class.java)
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
    val url = "https://$address:$port"
    if (companion && cert.isEmpty())
        Pill("Check PC identity", true) {
            vm.work { cert = withContext(Dispatchers.IO) { inspect(url) } }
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
        if (!busy)
            Pill(if (companion) "Fingerprint matches · Pair" else "Test and connect", true) {
                busy = true
                vm.work {
                    try {
                        val connected =
                            vm.repo.connect(
                                url,
                                cert,
                                user,
                                secret,
                                if (tv) "Android TV" else Build.MODEL,
                                prefer = prefer || vm.pending != null,
                            )
                        if (
                            Build.VERSION.SDK_INT >= 33 &&
                                library.pcs.size <= 1 &&
                                (library.completed || library.failures)
                        )
                            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        val release = vm.pending
                        vm.pending = null
                        val needsFolder = connected.cert.isNotEmpty() &&
                            runCatching { vm.repo.needsFolder(connected) }.getOrDefault(false)
                        if (needsFolder) vm.go("PC library", connected.id)
                        else vm.go(if (release == null) "Home" else "Details")
                        if (release != null) vm.enqueue(release)
                    } finally {
                        busy = false
                    }
                }
            }
    }
    Pill(if (vm.pending == null) "Browse movies first" else "Cancel") { vm.back() }
}

val filterChoices =
    mapOf(
        "Language" to languages,
        "Quality" to listOf("480p", "720p", "1080p", "4k"),
        "Size" to listOf("1", "2", "3", "5", "8"),
        "Year" to (2027 downTo 1970).map(Int::toString),
        "Subtitles" to listOf("Required"),
        "Codec" to listOf("264", "265", "AV1"),
        "Release" to listOf("WEB", "BluRay", "HDTV", "DVD"),
    )

fun Release.visible(filters: Map<String, String>) =
    filters.all { (k, v) ->
        v == "All" ||
            when (k) {
                "Language" -> v in audio
                "Size" -> (size ?: Long.MAX_VALUE) <= v.toLong() * 1073741824
                "Quality" -> quality == v
                "Subtitles" -> subtitles
                "Year" -> movie.year == v
                else -> label.contains(v, true)
            }
    }

@Composable
fun Search(vm: Movies, s: Library) {
    OutlinedTextField(
        vm.query,
        { vm.query = it },
        label = { Text("Search movies") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Strip {
        Pill("Search", true) {
            vm.submitted = vm.query.trim()
            vm.page = 1
            vm.results = null
            vm.fetch()
        }
        Pill("Movies", !vm.list) { vm.list = false }
        Pill("Releases", vm.list) { vm.list = true }
    }
    Strip {
        filterChoices.entries.take(if (vm.more) 7 else 3).forEach { (k, values) ->
            Cycle(
                if (k == "Size") "Max GB" else k,
                vm.filters[k] ?: "All",
                listOf("All") + values,
            ) {
                vm.filters = vm.filters + (k to it)
            }
        }
    }
    Strip {
        Pill(if (vm.more) "Less" else "More filters") { vm.more = !vm.more }
        Cycle("Sort", vm.sort, listOf("Smart", "Best match", "Newest first", "Most seeders")) {
            vm.sort = it
        }
        Pill("Clear") { vm.filters = emptyMap() }
    }
    if (vm.localStatus.isNotEmpty()) {
        if (vm.localMovies.isEmpty()) Note(vm.localStatus) else Heading(vm.localStatus)
        vm.localMovies.forEach { file -> Column { FileDetails(file) } }
        if (!vm.localStatus.startsWith("Checking ")) Heading("Torrent results")
    }
    val data = vm.results ?: return
    Cached(data)
    var resolved by remember(data) { mutableStateOf(data.releases) }
    val needVersions = vm.list || vm.filters.values.any { it != "All" }
    var resolving by remember { mutableStateOf(false) }
    var missed by remember(data) { mutableIntStateOf(0) }
    LaunchedEffect(data, needVersions) {
        resolving = false
        if (needVersions && data.releases.isEmpty()) {
            resolving = true
            missed = 0
            for (m in data.movies) {
                ensureActive()
                if (resolved.none { it.movie.id == m.id }) {
                    runCatching { vm.repo.browse("", m).releases }
                        .onSuccess { resolved = (resolved + it).distinctBy { r -> r.hash } }
                        .onFailure { missed++ }
                    delay(350)
                }
            }
            resolving = false
        }
    }
    if (resolving) Note("Checking individual versions…")
    if (missed > 0) Note("$missed topics unavailable · try opening a movie directly")
    val rows =
        (if (needVersions || data.releases.isNotEmpty()) resolved
            else data.movies.map { Release(it, it.title, "") })
            .filter { it.visible(vm.filters) }
    val sorted =
        when (vm.sort) {
            "Newest first" -> rows
            "Most seeders" -> rows.sortedByDescending { it.seeds ?: -1 }
            else ->
                rows.sortedWith(
                    compareByDescending<Release> { it.movie.name.equals(vm.submitted, true) }
                        .thenByDescending { if (vm.sort == "Smart") it.rank(s.prefs) else 0 }
                        .thenByDescending { it.seeds ?: -1 }
                )
        }
    if (rows.isEmpty() && !resolving) Note("No matching results")
    if (vm.list)
        sorted.forEach { r ->
            Pill(r.label) { vm.open(r.movie, sorted.filter { it.movie.key == r.movie.key }, r) }
            Note(
                "${r.quality ?: "Quality unknown"} · ${r.audio.joinToString().ifEmpty { "Audio unknown" }} · ${bytes(r.size)} · ${r.seeds ?: "Unknown"} seeders"
            )
        }
    else
        sorted
            .groupBy { it.movie.key }
            .values
            .chunked(2)
            .forEach { groups ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.forEach { versions ->
                        val m = versions.first().movie
                        Column(Modifier.weight(1f)) {
                            Shelf(
                                vm,
                                listOf(m),
                                Page(listOf(m), versions.filter { it.magnet.isNotBlank() }),
                            )
                            if (needVersions) Note("${versions.size} versions")
                        }
                    }
                }
            }
    Strip {
        if (vm.page > 1)
            Pill("Previous") {
                vm.page--
                vm.results = null
                vm.fetch()
            }
        if (data.movies.size >= 25)
            Pill("Next page") {
                vm.page++
                vm.results = null
                vm.fetch()
            }
    }
}

@Composable
fun Details(vm: Movies, s: Library) {
    val m = vm.details?.releases?.firstOrNull()?.movie ?: vm.movie ?: return
    if (m.poster.startsWith("$SOURCE/")) AsyncImage(m.poster, m.name, Modifier.height(210.dp))
    Note(m.title)
    val personal = s.personal.any { it.key == m.key }
    val family = s.family.any { it.key == m.key }
    Strip {
        Pill(if (personal) "✓ Personal" else "+ Personal", personal) {
            vm.change {
                it.copy(
                    personal =
                        if (personal) it.personal.filterNot { p -> p.key == m.key }
                        else it.personal + m
                )
            }
        }
        Pill(if (family) "✓ Family" else "+ Family", family) {
            if (s.primary.isEmpty()) vm.message = "Pair a Windows PC for the family watchlist."
            else vm.change { it.edit("movie/${m.key}", if (family) "" else json.encodeToString(m)) }
        }
    }
    Cached(vm.details)
    val options = vm.details?.releases.orEmpty().sortedByDescending { it.rank(s.prefs) }
    val best = options.firstOrNull { it.matches(s.prefs) }
    Heading("Choose a version")
    options.forEach { r ->
        val picked = vm.chosen == r
        val rec = r == best && s.prefs["Selection"] == "Recommend"
        Pill(
            listOfNotNull(
                    if (rec) "Recommended" else null,
                    r.quality ?: "Quality unknown",
                    r.audio.joinToString().ifBlank { "Audio unknown" },
                    bytes(r.size),
                )
                .joinToString(" · "),
            picked,
        ) {
            vm.chosen = r
        }
        Note(r.label)
    }
    val r = vm.chosen ?: return
    val t = s.queue.find { it.pc == s.preferred && it.release.hash == r.hash }
    val active = s.snapshots[s.preferred]?.items?.find { it.hash == r.hash }
    when {
        t != null -> Pending(vm, t)
        active != null -> Live(vm, s.destination!!, active, false)
        else ->
            Pill("Download · ${bytes(r.size)} · ${s.destination?.name ?: "Choose PC"}", true) {
                vm.enqueue(r)
            }
    }
}

@Composable
private fun ActionButtons(content: @Composable () -> Unit) {
    if (LocalTv.current) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    else Strip { content() }
}

@Composable
fun Pending(vm: Movies, t: Ticket) {
    Text(t.release.movie.name)
    Note(t.reason.ifEmpty { "Waiting for PC" })
    fun update(replacement: Ticket?) =
        vm.work {
            vm.repo.replace(t, replacement)
            if (replacement != null) vm.repo.poll()
        }
    ActionButtons {
        if (t.reason.startsWith("Duplicate"))
            Pill("Keep both") { update(t.copy(confirmed = true, reason = "", next = 0)) }
        else if (t.reason.isNotEmpty())
            Pill("Retry") { update(t.copy(reason = "", attempts = 0, next = 0)) }
        Pill("Cancel") { update(null) }
    }
    if (t.reason.startsWith("Storage")) {
        Note("Waiting for space. Your selected version stays queued.")
        val smaller =
            vm.details
                ?.releases
                .orEmpty()
                .filter {
                    it.movie.key == t.release.movie.key &&
                        (it.size ?: Long.MAX_VALUE) < (t.release.size ?: 0)
                }
                .maxByOrNull { it.size ?: 0 }
        if (smaller != null)
            Pill("Switch to ${smaller.quality.orEmpty()} · ${bytes(smaller.size)}") {
                vm.chosen = smaller
                update(Ticket(uid(), t.pc, smaller))
            }
        else if (vm.screen == "Downloads") Pill("Compare versions") { vm.open(t.release.movie) }
    }
    if (t.reason.startsWith("Storage") || t.reason.startsWith("Choose a folder")) {
        Pill("Manage storage") { vm.go("PC library", t.pc) }
    }
}

@Composable
fun Live(vm: Movies, d: Destination, t: Transfer, files: Boolean) {
    var confirm by remember(t.generation) { mutableStateOf(false) }
    val online by vm.repo.online.collectAsState()
    Text(t.name, fontWeight = FontWeight.SemiBold)
    LinearProgressIndicator(progress = { t.progress.toFloat() }, modifier = Modifier.fillMaxWidth())
    Note(
        "${(t.progress*100).toInt()}%  ·  ${t.state}  ·  ${t.speed/1024} KB/s  ·  ${if(t.eta !in 0..8639999)"ETA unknown" else "${t.eta/60} min left"}"
    )
    fun act(cmd: String) {
        vm.work {
            vm.repo.action(d, t, cmd)
            vm.repo.poll()
        }
    }
    if (d.id !in online) Note("Waiting for PC · last known status")
    else
        ActionButtons {
            if (t.group == "Failed") Pill("Retry") { act("Resume") }
            else if (t.group != "Completed")
                Pill(if (t.paused) "Resume" else "Pause") {
                    act(if (t.paused) "Resume" else "Pause")
                }
            Pill("Cancel · keep files") { act("Cancel") }
            if (files) Pill("Delete files") { confirm = true }
        }
    if (confirm)
        AlertDialog(
            { confirm = false },
            title = { Text("Delete ${t.name}?") },
            text = {
                Text(
                    "This removes the movie from the shared computer for everyone. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton({
                    confirm = false
                    act("Delete")
                }) {
                    Text("Delete for everyone")
                }
            },
            dismissButton = { TextButton({ confirm = false }) { Text("Keep files") } },
        )
}

@Composable
private fun Storage(vm: Movies, d: Destination, snapshot: Snapshot?) {
    Note("Space available · ${bytes(snapshot?.free)}")
    if (d.cert.isNotEmpty()) Pill("Manage storage") { vm.go("PC library", d.id) }
}

@Composable
fun Downloads(vm: Movies, s: Library) {
    if (LocalTv.current && s.pcs.isNotEmpty()) {
        TvDownloads(vm, s)
        return
    }
    if (s.pcs.isEmpty()) Pill("Connect a computer") { vm.go("Setup") }
    Pill("Refresh") { vm.work { vm.repo.poll() } }
    s.pcs.forEach { d ->
        Heading(d.name)
        Storage(vm, d, s.snapshots[d.id])
        DownloadGroups(s, d, { Pending(vm, it) }, { Live(vm, d, it, true) })
    }
}

@Composable
private fun DownloadGroups(
    s: Library,
    d: Destination,
    pending: @Composable (Ticket) -> Unit,
    transfer: @Composable (Transfer) -> Unit,
) {
    val snapshot = s.snapshots[d.id]
    listOf("Active", "Queued", "Failed", "Completed").forEach { group ->
        var expanded by remember(d.id, group) { mutableStateOf(group != "Completed") }
        val local = s.queue.filter {
            it.pc == d.id && group == if (it.attempts > 0) "Failed" else "Queued"
        }
        val live = snapshot?.items.orEmpty().filter { it.group == group }
        Pill("${if(expanded)"−" else "+"} $group · ${local.size+live.size}") {
            expanded = !expanded
        }
        if (expanded) {
            local.forEach { key(it.id) { pending(it) } }
            live.forEach { key(it.hash, it.generation, it.added) { transfer(it) } }
        }
    }
}

@Composable
fun Settings(vm: Movies, s: Library) {
    if (LocalTv.current) {
        TvSettings(vm, s)
        return
    }
    Heading("Devices")
    DeviceSettings(vm, s)
    Heading("Download preferences")
    PreferenceSettings(vm, s)
    Heading("Notifications")
    NotificationSettings(vm, s)
    Heading("Storage")
    Pill("Manage storage") { vm.go("PC library") }
}

@Composable
private fun DeviceSettings(vm: Movies, s: Library) {
    var switch by remember { mutableStateOf<Destination?>(null) }
    val primary = s.migrated?.pc ?: s.primary
    s.migrated?.let { Note("Family host · ${it.url}") }
    s.pcs.forEach { d ->
        Pill(d.name + (if (d.id == primary) " · Family host" else ""), s.preferred == d.id) {
            vm.change { it.copy(preferred = d.id) }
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
                    vm.work {
                        vm.repo.migrate(d)
                        vm.repo.sync()
                    }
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
private fun PreferenceSettings(vm: Movies, s: Library) {
    choices.forEach { (key, options) ->
        Cycle(key, s.prefs.getValue(key), options) { value ->
            vm.change { old ->
                val updated = old.copy(prefs = old.prefs + (key to value))
                if (old.peers?.peer.isNullOrEmpty()) updated else updated.edit(key, value)
            }
        }
    }
    Pill("Automatic retry · ${if(s.automatic)"up to 3" else "off"}", s.automatic) {
        vm.change { it.copy(automatic = !it.automatic) }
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
                    Pill(cmd) { vm.work { vm.repo.sync(cmd, peers.invite) } }
                }
            }
        }
        if (peers.peer.isNotEmpty())
            Pill("Stop syncing with ${peers.devices[peers.peer]}") {
                vm.work { vm.repo.sync("Disconnect") }
            }
        peers.devices
            .filterKeys { it != peers.peer }
            .forEach { (id, name) ->
                Text(name)
                ActionButtons {
                    listOf("Copy once", "Keep in sync").forEach { cmd ->
                        Pill(cmd) {
                            vm.work {
                                vm.repo.sync(cmd, id)
                                vm.message = "Invitation sent"
                            }
                        }
                    }
                }
            }
    }
}

@Composable
private fun NotificationSettings(vm: Movies, s: Library) {
    val permission =
        rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) {}
    if (Build.VERSION.SDK_INT >= 33)
        Pill("Allow notifications") {
            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    Pill("Completed · ${if(s.completed)"on" else "off"}", s.completed) {
        vm.change { it.copy(completed = !it.completed) }
    }
    Pill("Failures · ${if(s.failures)"on" else "off"}", s.failures) {
        vm.change { it.copy(failures = !it.failures) }
    }
}

private class PaneFocus {
    val controls = FocusRequester()
    var choice by mutableStateOf(FocusRequester.Default)
}

@Composable
private fun TvPanes(
    menuWeight: Float,
    selection: Any,
    menu: @Composable (PaneFocus) -> Unit,
    panel: @Composable () -> Unit,
) {
    val focus = remember { PaneFocus() }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(
            Modifier.weight(menuWeight)
                .focusGroup()
                .verticalScroll(rememberScrollState())
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            menu(focus)
        }
        key(selection) {
            Column(
                Modifier.weight(1f)
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                    .onPreviewKeyEvent {
                        if (it.key == Key.DirectionLeft && it.type == KeyEventType.KeyDown &&
                            focus.choice != FocusRequester.Default
                        ) {
                            focus.choice.requestFocus()
                            true
                        } else false
                    }
                    .focusRequester(focus.controls)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                panel()
            }
        }
    }
}

@Composable
private fun TvChoice(
    title: String,
    selected: Boolean,
    focus: PaneFocus,
    select: () -> Unit,
) {
    val row = remember { FocusRequester() }
    DisposableEffect(row) {
        onDispose { if (focus.choice == row) focus.choice = FocusRequester.Default }
    }
    Pill(
        title,
        selected,
        Modifier.fillMaxWidth()
            .focusRequester(row)
            .focusProperties { right = focus.controls }
            .onFocusChanged {
                if (it.isFocused) {
                    focus.choice = row
                    select()
                }
            },
    ) {
        select()
        focus.controls.requestFocus()
    }
}

@Composable
private fun TvSettings(vm: Movies, s: Library) {
    var category by remember { mutableStateOf("Devices") }
    TvPanes(0.55f, category, { controls ->
        listOf("Devices", "Preferences", "Notifications", "Storage").forEach { name ->
            TvChoice(name, category == name, controls) { category = name }
        }
    }) {
        when (category) {
            "Devices" -> DeviceSettings(vm, s)
            "Preferences" -> PreferenceSettings(vm, s)
            "Notifications" -> NotificationSettings(vm, s)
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

private val Transfer.selectionId get() = "$hash/$generation/$added"

@Composable
private fun TvDownloads(vm: Movies, s: Library) {
    var pcId by remember { mutableStateOf(s.preferred) }
    var selected by remember { mutableStateOf("") }
    val pc = s.pcs.find { it.id == pcId } ?: s.pcs.first()
    val snapshot = s.snapshots[pc.id]
    val request = s.queue.find { it.pc == pc.id && it.id == selected }
    val transfer = snapshot?.items?.find { it.selectionId == selected }
    TvPanes(1.05f, pc.id to selected, { controls ->
        s.pcs.forEach { d ->
            key(d.id) {
                if (s.pcs.size > 1) {
                    TvChoice(d.name, pc.id == d.id, controls) {
                        pcId = d.id
                        selected = ""
                    }
                }
                DownloadGroups(
                    s,
                    d,
                    pending = { ticket ->
                        val label = if (ticket.attempts > 0) "Failed" else "Waiting on this TV"
                        TvChoice("${ticket.release.movie.name} · $label", selected == ticket.id, controls) {
                            pcId = d.id
                            selected = ticket.id
                        }
                    },
                    transfer = { item ->
                        val label = if (item.group == "Queued") "Queued on PC"
                            else "${(item.progress * 100).toInt()}% · ${item.state}"
                        TvChoice("${item.name} · $label", pc.id == d.id && selected == item.selectionId, controls) {
                            pcId = d.id
                            selected = item.selectionId
                        }
                    },
                )
            }
        }
    }) {
        Heading(pc.name)
        when {
            request != null -> Pending(vm, request)
            transfer != null -> Live(vm, pc, transfer, true)
            selected.isNotEmpty() -> Note("This request has changed. Select a download.")
            else -> Note("Select a download to see its controls.")
        }
        HorizontalDivider()
        Storage(vm, pc, snapshot)
        Pill("Refresh") { vm.work { vm.repo.poll() } }
    }
}
