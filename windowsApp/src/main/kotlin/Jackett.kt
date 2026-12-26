package house.movies

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

internal val jackettHttp = http.newBuilder().proxy(java.net.Proxy.NO_PROXY).build()

internal enum class JackettStatus(val message: String) {
    READY("TamilMV search is ready in Jackett. Upstream availability can vary."),
    KEY("Check the Jackett API key."),
    INDEXER("Add TamilMV in the Jackett dashboard and retry."),
    OFFLINE("Start Jackett on this PC on port 9117 and retry."),
    ERROR("Jackett could not confirm TamilMV search. Retry later."),
}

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
        return jackettHttp.read(Request.Builder().url(url.build()).build())
    }

    fun search(query: String): List<Release> {
        val items = Catalog.torznab(request(query))
        require(items.none { key in it.magnet || key in it.label })
        return items
    }

    fun check(): JackettStatus =
        try {
            val doc = Jsoup.parse(request(null), "", Parser.xmlParser())
            val error = doc.selectFirst("error")
            when {
                error?.attr("code") == "100" -> JackettStatus.KEY
                error?.attr("code") == "201" -> JackettStatus.INDEXER
                error != null -> JackettStatus.ERROR
                doc.selectFirst("caps > searching > search[available=yes]") != null ->
                    JackettStatus.READY
                else -> JackettStatus.INDEXER
            }
        } catch (e: Status) {
            when (e.status) {
                401,
                403 -> JackettStatus.KEY
                404 -> JackettStatus.INDEXER
                else -> JackettStatus.ERROR
            }
        } catch (_: java.io.IOException) {
            JackettStatus.OFFLINE
        }
}
