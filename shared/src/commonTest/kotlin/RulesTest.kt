package house.movies

import kotlin.test.*
import kotlinx.serialization.*

class RulesTest {
    val movie = Movie("7", "Example (2026) Tamil")
    val release =
        Release(movie, "Example Tamil 1080p 2.5 GB ESubs", "magnet:?xt=urn:btih:" + "a".repeat(40))

    @Test
    fun metadata() {
        assertEquals("Example", movie.name)
        assertEquals(2684354560L, release.size)
        val p =
            mapOf(
                "Audio" to "Tamil",
                "Quality" to "1080p",
                "Max GB" to "3",
                "Subtitles" to "Required",
            )
        assertTrue(release.matches(p))
        assertFalse(release.copy(label = "1080p Tamil").matches(p))
        assertFalse(release.matches(p + ("Max GB" to "1")))
        assertFails { magnetHash(release.magnet + "&xt=urn:btih:bad") }
        assertFails { magnetHash(release.magnet + "\nhttp://example.org") }
    }

    @Test
    fun librarySearchUsesNamesAndKnownYears() {
        val original = MovieFile("The.Sample.1998.mkv", "A", 10, "1")
        val remake = MovieFile("The Sample (2026) Tamil.mp4", "B", 9, "2")
        val unknown = MovieFile("The_Sample.mkv", "C", 8, "3")
        val library = PcLibrary(files = listOf(original, remake, unknown))
        assertEquals(listOf(remake, unknown), library.matches("the sample 2026"))
        assertEquals(library.files, library.matches("The Sample"))
        assertTrue(library.matches("Missing").isEmpty())
        assertTrue(library.matches(" ").isEmpty())
    }

    @Test
    fun queueRestart() {
        val t = Ticket("one", "A", release)
        val copy =
            json.decodeFromString<Ticket>(json.encodeToString(t).dropLast(1) + ",\"future\":true}")
        assertEquals(t, copy)
        var next = copy
        repeat(3) {
            next = next.failed(1, true, "error")
            assertTrue(next.next < Long.MAX_VALUE)
        }
        assertEquals(Long.MAX_VALUE, next.failed(1, true, "error").next)
        assertEquals(Long.MAX_VALUE, t.failed(1, false, "error").next)
    }

    @Test
    fun tombstones() {
        val add = Edit("movie/7", "yes", 1, "a", "1")
        val remove = add.copy(value = "", timestamp = 2)
        val later = Edit("Audio", "Tamil", 2, "a", "2")
        val merged = merge(emptyMap(), listOf(remove, later, add, add))
        assertEquals(remove, merged[add.key])
        assertEquals(merged, merge(merged, listOf(add)))
    }
}
