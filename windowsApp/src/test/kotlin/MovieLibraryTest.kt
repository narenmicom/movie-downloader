package house.movies

import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class MovieLibraryTest {
    private val dir = Files.createTempDirectory("movie-library").toRealPath().toFile()
    private val first = dir.resolve("A").apply { mkdir() }
    private val second = dir.resolve("B")
    private val choices = listOf(first, second)
    private val saved = mutableListOf<String>()
    private val library = MovieLibrary("", choices) { saved.add(it) }

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    @Test
    fun firstSelectionWinsAndSurvivesRestart() {
        assertNull(library.root())
        assertEquals(choices.map { it.path }, library.list().choices)
        assertFails { library.choose(dir.path) }
        runBlocking {
            launch(Dispatchers.IO) { runCatching { library.set("", first) } }
            launch(Dispatchers.IO) { library.choose(second.path) }
        }
        val path = saved.single()
        val restored = MovieLibrary(path, choices) { fail() }
        restored.choose(first.path)
        assertEquals(path, restored.list().folder)
        assertTrue(restored.list().choices.isEmpty())
        assertEquals(path, library.root()?.path)
    }

    @Test
    fun transferWaitsForTheFirstFolderAndUsesItsSavePath() {
        MockWebServer().use { mock ->
            val q =
                Qbit(mock.url("/").toString().trimEnd('/'), "", "", libraryFolder = library::root)
            val release =
                Release(Movie("1", "Test"), "Test", "magnet:?xt=urn:btih:" + "a".repeat(40))
            val ticket = Ticket(uid(), "pc", release, confirmed = true)
            mock.enqueue(MockResponse().setBody("[]"))
            assertEquals("Folder", q.submit(ticket).code)
            assertEquals(1, mock.requestCount)
            mock.takeRequest()
            library.choose(first.path)
            mock.enqueue(MockResponse().setBody("[]"))
            mock.enqueue(MockResponse().setBody("Fails."))
            assertEquals("Rejected", q.submit(ticket).code)
            mock.takeRequest()
            val add = mock.takeRequest()
            assertEquals("/api/v2/torrents/add", add.path)
            assertContains(add.body.readUtf8(), first.path)
        }
    }

    @Test
    fun pairedDeletionRejectsReplacementsAndPreservesOtherCopies() {
        val one = first.resolve("Copy.mp4").apply { writeText("one") }
        val two =
            first.resolve("nested/Copy.mp4").apply {
                parentFile.mkdir()
                writeText("two")
            }
        Store(dir).use { db ->
            val port = java.net.ServerSocket(0).use { it.localPort }
            val base = "https://127.0.0.1:$port"
            val api = Server(db, Qbit("http://127.0.0.1:1", "", ""), library = library)
            val engine = api.start("127.0.0.1", port)
            try {
                val remote = Remote(base, api.cert)
                assertFails { remote.get<PcLibrary>("library") }
                val access = remote.post<Login, Access>("pairings", Login(db.issue(), "Phone"))
                val client = Remote(base, api.cert, access.token)
                assertEquals(LibraryLocation(), client.get<LibraryLocation>("library/location"))
                val options = client.get<PcLibrary>("library").choices
                assertFails { client.post<String, PcLibrary>("library/folder", dir.path) }
                val files = client.post<String, PcLibrary>("library/folder", options.first()).files
                val stale = files.single { it.folder == first.path }.id!!
                val replacement = first.resolve("replacement.mp4").apply { writeText("new") }
                Files.move(
                    replacement.toPath(),
                    one.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
                assertEquals("Changed", client.post<String, Result>("library/delete", stale).code)
                assertEquals("new", one.readText())
                assertEquals("two", two.readText())
                val current =
                    client.get<PcLibrary>("library").files.single { it.folder == first.path }
                assertEquals("ok", client.post<String, Result>("library/delete", current.id!!).code)
                assertFalse(one.exists())
                assertEquals("two", two.readText())
                val after = client.get<PcLibrary>("library")
                assertEquals(two.parent, after.files.single().folder)
                assertTrue(after.free!! > 0)
            } finally {
                engine.stop(100, 1000)
            }
        }
    }

    @Test
    fun discoversTheWindowsRunnerShare() {
        val share = System.getenv("FAMILY_TEST_SMB_SHARE")
        org.junit.Assume.assumeNotNull(share)
        val root = java.io.File(System.getenv("FAMILY_TEST_SMB_FOLDER"))
        assertEquals(MovieShare(share, listOf("Movies")), windowsMovieShare(root))
    }

    @Test
    fun advertisesOnlyTheClosestNonAdministrativeShareContainingTheMovieFolder() {
        val movies = first.resolve("Movies")
        val shares =
            listOf(
                WindowsShare("Root", dir.path),
                WindowsShare("Media", first.path),
                WindowsShare("C$", movies.path),
                WindowsShare("Other", second.path),
            )
        assertEquals(MovieShare("Media", listOf("Movies")), matchingShare(movies, shares))
        assertEquals(MovieShare("Media"), matchingShare(first, shares))
        assertNull(matchingShare(first.resolveSibling("AB"), shares.drop(1)))
    }

    @Test
    fun scansOnlyNestedMoviesLargestFirst() {
        library.choose(first.path)
        assertTrue(library.list().files.isEmpty())
        val nested = first.resolve("nested").apply { mkdir() }
        first.resolve("Copy.MKV").writeText("a")
        nested.resolve("Copy.MKV").writeText("abc")
        nested.resolve("readme.txt").writeText("ignore")
        second.mkdir()
        second.resolve("outside.mp4").writeText("outside")
        if (!com.sun.jna.Platform.isWindows()) {
            Files.createSymbolicLink(first.resolve("link").toPath(), second.toPath())
            Files.createSymbolicLink(
                first.resolve("link.mp4").toPath(),
                second.resolve("outside.mp4").toPath(),
            )
        }
        val result = library.list()
        assertTrue(result.free!! > 0)
        assertEquals(listOf(nested.path), result.folders)
        assertEquals(listOf(3L, 1L), result.files.map { it.size })
        assertEquals(listOf(nested.path, first.path), result.files.map { it.folder })
        assertEquals(2, result.files.map { it.id!! }.distinct().size)
    }
}
