package house.movies

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.*
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import okhttp3.*

data class Upgrade(
    val version: String,
    val url: String,
    val extension: String,
    val publicKey: PublicKey,
) {
    fun installFile(dir: File, client: OkHttpClient = http): File {
        require(url.startsWith("https://"))
        val downloads =
            client
                .newBuilder()
                .followRedirects(true)
                .followSslRedirects(false)
                .callTimeout(10, TimeUnit.MINUTES)
                .readTimeout(45, TimeUnit.SECONDS)
                .build()
        val signature = downloads.read(Request.Builder().url("$url.sig").build())
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(publicKey)
        verifier.update("family-movies/$extension/$version\n".toByteArray())
        dir.mkdirs()
        val tmp = File.createTempFile("download", ".part", dir)
        try {
            downloads.newCall(Request.Builder().url(url).build()).execute().use { response ->
                require(response.isSuccessful && response.request.url.isHttps)
                val input = response.body!!.byteStream()
                tmp.outputStream().use { output ->
                    val buf = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        require(total <= 512L * 1024 * 1024)
                        verifier.update(buf, 0, n)
                        output.write(buf, 0, n)
                    }
                }
            }
            require(verifier.verify(Base64.getDecoder().decode(signature.trim())))
            val file = File(dir, "FamilyMovies-$version.$extension")
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return file
        } finally {
            tmp.delete()
        }
    }
}

private val releases by lazy {
    java.util.Properties().apply {
        checkNotNull(Upgrade::class.java.getResourceAsStream("/family-releases.properties")).use {
            load(it)
        }
    }
}

fun installedVersion(platform: String): String = releases.getProperty("${platform}Version")

fun checkUpgrade(platform: String, client: OkHttpClient = http): Upgrade? {
    val current = installedVersion(platform)
    val props = releases
    val repo =
        props.getProperty("repo").also {
            require(it.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")))
        }
    val key =
        KeyFactory.getInstance("RSA")
            .generatePublic(
                X509EncodedKeySpec(Base64.getDecoder().decode(props.getProperty("key")))
            )
    val data =
        client.read(
            Request.Builder()
                .url("https://api.github.com/repos/$repo/releases?per_page=100")
                .build()
        )
    val ext = if (platform == "android") "apk" else "msi"
    return upgrade(data, repo, platform, current, ext, key)
}

fun upgrade(
    data: String,
    repo: String,
    platform: String,
    current: String,
    ext: String,
    key: PublicKey,
): Upgrade? {
    fun version(v: String) = v.split('.').fold(0L) { n, p -> n * 100000 + p.toLong() }
    return json
        .parseToJsonElement(data)
        .jsonArray
        .mapNotNull { row ->
            val r = row.jsonObject
            if (r.str("draft") != "false" || r.str("prerelease") != "false") return@mapNotNull null
            val tag = r.str("tag_name")
            if (!Regex("""$platform-v\d{1,4}\.\d{1,4}\.\d{1,5}""").matches(tag))
                return@mapNotNull null
            val v = tag.substringAfter("-v")
            val url = "https://github.com/$repo/releases/download/$tag/FamilyMovies-$v.$ext"
            val urls =
                r.getValue("assets").jsonArray.map { it.jsonObject.str("browser_download_url") }
            if (version(v) > version(current) && url in urls && "$url.sig" in urls)
                Upgrade(v, url, ext, key)
            else null
        }
        .maxByOrNull { version(it.version) }
}

data class UpdateState(
    val offer: Upgrade? = null,
    val message: String = "",
    val busy: Boolean = false,
)

class AppUpdates(private val platform: String, private val client: OkHttpClient = http) {
    val version = installedVersion(platform)
    private val current = MutableStateFlow(UpdateState())
    val state = current.asStateFlow()

    suspend fun check() {
        if (state.value.busy || state.value.offer != null) return
        current.value = UpdateState(message = "Checking for updates…", busy = true)
        try {
            val offer = withContext(Dispatchers.IO) { checkUpgrade(platform, client) }
            current.value =
                if (offer != null) UpdateState(offer)
                else UpdateState(message = "You’re up to date.")
        } catch (e: Exception) {
            current.value = UpdateState(message = "Couldn’t check for updates. Try again later.")
            if (e is CancellationException) throw e
        }
    }

    fun later() {
        if (!state.value.busy) current.value = UpdateState()
    }

    suspend fun install(dir: File, open: (File) -> Unit) {
        val offer = state.value.offer ?: return
        if (state.value.busy) return
        current.value = UpdateState(offer, "Downloading and verifying the update…", true)
        try {
            val file = withContext(Dispatchers.IO) { offer.installFile(dir, client) }
            open(file)
            current.value = UpdateState()
        } catch (e: Exception) {
            current.value =
                UpdateState(offer, "Couldn’t download, verify or open the update. Try again.")
            if (e is CancellationException) throw e
        }
    }
}
