package house.movies.search

import android.app.Application
import house.movies.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class SearchRequest(val query: String, val page: Int, val sequence: Int)

private const val PAGE_SIZE = 25

// Jackett returns one release list. Direct catalog calls already return a page of topics.
internal fun Page.searchPage(number: Int): Page {
    require(number > 0)
    if (releases.isEmpty()) return this
    val start = ((number - 1L) * PAGE_SIZE).coerceAtMost(releases.size.toLong()).toInt()
    val rows = releases.drop(start).take(PAGE_SIZE)
    return copy(movies = rows.map { it.movie }, releases = rows)
}

internal fun Page.hasNext(number: Int, query: String) =
    if (releases.isNotEmpty()) number.toLong() * PAGE_SIZE < releases.size
    else query.isNotBlank() && movies.size >= PAGE_SIZE

data class SearchOptions(
    val query: String = "",
    val request: SearchRequest? = null,
    val filters: Map<String, String> = emptyMap(),
    val list: Boolean = false,
    val more: Boolean = false,
    val sort: String = "Smart",
)

data class LocalCopies(val message: String = "", val files: List<MovieFile> = emptyList())

data class SearchVersions(
    val rows: List<Release> = emptyList(),
    val busy: Boolean = false,
    val missed: Int = 0,
)

class SearchModel
@JvmOverloads
constructor(app: Application, catalog: CatalogReader = Repository.of(app)) :
    CatalogModel(app, catalog) {
    private val options = MutableStateFlow(SearchOptions())
    val state = options.asStateFlow()
    private val copies = MutableStateFlow(LocalCopies())
    val local = copies.asStateFlow()
    private val result = MutableStateFlow<Page?>(null)
    val page = result.asStateFlow()
    private val versions = MutableStateFlow(SearchVersions())
    val resolved = versions.asStateFlow()

    fun type(value: String) {
        options.update { it.copy(query = value) }
    }

    fun viewList(value: Boolean) {
        options.update { it.copy(list = value) }
    }

    fun toggleFilters() {
        options.update { it.copy(more = !it.more) }
    }

    fun filter(key: String, value: String) {
        options.update { it.copy(filters = it.filters + (key to value)) }
    }

    fun clearFilters() {
        options.update { it.copy(filters = emptyMap()) }
    }

    fun sort(value: String) {
        options.update { it.copy(sort = value) }
    }

    fun submit(page: Int = 1, query: String = state.value.query.trim()) {
        result.value = null
        versions.value = SearchVersions()
        copies.value = LocalCopies()
        options.update {
            it.copy(request = SearchRequest(query, page, (it.request?.sequence ?: 0) + 1))
        }
    }

    fun turnPage(number: Int) {
        val request = state.value.request ?: return
        if (result.value?.releases.isNullOrEmpty()) submit(number, request.query)
        else options.update { it.copy(request = request.copy(page = number)) }
    }

    suspend fun search(request: SearchRequest, pc: Destination?) {
        if (request != state.value.request) return
        copies.value =
            when {
                pc == null -> LocalCopies("Connect a PC to check for existing copies.")
                pc.cert.isEmpty() -> LocalCopies("PC library unavailable on a direct connection.")
                else -> {
                    copies.value = LocalCopies("Checking ${pc.name}…")
                    val library = runCatching { repo.pcLibrary(pc) }.getOrNull()
                    currentCoroutineContext().ensureActive()
                    if (request != state.value.request) return
                    val files = library?.matches(request.query).orEmpty()
                    val message =
                        when {
                            library == null -> "Library unavailable on ${pc.name}."
                            library.folder.isEmpty() ->
                                "Choose a folder in PC library to check for existing copies."
                            files.isEmpty() -> "No matching files on ${pc.name}."
                            else -> "On ${pc.name}"
                        }
                    LocalCopies(message, files)
                }
            }
        if (result.value != null && result.value?.stale == null) return
        load {
            catalog.browse(request.query, page = request.page).also { data ->
                currentCoroutineContext().ensureActive()
                if (request != state.value.request) return@also
                if (data != result.value) versions.value = SearchVersions(data.releases)
                result.value = data
            }
        }
    }

    suspend fun resolve(data: Page) {
        if (data.releases.isNotEmpty()) return
        versions.update { it.copy(busy = true, missed = 0) }
        try {
            for (movie in data.movies) {
                if (versions.value.rows.any { it.movie.id == movie.id }) continue
                try {
                    val releases = catalog.browse("", movie).releases
                    currentCoroutineContext().ensureActive()
                    if (data != result.value) return
                    versions.update {
                        it.copy(rows = (it.rows + releases).distinctBy { r -> r.hash })
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    versions.update { it.copy(missed = it.missed + 1) }
                }
                delay(350)
            }
        } finally {
            versions.update { it.copy(busy = false) }
        }
    }
}
