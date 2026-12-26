package house.movies

import kotlinx.serialization.*
import kotlinx.serialization.json.*

val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}
const val WEEK = 604800000L
const val FAMILY = "family-movies-v1"
val hashPattern = Regex("[0-9a-f]{40}")

fun magnetHash(link: String): String {
    require(link.startsWith("magnet:?") && link.none { it.isWhitespace() })
    val params = link.substringAfter('?').split('&')
    require(params.all { it.substringBefore('=') in listOf("xt", "dn", "tr", "xl") })
    return params
        .single { it.startsWith("xt=") }
        .removePrefix("xt=urn:btih:")
        .lowercase()
        .also { require(hashPattern.matches(it)) }
}

@Serializable
data class Movie(val id: String, val title: String, val poster: String = "") {
    val year
        get() = Regex("""\b(?:19|20)\d{2}\b""").find(title)?.value.orEmpty()

    val name
        get() =
            title
                .replace(Regex("""^www\.\S+\s*[-–]?\s*""", RegexOption.IGNORE_CASE), "")
                .split(Regex("""\s*[\[(](?:19|20)\d{2}|\s+-\s+"""))
                .first()
                .trim()
                .ifEmpty { title }

    val key
        get() = if (year.isEmpty()) id else name.lowercase() + " " + year
}

val languages =
    listOf("Tamil", "Telugu", "Hindi", "Malayalam", "Kannada", "English", "Bengali", "Marathi")

@Serializable
data class Release(
    val movie: Movie,
    val label: String,
    val magnet: String,
    val seeds: Int? = null,
) {
    val hash
        get() = magnetHash(magnet)

    val quality
        get() =
            Regex("(?i)2160p|4k|1080p|720p|480p")
                .find(label)
                ?.value
                ?.lowercase()
                ?.replace("2160p", "4k")

    val audio
        get() = languages.filter { label.contains(it, true) }

    val subtitles
        get() = Regex("(?i)\\b(e?subs?|subtitles?|esub[s]?)\\b").containsMatchIn(label)

    val size
        get() =
            Regex("""(?i)(\d+(?:\.\d+)?)\s*([GM])i?B""").find(label)?.let {
                (it.groupValues[1].toDouble() *
                        if (it.groupValues[2].equals("G", true)) 1073741824 else 1048576)
                    .toLong()
            }
}

val choices =
    mapOf(
        "Selection" to listOf("Recommend", "Automatic", "Manual"),
        "Audio" to listOf("Any") + languages,
        "Quality" to listOf("Any", "720p", "1080p", "4k", "480p"),
        "Max GB" to listOf("Any", "1", "2", "3", "5", "8", "15"),
        "Subtitles" to listOf("Any", "Preferred", "Required"),
    )

typealias Prefs = Map<String, String>

fun Release.matches(p: Prefs): Boolean {
    fun wants(k: String) = p[k]?.takeUnless { it == "Any" }
    return wants("Audio")?.let { it in audio } != false &&
        wants("Quality")?.let { it == quality } != false &&
        wants("Max GB")?.let { size != null && size!! <= it.toLong() * 1073741824 } != false &&
        (p["Subtitles"] != "Required" || subtitles)
}

fun Release.rank(p: Prefs) =
    (if (matches(p)) 100 else 0) +
        (if (p["Audio"] in audio) 20 else 0) +
        (if (quality == p["Quality"]) 10 else 0) +
        (if (p["Subtitles"] == "Preferred" && subtitles) 5 else 0)

@Serializable
data class Ticket(
    val id: String,
    val pc: String,
    val release: Release,
    val confirmed: Boolean = false,
    val reason: String = "",
    val attempts: Int = 0,
    val next: Long = 0,
)

@Serializable
data class Transfer(
    val hash: String,
    val name: String,
    val state: String,
    val progress: Double,
    val speed: Long,
    val eta: Long,
    val added: Long,
    val movie: String,
    val generation: String,
) {
    val group
        get() =
            when {
                state in listOf("error", "missingFiles", "unknown") -> "Failed"
                progress >= 1 -> "Completed"
                state.startsWith("queued") -> "Queued"
                else -> "Active"
            }

    val paused
        get() = state.startsWith("paused") || state.startsWith("stopped")
}

@Serializable
data class Result(val code: String = "ok", val free: Long? = null, val transfer: Transfer? = null)

@Serializable
data class Snapshot(
    val items: List<Transfer>,
    val free: Long?,
    // Null means direct qBittorrent or a companion without durable completion delivery.
    val completions: Map<String, String>? = null,
)

private val videoTypes =
    setOf(
        "mkv",
        "mp4",
        "avi",
        "mov",
        "m4v",
        "webm",
        "mpeg",
        "mpg",
        "wmv",
        "flv",
        "ts",
        "m2ts",
        "mts",
        "vob",
        "ogv",
        "3gp",
        "divx",
        "asf",
        "rmvb",
        "mxf",
    )

fun isMovieFile(name: String) = name.substringAfterLast('.', "").lowercase() in videoTypes

fun folderComponent(value: String) =
    value.isNotBlank() &&
        value != "." &&
        value != ".." &&
        !value.endsWith('.') &&
        !value.endsWith(' ') &&
        value.none { it.code < 32 || it in "\\/:*?\"<>|" }

@Serializable data class MovieShare(val name: String, val prefix: List<String> = emptyList())

@Serializable
data class LibraryLocation(
    val folder: String = "",
    val share: MovieShare? = null,
    val free: Long? = null,
)

@Serializable
data class PcLibrary(
    val folder: String = "",
    val choices: List<String> = emptyList(),
    val free: Long? = null,
    val files: List<MovieFile> = emptyList(),
    val folders: List<String> = emptyList(),
)

@Serializable
data class MovieFile(val name: String, val folder: String, val size: Long, val id: String?)

private val separators = Regex("""[^\p{L}\p{M}\p{N}]+""")
private val yearToken = Regex("""(?:19|20)\d{2}""")

fun PcLibrary.matches(query: String): List<MovieFile> {
    val words = query.lowercase().split(separators).filter { it.isNotEmpty() }
    if (words.isEmpty()) return emptyList()
    val year = words.lastOrNull()?.takeIf { words.size > 1 && yearToken.matches(it) }
    val title = (if (year == null) words else words.dropLast(1)).joinToString(" ")
    return files.filter { file ->
        val name = file.name.substringBeforeLast('.').lowercase().replace(separators, " ")
        val years = name.split(' ').filter { yearToken.matches(it) }
        title in name && (year == null || years.isEmpty() || year in years)
    }
}

@Serializable data class Action(val transfer: Transfer, val command: String, val operation: String)

@Serializable data class Login(val pin: String, val name: String)

@Serializable data class Access(val pc: String, val token: String)

@Serializable
data class Edit(
    val key: String,
    val value: String,
    val timestamp: Long,
    val device: String,
    val op: String,
    val revision: Long = 0,
)

fun merge(old: Map<String, Edit>, changes: List<Edit>): Map<String, Edit> =
    (old.values + changes)
        .groupBy { it.key }
        .mapValues { (_, v) -> v.maxWith(compareBy(Edit::timestamp, Edit::device, Edit::op)) }

@Serializable data class SyncCursor(val epoch: String, val group: String, val revision: Long)

@Serializable
data class Sync(
    val pc: String,
    val edits: List<Edit> = emptyList(),
    val devices: Map<String, String> = emptyMap(),
    val invite: String = "",
    val mode: String = "",
    val values: Prefs = emptyMap(),
    val peer: String = "",
    val cursor: SyncCursor? = null,
    val delta: Boolean = false,
)

fun Ticket.failed(now: Long, auto: Boolean, why: String): Ticket =
    copy(
        reason = why,
        attempts = attempts + 1,
        next = if (auto && attempts < 3) now + 30000L * (1 shl attempts) else Long.MAX_VALUE,
    )

fun bytes(n: Long?) =
    if (n == null) "Unknown"
    else if (n < 1073741824) "${n/1048576} MB"
    else "${n/1073741824}.${n%1073741824*10/1073741824} GB"
