package house.movies

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import house.movies.details.DetailsModel
import house.movies.search.*
import kotlinx.coroutines.*
import org.junit.*

class ScreenStateTest {
    @get:Rule val ui = createAndroidComposeRule<Phone>()

    @Test
    fun searchAndChosenVersionSurviveRecreationAndCancelledSetup() {
        val movie = Movie("101", "Family Sample (2026)")
        val release =
            Release(movie, "Sample Tamil 720p 1 MB", "magnet:?xt=urn:btih:" + "8".repeat(40))
        val repo = Repository.of(ui.activity)
        val before = runBlocking { repo.change { it } }
        Assume.assumeTrue(before.destination == null)
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("Choose a computer").fetchSemanticsNodes().isNotEmpty() ||
                ui.onAllNodesWithText("Discover").fetchSemanticsNodes().isNotEmpty()
        }
        ui.runOnUiThread { ViewModelProvider(ui.activity)[Movies::class.java].go("Search") }
        ui.onNode(hasSetTextAction()).performTextInput("Family Sample")
        ui.onNodeWithText("More filters").performClick()
        ui.runOnUiThread {
            ViewModelProvider(ui.activity)[Movies::class.java].open(movie, listOf(release), release)
        }
        ui.onNodeWithText("Download ·", substring = true).performScrollTo().performClick()
        ui.onNodeWithText("Choose a computer").assertExists()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Cancel").performScrollTo().performClick()
        ui.onNodeWithText("Download ·", substring = true).assertExists()
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNode(hasSetTextAction()).assertTextContains("Family Sample")
        ui.onNodeWithText("Year · All").assertExists()
        Assert.assertEquals(before.queue, repo.state.value.queue)
    }
}

class CatalogStateTest {
    @Test
    fun automaticSelectionImprovesAcrossTopicsUntilTheUserPicks() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = Repository.of(app)
        val prefs = repo.change { it }.prefs
        val a = Movie("101", "Fixture (2026)")
        val b = a.copy(id = "102")
        val first = Release(a, "Tamil 720p", "magnet:?xt=urn:btih:" + "1".repeat(40))
        val better = Release(b, "Tamil 720p ESubs", "magnet:?xt=urn:btih:" + "2".repeat(40))
        try {
            repo.change {
                it.copy(
                    prefs =
                        choices.mapValues { e -> e.value.first() } +
                            mapOf("Selection" to "Automatic", "Subtitles" to "Preferred")
                )
            }
            for (manual in listOf(false, true)) {
                val next = CompletableDeferred<Page>()
                val source =
                    object : CatalogReader {
                        override suspend fun browse(query: String, movie: Movie?, page: Int): Page =
                            if (movie == a) Page(listOf(a), listOf(first)) else next.await()
                    }
                val model = DetailsModel(app, source)
                val job =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        model.refresh(DetailRequest(a, listOf(a, b), emptyList(), null))
                    }
                Assert.assertEquals(first, model.state.value.chosen)
                if (manual) model.choose(first)
                next.complete(Page(listOf(b), listOf(better)))
                job.join()
                Assert.assertEquals(if (manual) first else better, model.state.value.chosen)
            }
        } finally {
            repo.change { it.copy(prefs = prefs) }
        }
    }

    @Test
    fun jackettPagesUseOneLookupAndStopAtTheLastRelease() = runBlocking {
        val rows = (1..50).map { Release(Movie(it.toString(), "Sample $it"), "Sample $it", "") }
        var calls = 0
        val source =
            object : CatalogReader {
                override suspend fun browse(query: String, movie: Movie?, page: Int): Page {
                    calls++
                    return Page(rows.map { it.movie }, rows)
                }
            }
        val model = SearchModel(ApplicationProvider.getApplicationContext(), source)
        model.submit(query = "Sample")
        model.search(requireNotNull(model.state.value.request), null)
        val results = requireNotNull(model.page.value)
        Assert.assertTrue(results.hasNext(1, "Sample"))
        Assert.assertEquals(rows.take(25), results.searchPage(1).releases)
        model.turnPage(2)
        model.search(requireNotNull(model.state.value.request), null)
        Assert.assertEquals(rows.drop(25), results.searchPage(2).releases)
        Assert.assertFalse(results.hasNext(2, "Sample"))
        model.turnPage(1)
        model.search(requireNotNull(model.state.value.request), null)
        Assert.assertEquals(1, calls)
    }

    @Test
    fun groupedTopicsKeepTheChosenReleaseAndOldestCacheTime() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val a = Movie("101", "Fixture (2026)")
        val b = a.copy(id = "102")
        val first = Release(a, "Tamil 720p 1 MB", "magnet:?xt=urn:btih:" + "1".repeat(40))
        val second = Release(b, "Tamil 1080p 2 MB", "magnet:?xt=urn:btih:" + "2".repeat(40))
        val source =
            object : CatalogReader {
                override suspend fun browse(query: String, movie: Movie?, page: Int): Page =
                    if (movie == a) Page(listOf(a), listOf(first), 50L)
                    else Page(listOf(b), listOf(first, second), 30L)
            }
        val model = DetailsModel(app, source)
        val request = DetailRequest(a, listOf(a, b), emptyList(), first)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { model.refresh(request) }
        try {
            val state = model.state.value
            Assert.assertEquals(listOf(first, second), state.page?.releases)
            Assert.assertEquals(30L, state.page?.stale)
            Assert.assertEquals(first, state.chosen)
        } finally {
            job.cancelAndJoin()
        }
        Assert.assertFalse(model.status.value.loading)
    }

    @Test
    fun aSlowSearchCannotReplaceNewerResults() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pending = CompletableDeferred<Page>()
        val newest = Page(listOf(Movie("103", "Second title")))
        val source =
            object : CatalogReader {
                override suspend fun browse(query: String, movie: Movie?, page: Int): Page =
                    if (query == "First") pending.await() else newest
            }
        val model = SearchModel(app, source)
        model.submit(query = "First")
        val first =
            launch(start = CoroutineStart.UNDISPATCHED) {
                model.search(requireNotNull(model.state.value.request), null)
            }
        model.submit(query = "Second")
        model.search(requireNotNull(model.state.value.request), null)
        pending.complete(Page(listOf(Movie("104", "First title"))))
        first.join()
        Assert.assertEquals(newest, model.page.value)
    }
}
