package house.movies

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import java.net.InetAddress
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.*
import okhttp3.tls.HeldCertificate

class Server(
    val store: Store,
    val q: Qbit,
    private val jackettKey: () -> String = { "" },
    private val library: MovieLibrary? = null,
) {
    private val ks =
        KeyStore.getInstance("PKCS12").apply {
            val file = store.dir.resolve("identity.p12")
            if (file.exists()) file.inputStream().use { load(it, charArrayOf()) }
            else {
                load(null, null)
                val held =
                    HeldCertificate.Builder()
                        .commonName("Family Movies")
                        .duration(3650, TimeUnit.DAYS)
                        .build()
                setKeyEntry("pc", held.keyPair.private, charArrayOf(), arrayOf(held.certificate))
                file.outputStream().use { store(it, charArrayOf()) }
            }
        }
    val cert = fingerprint(ks.getCertificate("pc") as java.security.cert.X509Certificate)
    val migration = Migration(store, cert, ks)

    fun start(hostname: String, number: Int) =
        embeddedServer(
                Netty,
                configure = {
                    sslConnector(ks, "pc", { charArrayOf() }, { charArrayOf() }) {
                        host = hostname
                        port = number
                    }
                },
            ) {
                install(WebSockets)
                // A transfer may finish and leave the list while every client is asleep.
                launch(Dispatchers.IO) {
                    while (isActive) {
                        delay(15000)
                        runCatching {
                            synchronized(q) {
                                q.login()
                                store.observe(q.snapshot())
                            }
                        }
                    }
                }
                routing {
                    webSocket("/v1/downloads/events") {
                        val remote = InetAddress.getByName(call.request.local.remoteHost)
                        if (!remote.isSiteLocalAddress && !remote.isLoopbackAddress)
                            return@webSocket
                        val token =
                            call.request.headers["Authorization"].orEmpty().removePrefix("Bearer ")
                        while (isActive) {
                            val id = store.sessionId(token) ?: break
                            if (id in store.visitors() || store.active(id) == null) break
                            val snapshot =
                                withContext(Dispatchers.IO) {
                                    synchronized(q) {
                                        q.login()
                                        store.observe(q.snapshot(), id)
                                    }
                                }
                            if (store.active(id) == null) break
                            send(Frame.Text(json.encodeToString(snapshot)))
                            delay(2500)
                        }
                    }
                    suspend fun ApplicationCall.runApi(path: String) {
                        val remote = InetAddress.getByName(request.local.remoteHost)
                        if (!remote.isSiteLocalAddress && !remote.isLoopbackAddress)
                            return respond(HttpStatusCode.Forbidden)
                        try {
                            val body =
                                if (request.httpMethod == HttpMethod.Post) {
                                    require(
                                        request.contentType().match(ContentType.Application.Json)
                                    )
                                    require((request.contentLength() ?: -1L) in 1..1048576)
                                    receiveText()
                                } else ""
                            if (path == "pairings") {
                                val access =
                                    store.pair(json.decodeFromString(body))
                                        ?: return respond(HttpStatusCode.Forbidden)
                                return respondText(
                                    json.encodeToString(access),
                                    ContentType.Application.Json,
                                )
                            }
                            if (path == "handoff")
                                return respondText(
                                    store.read("incoming") ?: "null",
                                    ContentType.Application.Json,
                                )
                            val token =
                                request.headers["Authorization"].orEmpty().removePrefix("Bearer ")
                            if (path == "sessions") {
                                val access =
                                    store.session(token) ?: return respond(HttpStatusCode.Forbidden)
                                return respondText(
                                    json.encodeToString(access),
                                    ContentType.Application.Json,
                                )
                            }
                            val id =
                                store.sessionId(token)
                                    ?: return respond(HttpStatusCode.Unauthorized)
                            if (
                                store.active(id) == null ||
                                    (id in store.visitors() && path != "sync")
                            )
                                return respond(HttpStatusCode.Forbidden)
                            val data =
                                withContext(Dispatchers.IO) {
                                    when (path) {
                                        "library/location" ->
                                            json.encodeToString(checkNotNull(library).location())
                                        "library" ->
                                            json.encodeToString(checkNotNull(library).list())
                                        "library/delete" ->
                                            json.encodeToString(
                                                checkNotNull(library)
                                                    .delete(json.decodeFromString(body))
                                            )
                                        "library/folder" -> {
                                            val movies = checkNotNull(library)
                                            movies.choose(json.decodeFromString(body))
                                            json.encodeToString(movies.list())
                                        }
                                        "completions" ->
                                            json.encodeToString(
                                                store.acknowledge(id, json.decodeFromString(body))
                                            )
                                        "export" -> {
                                            val links = json.decodeFromString<List<Link>>(body)
                                            json.encodeToString(
                                                migration.snapshot(links.first(), links.last())
                                            )
                                        }
                                        "stage" ->
                                            json.encodeToString(
                                                migration.stage(json.decodeFromString(body))
                                            )
                                        "freeze" ->
                                            json.encodeToString(
                                                migration.freeze(json.decodeFromString(body))
                                            )
                                        "activate" ->
                                            json.encodeToString(
                                                migration.activate(json.decodeFromString(body))
                                            )
                                        "sync" ->
                                            json.encodeToString(
                                                store.sync(id, json.decodeFromString(body))
                                            )
                                        "search" ->
                                            json.encodeToString(
                                                Jackett(jackettKey())
                                                    .search(json.decodeFromString(body))
                                            )
                                        "capabilities" ->
                                            json.encodeToString(
                                                mapOf(
                                                    "pc" to store.pc,
                                                    "jackett" to
                                                        jackettKey().isNotBlank().toString(),
                                                    "api" to "1",
                                                    "needsFolder" to
                                                        (library?.needsFolder == true).toString(),
                                                )
                                            )
                                        "receipt" ->
                                            store.read("request/$id/${parameters["id"]}") ?: "{}"
                                        else ->
                                            synchronized(q) {
                                                q.login()
                                                when (path) {
                                                    "list" ->
                                                        json.encodeToString(
                                                            store.observe(q.snapshot(), id)
                                                        )
                                                    "downloads" ->
                                                        json.encodeToString(
                                                            store.submit(
                                                                q,
                                                                json.decodeFromString(body),
                                                                id,
                                                            )
                                                        )
                                                    else -> {
                                                        val action =
                                                            json.decodeFromString<Action>(body)
                                                        require(
                                                            action.transfer.hash == parameters["id"]
                                                        )
                                                        json.encodeToString(store.act(q, action))
                                                    }
                                                }
                                            }
                                    }
                                }
                            respondText(data, ContentType.Application.Json)
                        } catch (e: Status) {
                            if (e.status in listOf(429, 503) && e.retryAt > 0) {
                                val remaining =
                                    (e.retryAt - System.currentTimeMillis()).coerceAtLeast(0)
                                response.headers.append(
                                    HttpHeaders.RetryAfter,
                                    (remaining / 1000 + if (remaining % 1000 > 0) 1 else 0)
                                        .toString(),
                                )
                                respond(HttpStatusCode.fromValue(e.status))
                            } else respond(HttpStatusCode.ServiceUnavailable)
                        } catch (_: IllegalArgumentException) {
                            respond(HttpStatusCode.BadRequest)
                        } catch (_: Exception) {
                            respond(HttpStatusCode.ServiceUnavailable)
                        }
                    }
                    route("/v1") {
                        for (path in
                            listOf(
                                "library/delete",
                                "library/folder",
                                "export",
                                "stage",
                                "freeze",
                                "activate",
                                "completions",
                                "pairings",
                                "sessions",
                                "sync",
                                "search",
                                "downloads",
                            )) post(path) { call.runApi(path) }
                        get("library/location") { call.runApi("library/location") }
                        get("library") { call.runApi("library") }
                        get("handoff") { call.runApi("handoff") }
                        get("capabilities") { call.runApi("capabilities") }
                        get("downloads") { call.runApi("list") }
                        get("requests/{id}") { call.runApi("receipt") }
                        post("downloads/{id}/actions") { call.runApi("actions") }
                    }
                }
            }
            .start(wait = false)
}
