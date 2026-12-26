package house.movies.search

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel
import house.movies.*
import house.movies.library.FileDetails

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
fun Search(vm: Movies, s: Library, model: SearchModel = viewModel()) {
    val state by model.state.collectAsState()
    val data by model.page.collectAsState()
    val local by model.local.collectAsState()
    val retry by model.retryCount.collectAsState()
    val request = state.request
    LaunchedEffect(request, s.destination, retry) {
        if (request != null) model.search(request, s.destination)
    }
    CatalogProgress(model)
    OutlinedTextField(
        state.query,
        model::type,
        label = { Text("Search movies") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Strip {
        Pill("Search", true) { model.submit() }
        Pill("Movies", !state.list) { model.viewList(false) }
        Pill("Releases", state.list) { model.viewList(true) }
    }
    Strip {
        filterChoices.entries.take(if (state.more) 7 else 3).forEach { (k, values) ->
            Cycle(
                if (k == "Size") "Max GB" else k,
                state.filters[k] ?: "All",
                listOf("All") + values,
            ) {
                model.filter(k, it)
            }
        }
    }
    Strip {
        Pill(if (state.more) "Less" else "More filters") { model.toggleFilters() }
        Cycle("Sort", state.sort, listOf("Smart", "Best match", "Newest first", "Most seeders")) {
            model.sort(it)
        }
        Pill("Clear") { model.clearFilters() }
    }
    if (local.message.isNotEmpty()) {
        if (local.files.isEmpty()) Note(local.message) else Heading(local.message)
        local.files.forEach { file -> Column { FileDetails(file) } }
        if (!local.message.startsWith("Checking ")) Heading("Torrent results")
    }
    val results = data ?: return
    if (request == null) return
    val page = remember(results, request.page) { results.searchPage(request.page) }
    Cached(page)
    val versions by model.resolved.collectAsState()
    val needVersions = state.list || state.filters.values.any { it != "All" }
    LaunchedEffect(page, needVersions) { if (needVersions) model.resolve(page) }
    if (versions.busy) Note("Checking individual versions…")
    if (versions.missed > 0)
        Note("${versions.missed} topics unavailable · try opening a movie directly")
    val rows =
        (if (results.releases.isNotEmpty()) page.releases
            else if (needVersions) versions.rows
            else page.movies.map { Release(it, it.title, "") })
            .filter { it.visible(state.filters) }
    val sorted =
        when (state.sort) {
            "Newest first" -> rows
            "Most seeders" -> rows.sortedByDescending { it.seeds ?: -1 }
            else ->
                rows.sortedWith(
                    compareByDescending<Release> { it.movie.name.equals(request.query, true) }
                        .thenByDescending { if (state.sort == "Smart") it.rank(s.prefs) else 0 }
                        .thenByDescending { it.seeds ?: -1 }
                )
        }
    if (rows.isEmpty() && !versions.busy) Note("No matching results")
    if (state.list)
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
                                Page(page.movies, versions.filter { it.magnet.isNotBlank() }),
                            )
                            if (needVersions) Note("${versions.size} versions")
                        }
                    }
                }
            }
    Strip {
        if (request.page > 1) Pill("Previous") { model.turnPage(request.page - 1) }
        if (results.hasNext(request.page, request.query))
            Pill("Next page") { model.turnPage(request.page + 1) }
    }
}
