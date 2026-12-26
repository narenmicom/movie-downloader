package house.movies.bookmarks

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.viewmodel.compose.viewModel
import house.movies.*

class BookmarksModel(app: Application) : MovieFeature(app) {
    fun togglePersonal(movie: Movie) = work {
        repo.change { s ->
            s.copy(
                personal =
                    if (s.personal.any { it.key == movie.key })
                        s.personal.filterNot { it.key == movie.key }
                    else s.personal + movie
            )
        }
    }

    fun toggleFamily(movie: Movie) = work {
        repo.change { s ->
            if (s.primary.isEmpty()) {
                report("Pair a Windows PC for the family watchlist.")
                s
            } else
                s.edit(
                    "movie/${movie.key}",
                    if (s.family.any { it.key == movie.key }) ""
                    else json.encodeToString(Movie.serializer(), movie),
                )
        }
    }
}

@Composable
fun Bookmarks(vm: Movies, family: Boolean, model: BookmarksModel = viewModel()) {
    val state by model.library.collectAsState()
    (if (family) state.family else state.personal).forEach { m -> Pill(m.title) { vm.open(m) } }
}
