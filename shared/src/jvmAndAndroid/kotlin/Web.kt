package house.movies

import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.*
import okhttp3.*

val http =
    OkHttpClient.Builder()
        .addInterceptor(RetryAfter())
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .connectTimeout(4, TimeUnit.SECONDS)
        .build()

class Status(val status: Int, val retryAt: Long = 0) : IOException("HTTP $status")

fun OkHttpClient.read(req: Request): String =
    newCall(req).execute().use {
        if (!it.isSuccessful) throw Status(it.code)
        it.body!!.string()
    }

fun uid() = UUID.randomUUID().toString()

fun movieTag(movie: Movie) = "fm-" + UUID.nameUUIDFromBytes(movie.key.toByteArray())

fun JsonObject.str(k: String) = getValue(k).jsonPrimitive.content

class Qbit(
    val base: String,
    private val user: String,
    private val password: String,
    private val folder: String = "",
    private val libraryFolder: (() -> java.io.File?)? = null,
    private val space: (() -> Long)? = null,
) {
    private var cookie = ""

    private fun request(path: String) =
        Request.Builder()
            .url("$base/api/v2/$path")
            .header("Referer", "$base/")
            .header("Cookie", cookie)

    private var authenticatedUntil = 0L

    fun login() {
        if (System.currentTimeMillis() < authenticatedUntil) return
        http
            .newCall(
                request("auth/login")
                    .post(
                        FormBody.Builder().add("username", user).add("password", password).build()
                    )
                    .build()
            )
            .execute()
            .use {
                if (!it.isSuccessful || (it.code != 204 && it.body?.string()?.trim() != "Ok."))
                    throw Status(401)
                authenticatedUntil = System.currentTimeMillis() + 60000
                cookie = it.header("Set-Cookie")?.substringBefore(';').orEmpty()
            }
    }

    private fun get(path: String) = json.parseToJsonElement(http.read(request(path).build()))

    private fun transfers(filter: String = "tag=$FAMILY") =
        get("torrents/info?$filter").jsonArray.map { row ->
            val o = row.jsonObject
            val tags = o.str("tags").split(',').map(String::trim)
            val family = FAMILY in tags
            Transfer(
                o.str("hash"),
                if (family) o.str("name") else "",
                o.str("state"),
                o.str("progress").toDouble(),
                o.str("dlspeed").toLong(),
                o.str("eta").toLong(),
                o.str("added_on").toLong(),
                tags.firstOrNull { it.startsWith("fm-") }.orEmpty(),
                if (family) tags.firstOrNull { it.startsWith("gen-") } ?: FAMILY else "",
            )
        }

    private fun find(hash: String): Transfer? {
        require(hashPattern.matches(hash))
        return transfers("hashes=$hash").singleOrNull { it.hash == hash }
    }

    private fun free() =
        if (libraryFolder != null) libraryFolder.invoke()?.usableSpace
        else
            space?.invoke()
                ?: get("sync/maindata?rid=0")
                    .jsonObject["server_state"]
                    ?.jsonObject
                    ?.get("free_space_on_disk")
                    ?.jsonPrimitive
                    ?.longOrNull
                    ?.takeIf { it >= 0 }

    fun snapshot() = Snapshot(transfers().filter { it.generation.isNotEmpty() }, free())

    fun submit(ticket: Ticket): Result {
        val r = ticket.release
        find(r.hash)?.let {
            return if (it.generation.isEmpty()) Result("Personal torrent already exists")
            else Result(transfer = it)
        }
        val tag = movieTag(r.movie)
        if (!ticket.confirmed)
            transfers()
                .firstOrNull { it.generation.isNotEmpty() && it.movie == tag }
                ?.let {
                    return Result("Duplicate", transfer = it)
                }
        val destination = libraryFolder?.invoke()
        if (libraryFolder != null && destination == null) return Result("Folder")
        val savePath = destination?.path ?: folder
        val available = destination?.usableSpace ?: free()
        if (available != null && (r.size ?: 0) > available) return Result("Storage", available)
        val body =
            MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("urls", r.magnet)
                .addFormDataPart("tags", "$FAMILY,$tag,gen-${uid()}")
        if (savePath.isNotBlank())
            body.addFormDataPart("savepath", savePath).addFormDataPart("autoTMM", "false")
        val response = http.read(request("torrents/add").post(body.build()).build()).trim()
        // qBittorrent 5.2 reports counts as JSON. An ambiguous acknowledgement still needs a hash
        // lookup.
        val failed =
            runCatching {
                    json
                        .parseToJsonElement(response)
                        .jsonObject["failure_count"]
                        ?.jsonPrimitive
                        ?.int
                }
                .getOrNull()
        if (response == "Fails." || (failed ?: 0) > 0) return Result("Rejected")
        val added = find(r.hash) ?: return Result("Pending")
        return if (added.generation.isEmpty()) Result("Personal torrent already exists")
        else Result(transfer = added)
    }

    fun act(a: Action): Result {
        val t = find(a.transfer.hash) ?: return Result("No longer available")
        if (
            t.generation.isEmpty() ||
                t.generation != a.transfer.generation ||
                t.added != a.transfer.added
        )
            return Result("Ownership changed")
        val path =
            when (a.command) {
                "Pause" -> "stop"
                "Resume" -> "start"
                "Cancel",
                "Delete" -> "delete"
                else -> error("Unknown command")
            }
        val body = FormBody.Builder().add("hashes", t.hash)
        if (path == "delete") body.add("deleteFiles", (a.command == "Delete").toString())
        http.read(request("torrents/$path").post(body.build()).build())
        return Result()
    }
}
