package house.movies.home

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import house.movies.*

@Composable
fun Home(vm: Movies, s: Library, tv: Boolean, model: HomeModel = viewModel()) {
    val page by model.page.collectAsState()
    val language by model.language.collectAsState()
    val retry by model.retryCount.collectAsState()
    LaunchedEffect(retry) { model.refresh() }
    CatalogProgress(model)
    if (!tv) Pill("Search movies") { vm.go("Search") }
    Strip {
        (listOf("All") + languages).forEach { l ->
            Pill(l, language == l) { model.selectLanguage(l) }
        }
    }
    Heading("Latest releases")
    Cached(page)
    Shelf(
        vm,
        page
            ?.movies
            .orEmpty()
            .filter { language == "All" || it.title.contains(language, true) }
            .distinctBy { it.key },
        page,
    )
    s.snapshots[s.preferred]
        ?.items
        ?.firstOrNull { it.group == "Active" }
        ?.let { Pill("${it.name.take(28)} · ${(it.progress*100).toInt()}%") { vm.go("Downloads") } }
    listOf("Personal" to s.personal, "Family" to s.family).forEach { (name, movies) ->
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Heading(name)
            Pill("View all ›") { vm.go(name) }
        }
        Shelf(vm, movies, topics = page?.movies.orEmpty())
    }
}
