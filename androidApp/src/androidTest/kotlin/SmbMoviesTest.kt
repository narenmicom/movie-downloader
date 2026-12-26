package house.movies.library

import androidx.test.platform.app.InstrumentationRegistry
import house.movies.*
import org.junit.Assert.*
import org.junit.Assume.*
import org.junit.Test

class SmbMoviesTest {
    @Test
    fun companionPagesIncludeEmptyFoldersAndSeparateDuplicateNames() {
        val root = """D:\Family Movies"""
        val main = MovieFile("Movie.mkv", root, 10, "first")
        val nested = main.copy(folder = "$root\\Kids", id = "second")
        val all = PcLibrary(root, files = listOf(main, nested), folders = listOf("$root\\Empty"))
        assertEquals(listOf("Empty", "Kids"), all.page(emptyList()).folders)
        assertEquals(listOf(main), all.page(emptyList()).files)
        assertEquals(listOf(nested), all.page(listOf("Kids")).files)
        assertTrue(runCatching { all.page(listOf("..")) }.isFailure)
    }

    // An opt-in, loopback-only fixture with a disposable Movie.mkv in root and Kids.
    @Test
    fun browseAndDeleteOnDisposableShare() {
        val args = InstrumentationRegistry.getArguments()
        val prefix =
            args.getString("smbFixture")
                ?: run {
                    assumeTrue(false)
                    return
                }
        require(prefix.matches(Regex("fixture-[0-9a-f-]{36}")))
        val location = LibraryLocation("Movies", MovieShare("Movies", listOf(prefix)))
        val login = WindowsLogin("movie-fixture", prefix)
        val smb = SmbMovies("127.0.0.1", location, login, 1445)
        val readOnly =
            SmbMovies(
                "127.0.0.1",
                location.copy(share = MovieShare("ReadOnlyMovies", listOf(prefix))),
                login,
                1445,
            )
        val root = smb.list(emptyList())
        assertEquals(listOf("Kids"), root.folders)
        val first = root.files.single()
        assertEquals("Movie.mkv", first.name)
        val readOnlyCopy = readOnly.list(emptyList()).files.single()
        assertThrows(com.hierynomus.mssmb2.SMBApiException::class.java) {
            readOnly.delete(emptyList(), readOnlyCopy)
        }
        val path = listOf("Kids")
        val copy = smb.list(path).files.single()
        assertNotNull(copy.id)
        assertEquals("Changed", smb.delete(path, copy.copy(id = "stale")).code)
        assertEquals("ok", smb.delete(path, copy).code)
        assertTrue(smb.list(path).files.isEmpty())
        assertEquals(first, smb.list(emptyList()).files.single())
    }
}
