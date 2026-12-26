package house.movies

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.*

/** Opt-in, driven by EmulatorBridge on a disposable emulator across two processes. */
class HandoffTest {
    @get:Rule val ui = createEmptyComposeRule()

    private fun library(repo: Repository) {
        val name = "Library.Sample.2026.mkv"
        fun waitFor(label: String, count: Int = 1) {
            ui.waitUntil(15000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().size == count }
        }
        ActivityScenario.launch(Phone::class.java).use {
            waitFor("PC library")
            ui.onNodeWithText("PC library").performClick()
            waitFor("Choose a movie folder")
            ui.onNode(hasText("Movies", substring = true) and hasClickAction()).performClick()
            waitFor(name)
            ui.onNodeWithText("Windows share sign-in").performClick()
            ui.onNodeWithText("Windows username").performTextInput("fixture")
            ui.onNodeWithText("Windows password").performTextInput("fixture")
            ui.onNodeWithText("Sign in").performClick()
            waitFor("Windows share unavailable or access denied. Using the companion.")
            ui.onNodeWithText("Windows companion").assertExists()
            ui.onNodeWithText("Delete file").performScrollTo().performClick()
            ui.onNodeWithText("Cancel").performClick()
            waitFor(name)
            ui.onNodeWithText("Delete file").performScrollTo().performClick()
            ui.onNodeWithText("Delete permanently").performClick()
            waitFor(name, 0)
            waitFor("nested")
            ui.onNodeWithText("nested").performClick()
            waitFor(name)
            ui.onNodeWithText("3 bytes").assertExists()
            ui.onNodeWithText("Settings").performClick()
            ui.onNodeWithText("Manage storage").performScrollTo().performClick()
            waitFor("Refresh")
            ui.onNodeWithText("Search").performClick()
            ui.onNode(hasSetTextAction()).performTextInput("Library Sample 2026")
            ui.onNode(hasText("Search") and hasAnySibling(hasText("Releases"))).performClick()
            waitFor(name)
            ui.onNodeWithText("Torrent results").assertExists()

            val before = repo.state.value
            val offline =
                before.pcs
                    .single()
                    .copy(id = uid(), name = "Other PC", url = "https://127.0.0.1:19444")
            runBlocking { repo.change { it.copy(pcs = it.pcs + offline) } }
            try {
                ui.onNodeWithText("Settings").performClick()
                ui.onNodeWithText(offline.name).performClick()
                ui.waitUntil(5000) { repo.state.value.preferred == offline.id }
                ui.onNodeWithText("PC library").performClick()
                waitFor("Library unavailable. Check the companion and movie folder.")
                ui.onNodeWithText(name).assertDoesNotExist()
                ui.onNodeWithText("Search").performClick()
                waitFor("Library unavailable on Other PC.")
                ui.onNodeWithText(name).assertDoesNotExist()
                ui.onNodeWithText("Torrent results").assertExists()
            } finally {
                runBlocking {
                    repo.change { it.copy(pcs = before.pcs, preferred = before.preferred) }
                }
            }
        }
    }

    @Test
    fun handoff() {
        val args = InstrumentationRegistry.getArguments()
        Assume.assumeNotNull(args.getString("phase"))
        val phase = args.getString("phase")!!
        val repo = Repository.of(InstrumentationRegistry.getInstrumentation().targetContext)
        if (phase == "library") return library(repo)
        if (phase == "pair") {
            check(runBlocking { repo.change { it }.pcs.isEmpty() })
            ActivityScenario.launch(Phone::class.java).use { activity ->
                ui.waitUntil(10000) {
                    ui.onAllNodesWithText("Host or IP address").fetchSemanticsNodes().isNotEmpty()
                }
                ui.onNodeWithText("Host or IP address").performTextInput("127.0.0.1")
                ui.onNodeWithText("HTTPS port").performTextReplacement("19443")
                ui.onNodeWithText("Host or IP address").assertTextContains("127.0.0.1")
                ui.onNodeWithText("HTTPS port").assertTextContains("19443")
                ui.onNodeWithText("Check PC identity").performScrollTo().performClick()
                val fingerprint =
                    requireNotNull(args.getString("cert")).chunked(4).joinToString(" ")
                ui.waitUntil(10000) {
                    ui.onAllNodesWithText(fingerprint).fetchSemanticsNodes().isNotEmpty() ||
                        ui.onAllNodesWithText("Could not confirm", substring = true)
                            .fetchSemanticsNodes()
                            .isNotEmpty()
                }
                ui.onNodeWithText(fingerprint).assertExists()
                ui.onNodeWithText("Six-digit PIN")
                    .performTextInput(requireNotNull(args.getString("code")))
                ui.onNodeWithText("Fingerprint matches · Pair").performScrollTo().performClick()
                ui.waitUntil(15000) {
                    var folderSetup = false
                    activity.onActivity {
                        folderSetup =
                            androidx.lifecycle.ViewModelProvider(it)[Movies::class.java].screen ==
                                "PC library"
                    }
                    folderSetup
                }
                check(repo.state.value.destination?.cert == args.getString("cert"))
            }
            return
        }
        runBlocking {
            val before = repo.change { it }
            if (phase == "sync") {
                val first = Movie("101", "First sample")
                val second = Movie("102", "Second sample")
                repo.change { it.edit("movie/101", json.encodeToString(Movie.serializer(), first)) }
                repo.sync()
                val cursor = requireNotNull(repo.state.value.peers?.cursor)
                repo.change {
                    it.edit("movie/102", json.encodeToString(Movie.serializer(), second))
                }
                repo.sync()
                val updated = repo.state.value
                check(
                    updated.peers?.let { it.delta && it.cursor!!.revision > cursor.revision } ==
                        true
                )
                check(updated.family.toSet() == setOf(first, second) && updated.outbox.isEmpty())
                repo.change { it.edit("movie/101", "") }
                repo.sync()
                repo.sync()
                check(repo.state.value.family == listOf(second))
                return@runBlocking
            }
            if (phase == "wake") {
                check(before.seen.isEmpty())
                repo.poll()
                check(repo.state.value.snapshots.getValue(before.preferred).items.isEmpty())
                val seen = repo.state.value.seen.single()
                check(seen.startsWith(before.preferred + "/"))
                repo.poll()
                check(repo.state.value.seen.single() == seen)
            } else if (phase == "offline") {
                val hash =
                    if (args.getString("real") == "true") "a19ad1453211a99ce05bb35b9dc593555cde324c"
                    else "9".repeat(40)
                val r =
                    Release(
                        Movie("77", "Sample (2026)"),
                        "Sample Tamil 720p 1 MB",
                        "magnet:?xt=urn:btih:" + hash + "&dn=Sample",
                    )
                repo.change { it.copy(queue = listOf(Ticket(uid(), it.preferred, r))) }
                repo.poll()
                check(repo.state.value.queue.single().attempts == 0)
            } else {
                if (phase == "restart") {
                    check(before.queue.single().release.movie.id == "77")
                    val pc = before.pcs.single()
                    repo.change { it.copy(pcs = listOf(pc.copy(url = "https://127.0.0.1:19444"))) }
                    check(!repo.reconnect(pc.url, "0".repeat(64)))
                    check(repo.state.value.pcs.single().url != pc.url)
                    check(repo.reconnect(pc.url, pc.cert))
                    check(repo.state.value.queue == before.queue)
                }
                repo.poll()
                check(repo.state.value.queue.isEmpty())
                repo.poll()
                if (phase == "completed" || args.getString("real") != "true")
                    check(
                        repo.state.value.snapshots
                            .getValue(before.preferred)
                            .items
                            .single()
                            .group == "Completed"
                    )
            }
        }
    }
}
