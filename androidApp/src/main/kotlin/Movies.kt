package house.movies

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.asStateFlow

class DetailRequest(
    val movie: Movie,
    val topics: List<Movie>,
    val versions: List<Release>,
    val pick: Release?,
)

class Movies(app: Application) : MovieFeature(app) {
    val updates = AppUpdates("android")
    val online = repo.online.asStateFlow()
    val problems = repo.problems.asStateFlow()
    var libraryPc by mutableStateOf("")
        private set

    var screen by mutableStateOf("")
        private set

    private var previous = "Home"
    var detail by mutableStateOf<DetailRequest?>(null)
        private set

    var pending by mutableStateOf<Release?>(null)
        private set

    init {
        viewModelScope.launch { go(if (repo.change { it }.first) "Setup" else "Home") }
        viewModelScope.launch {
            while (isActive) {
                updates.check()
                delay(86400000)
            }
        }
    }

    suspend fun poll() = repo.poll()

    suspend fun events(pc: Destination) = repo.events(pc)

    fun go(to: String, pc: String = "") {
        if (to != "Setup") pending = null
        libraryPc = pc
        screen = to
    }

    fun back() {
        if (screen == "Setup") {
            work { repo.change { it.copy(first = false) } }
            go(if (pending != null) "Details" else "Home")
        } else go(if (screen == "Details") previous else "Home")
    }

    fun open(
        m: Movie,
        versions: List<Release> = emptyList(),
        pick: Release? = null,
        topics: List<Movie> = emptyList(),
    ) {
        previous = screen
        detail =
            DetailRequest(
                m,
                (listOf(m) + topics).filter { it.key == m.key }.distinctBy { it.id },
                versions,
                pick,
            )
        go("Details")
    }

    fun chooseDestination(release: Release) {
        pending = release
        go("Setup")
    }
}
