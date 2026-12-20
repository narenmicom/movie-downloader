package house.movies

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*

class TopicTest {
    // Opt in with a catalog query to exercise the live Android HTTP stack without submitting a
    // transfer.
    @Test
    fun openSearchResult() {
        val query = InstrumentationRegistry.getArguments().getString("catalogQuery")
        Assume.assumeNotNull(query)
        val movie = Catalog.search(query!!).first()
        val versions = Catalog.resolve(movie)
        Assert.assertTrue(versions.isNotEmpty())
        Assert.assertTrue(versions.all { it.movie.id == movie.id })
    }
}
