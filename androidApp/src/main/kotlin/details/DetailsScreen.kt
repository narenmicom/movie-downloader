package house.movies.details

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import house.movies.*
import house.movies.bookmarks.BookmarksModel
import house.movies.downloads.DownloadsModel
import house.movies.downloads.Live
import house.movies.downloads.Pending

@Composable
fun Details(
    vm: Movies,
    s: Library,
    model: DetailsModel = viewModel(),
    bookmarks: BookmarksModel = viewModel(),
    downloads: DownloadsModel = viewModel(),
) {
    val request = vm.detail ?: return
    val retry by model.retryCount.collectAsState()
    LaunchedEffect(request, retry) { model.refresh(request) }
    CatalogProgress(model)
    FeatureMessage(bookmarks)
    FeatureMessage(downloads)
    val versions by model.state.collectAsState()
    if (versions.request !== request) return
    val m = versions.page?.releases?.firstOrNull()?.movie ?: request.movie
    if (m.poster.startsWith("$SOURCE/")) AsyncImage(m.poster, m.name, Modifier.height(210.dp))
    Note(m.title)
    val personal = s.personal.any { it.key == m.key }
    val family = s.family.any { it.key == m.key }
    Strip {
        Pill(if (personal) "✓ Personal" else "+ Personal", personal) { bookmarks.togglePersonal(m) }
        Pill(if (family) "✓ Family" else "+ Family", family) { bookmarks.toggleFamily(m) }
    }
    Cached(versions.page)
    val options = versions.page?.releases.orEmpty().sortedByDescending { it.rank(s.prefs) }
    val best = options.firstOrNull { it.matches(s.prefs) }
    Heading("Choose a version")
    options.forEach { r ->
        val picked = versions.chosen == r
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
            model.choose(r)
        }
        Note(r.label)
    }
    val r = versions.chosen ?: return
    val t = s.queue.find { it.pc == s.preferred && it.release.hash == r.hash }
    val active = s.snapshots[s.preferred]?.items?.find { it.hash == r.hash }
    when {
        t != null -> Pending(vm, t)
        active != null -> Live(s.destination!!, active, false)
        else ->
            Pill("Download · ${bytes(r.size)} · ${s.destination?.name ?: "Choose PC"}", true) {
                model.choose(r)
                s.destination?.let { downloads.enqueue(it, r) } ?: vm.chooseDestination(r)
            }
    }
}
