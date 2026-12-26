package house.movies

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.*
import house.movies.bookmarks.Bookmarks
import house.movies.details.Details
import house.movies.downloads.Downloads
import house.movies.home.Home
import house.movies.library.LibraryScreen
import house.movies.search.Search
import house.movies.settings.Settings
import house.movies.setup.Setup
import kotlinx.coroutines.*

class Phone : MoviesActivity()

class Television : MoviesActivity()

open class MoviesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val vm by viewModels<Movies>()
        schedule(this, true)
        scheduleUpdates(this)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    vm.poll()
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

@Composable
fun App(vm: Movies, tv: Boolean) {
    val s by vm.library.collectAsState()
    val online by vm.online.collectAsState()
    val errors by vm.problems.collectAsState()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm.screen, s.pcs) {
        if (vm.screen in listOf("Details", "Downloads"))
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                s.pcs.filter { it.cert.isNotBlank() }.forEach { d -> launch { vm.events(d) } }
            }
    }
    BackHandler(vm.screen != "Home") { vm.back() }
    UpdatePrompt(vm.updates)
    val tabs = listOf("Home", "Search", "Downloads", "PC library", "Settings")
    val destination =
        if (vm.screen == "PC library" && vm.libraryPc.isNotEmpty())
            s.pcs.find { it.id == vm.libraryPc }
        else s.destination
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
                                "Details" -> vm.detail?.movie?.name.orEmpty()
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
                    when (vm.screen) {
                        "Setup" -> Setup(vm, tv)
                        "Home" -> Home(vm, s, tv)
                        "Search" -> Search(vm, s)
                        "Family",
                        "Personal" -> Bookmarks(vm, vm.screen == "Family")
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
                            Modifier.weight(
                                if (tab == "Downloads" || tab == "PC library") 1.3f else 1f
                            ),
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
