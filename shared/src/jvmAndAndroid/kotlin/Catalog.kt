package house.movies

import java.net.URLDecoder
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

const val SOURCE = "https://www.1tamilmv.de"

object Catalog {
    fun latest(body: String): List<Movie> {
        val path = Regex("""^/index.php\?/forums/topic/(\d+)-""")
        return Jsoup.parse(body, SOURCE)
            .select("a[href*=/topic/]")
            .mapNotNull { anchor ->
                val href = anchor.absUrl("href")
                val id =
                    path.find(href.removePrefix(SOURCE))?.groupValues?.get(1)
                        ?: return@mapNotNull null
                val title = anchor.text().trim()
                if (!href.startsWith("$SOURCE/") || title.isBlank()) null else Movie(id, title)
            }
            .distinctBy { it.id }
            .sortedByDescending { it.id.toLong() }
            .take(60)
            .also { require(it.isNotEmpty()) }
    }

    fun search(q: String, page: Int = 1): List<Movie> {
        if (q.isBlank()) return latest(http.read(Request.Builder().url("$SOURCE/").build()))
        val url =
            "$SOURCE/search/api/search.php?sort=date_desc&per_page=25&page=$page"
                .toHttpUrl()
                .newBuilder()
                .addQueryParameter("q", q)
                .build()
        return topics(http.read(Request.Builder().url(url).build()))
    }

    fun topics(body: String) =
        json.parseToJsonElement(body).jsonObject.getValue("results").jsonArray.map {
            val o = it.jsonObject
            Movie(
                o.str("tid").also { id -> require(id.toLong() > 0) },
                Jsoup.parse(o.str("title")).text(),
            )
        }

    fun resolve(m: Movie): List<Release> {
        val slug =
            m.title
                .lowercase()
                .replace(Regex("[^a-z0-9 -]+"), " ")
                .trim()
                .replace(Regex(" +"), "-")
                .take(80)
        val url = "$SOURCE/index.php?/forums/topic/${m.id.toLong()}-$slug/"
        var current = url.toHttpUrl()
        repeat(4) {
            val response = http.newCall(Request.Builder().url(current).build()).execute()
            response.use {
                if (it.isSuccessful) return versions(m, it.body!!.string())
                if (!it.isRedirect) throw Status(it.code)
                current = requireNotNull(current.resolve(it.header("Location").orEmpty()))
                require(current.toString().startsWith("$SOURCE/index.php?/forums/topic/${m.id}-"))
            }
        }
        error("Topic redirect limit")
    }

    // Existing companions identify transfers by the v1 hash. Keep that form for hybrid links.
    private val v2Topic = Regex("xt=urn:btmh:1220[0-9a-fA-F]{64}")

    private fun compatibleMagnet(link: String): String {
        require(link.startsWith("magnet:?"))
        val params = link.removePrefix("magnet:?").split('&').filterNot(v2Topic::matches)
        return ("magnet:?" + params.joinToString("&")).also { magnetHash(it) }
    }

    fun versions(m: Movie, body: String): List<Release> {
        val doc = Jsoup.parse(body, SOURCE)
        val content =
            doc.selectFirst(
                "[data-role=commentContent]:has(a[href^=magnet]), .ipsType_richText:has(a[href^=magnet])"
            ) ?: doc
        val poster =
            content
                .select("img")
                .map { it.absUrl("src") }
                .firstOrNull { it.startsWith("$SOURCE/") }
                .orEmpty()
        return content
            .select("a[href^=magnet]")
            .mapNotNull { a ->
                runCatching {
                        val link = compatibleMagnet(a.attr("href"))
                        val dn =
                            link
                                .substringAfter('?')
                                .split('&')
                                .firstOrNull { it.startsWith("dn=") }
                                ?.substringAfter('=')
                        val label =
                            dn?.let { URLDecoder.decode(it, "UTF-8") }?.takeIf { it.isNotBlank() }
                                ?: a.text().takeIf { it.isNotBlank() }
                                ?: m.title
                        Release(m.copy(poster = poster), label, link)
                    }
                    .getOrNull()
            }
            .distinctBy { it.hash }
            .also { require(it.isNotEmpty()) }
    }

    fun matchingVersions(movie: Movie, releases: List<Release>): List<Release> {
        val exact = releases.filter { it.movie.id == movie.id }
        return exact
            .ifEmpty { releases.filter { it.movie.key == movie.key } }
            .distinctBy { it.hash }
    }

    fun torznab(body: String): List<Release> {
        val doc = Jsoup.parse(body, "", Parser.xmlParser())
        require(doc.selectFirst("channel") != null && doc.selectFirst("error") == null)
        val items = doc.select("item")
        return items
            .mapNotNull { item ->
                val title = item.selectFirst("title")?.text() ?: return@mapNotNull null
                val link =
                    item
                        .select("link, magneturl, enclosure, attr, torznab|attr")
                        .flatMap { listOf(it.text(), it.attr("url"), it.attr("value")) }
                        .firstNotNullOfOrNull { value ->
                            runCatching { compatibleMagnet(value) }.getOrNull()
                        } ?: return@mapNotNull null
                val id =
                    Regex("/topic/(\\d+)").find(item.text())?.groupValues?.get(1)
                        ?: magnetHash(link)
                Release(
                    Movie(id, title),
                    title,
                    link,
                    item.selectFirst("[name=seeders]")?.attr("value")?.toIntOrNull(),
                )
            }
            .also { require(items.isEmpty() || it.isNotEmpty()) }
    }
}
