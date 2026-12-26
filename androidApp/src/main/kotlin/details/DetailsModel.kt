package house.movies.details

import android.app.Application
import house.movies.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class Versions(
    val request: DetailRequest? = null,
    val page: Page? = null,
    val chosen: Release? = null,
)

class DetailsModel
@JvmOverloads
constructor(app: Application, catalog: CatalogReader = Repository.of(app)) :
    CatalogModel(app, catalog) {
    private val versions = MutableStateFlow(Versions())
    val state = versions.asStateFlow()

    private var explicitChoice: Release? = null

    fun choose(release: Release) {
        explicitChoice = release
        versions.update { it.copy(chosen = release) }
    }

    private fun show(page: Page) {
        val prefs = library.value.prefs
        versions.update { old ->
            old.copy(
                page = page,
                chosen =
                    explicitChoice
                        ?: if (prefs["Selection"] == "Automatic")
                            page.releases
                                .filter { it.matches(prefs) }
                                .maxByOrNull { it.rank(prefs) }
                        else null,
            )
        }
    }

    private var complete = false

    suspend fun refresh(request: DetailRequest) {
        if (versions.value.request !== request) {
            complete = false
            explicitChoice = request.pick
            versions.value = Versions(request, chosen = request.pick)
            if (request.versions.isNotEmpty()) {
                show(Page(listOf(request.movie), request.versions))
                complete = true
            }
        }
        if (complete) return
        load {
            val releases = mutableListOf<Release>()
            var page: Page? = null
            var failure: VersionLookupError? = null
            for (topic in request.topics) {
                val data =
                    try {
                        catalog.browse("", topic)
                    } catch (e: VersionLookupError) {
                        failure = failure ?: e
                        continue
                    }
                currentCoroutineContext().ensureActive()
                releases.addAll(data.releases)
                page =
                    Page(
                        request.topics,
                        releases.distinctBy { it.hash },
                        listOfNotNull(page?.stale, data.stale).minOrNull(),
                    )
                show(page)
            }
            val result =
                page
                    ?: throw (failure
                        ?: VersionLookupError("No versions available for this movie."))
            complete = result.stale == null
            result
        }
    }
}
