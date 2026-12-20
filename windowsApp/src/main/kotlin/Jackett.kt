package house.movies

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

internal class Jackett(private val key: String, private val port: Int = 9117) {
    private fun request(query: String?): String {
        if (key.isBlank()) throw Status(503)
        val url =
            "http://127.0.0.1:$port/api/v2.0/indexers/tamilmv/results/torznab/api"
                .toHttpUrl()
                .newBuilder()
                .addQueryParameter("apikey", key)
                .addQueryParameter("t", if (query == null) "caps" else "search")
        if (query != null) url.addQueryParameter("q", query)
        return http.read(Request.Builder().url(url.build()).build())
    }

    fun search(query: String): List<Release> {
        val items = Catalog.torznab(request(query))
        require(items.none { key in it.magnet || key in it.label })
        return items
    }

    fun check(): String =
        try {
            val doc = Jsoup.parse(request(null), "", Parser.xmlParser())
            if (
                doc.selectFirst("caps > searching > search[available=yes]") != null &&
                    doc.selectFirst("error") == null
            )
                "TamilMV search is ready in Jackett. Upstream availability can vary."
            else "Enable TamilMV in the Jackett dashboard and retry."
        } catch (e: Status) {
            when (e.status) {
                401,
                403 -> "Check the Jackett API key."
                404 -> "Add TamilMV in the Jackett dashboard."
                else -> "Jackett could not confirm TamilMV search. Retry later."
            }
        } catch (_: java.io.IOException) {
            "Start Jackett on this PC on port 9117 and retry."
        }
}
