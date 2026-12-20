package house.movies

import java.security.*
import java.security.cert.*
import javax.net.ssl.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.serialization.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

fun fingerprint(cert: X509Certificate) =
    MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02X".format(it) }

fun inspect(address: String): String {
    require(address.startsWith("https://"))
    var seen = ""
    // Abort the TLS handshake before sending any application data.
    val probe = pinned {
        seen = fingerprint(it)
        false
    }
    runCatching { probe.read(Request.Builder().url(address).build()) }
    return seen.also { require(it.isNotEmpty()) }
}

private fun pinned(accept: (X509Certificate) -> Boolean): OkHttpClient {
    val tm =
        object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()

            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String): Unit =
                throw CertificateException()

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                chain.first().checkValidity()
                if (!accept(chain.first())) throw CertificateException()
            }
        }
    val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), SecureRandom()) }
    return http
        .newBuilder()
        .sslSocketFactory(tls.socketFactory, tm)
        .hostnameVerifier { _, session ->
            accept(session.peerCertificates.first() as X509Certificate)
        }
        .build()
}

class Remote(val base: String, cert: String, val token: String = "") {
    init {
        require(base.startsWith("https://") && cert.length == 64)
    }

    private val client = pinned { fingerprint(it) == cert }

    companion object {
        private val sessions = java.util.concurrent.ConcurrentHashMap<String, String>()
    }

    private val cacheKey =
        cert + MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).contentToString()

    private fun renew(): String {
        val session = json.decodeFromString<Access>(send("sessions", "{}", token)).token
        sessions[cacheKey] = session
        return session
    }

    fun call(path: String, payload: String? = null): String {
        if (path == "pairings" || path == "handoff") return send(path, payload, "")
        val session = sessions[cacheKey] ?: renew()
        return try {
            send(path, payload, session)
        } catch (e: Status) {
            if (e.status != 401) throw e
            send(path, payload, renew())
        }
    }

    fun events(): Flow<Snapshot> =
        callbackFlow<Snapshot> {
                val session = renew()
                val request =
                    Request.Builder()
                        .url("$base/v1/downloads/events")
                        .header("Authorization", "Bearer $session")
                        .build()
                val socket =
                    client.newWebSocket(
                        request,
                        object : WebSocketListener() {
                            override fun onMessage(webSocket: WebSocket, text: String) {
                                runCatching { trySend(json.decodeFromString<Snapshot>(text)) }
                                    .onFailure { close(it) }
                            }

                            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                                close()
                            }

                            override fun onClosing(
                                webSocket: WebSocket,
                                code: Int,
                                reason: String,
                            ) {
                                close()
                            }

                            override fun onFailure(
                                webSocket: WebSocket,
                                t: Throwable,
                                response: Response?,
                            ) {
                                close(t)
                            }
                        },
                    )
                awaitClose { socket.cancel() }
            }
            .conflate()

    private fun send(path: String, payload: String?, credential: String): String {
        val r =
            Request.Builder().url("$base/v1/$path").header("Authorization", "Bearer $credential")
        if (payload != null) r.post(payload.toRequestBody("application/json".toMediaType()))
        return client.read(r.build())
    }

    inline fun <reified T> get(path: String): T = json.decodeFromString(call(path))

    inline fun <reified T, reified R> post(path: String, value: T): R =
        json.decodeFromString(call(path, json.encodeToString(value)))
}

@Serializable data class Link(val pc: String, val cert: String, val url: String)

@Serializable
data class Household(val source: Link, val target: Link, val records: Map<String, String>)

@Serializable
data class Handoff(
    val source: Link,
    val target: Link,
    val digest: String,
    val certificate: String,
    val signature: String = "",
)

fun digest(value: String) =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") {
        "%02x".format(it)
    }

fun syncToken(token: String) = digest("sync-only/$token")

fun Handoff.bytesToSign() = json.encodeToString(copy(signature = "")).toByteArray()

fun Handoff.verify(expected: String) {
    val cert =
        CertificateFactory.getInstance("X.509")
            .generateCertificate(java.util.Base64.getDecoder().decode(certificate).inputStream())
            as X509Certificate
    require(source.cert == expected && fingerprint(cert) == expected)
    val verifier = Signature.getInstance("SHA256withECDSA")
    verifier.initVerify(cert)
    verifier.update(bytesToSign())
    require(verifier.verify(java.util.Base64.getDecoder().decode(signature)))
}
