package house.movies

import java.io.*
import java.security.*
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlinx.serialization.json.*
import okhttp3.*

data class Upgrade(
    val version: String,
    val url: String,
    val extension: String,
    val publicKey: PublicKey,
) {
    fun installFile(dir: File): File {
        val downloads = http.newBuilder().followRedirects(true).build()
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
            check(tmp.renameTo(file))
            return file
        } finally {
            tmp.delete()
        }
    }
}

fun checkUpgrade(platform: String, current: String): Upgrade? {
    val props = java.util.Properties()
    val config =
        Upgrade::class.java.getResourceAsStream("/family-releases.properties") ?: return null
    config.use { props.load(it) }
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
        http.read(
            Request.Builder().url("https://api.github.com/repos/$repo/releases?per_page=50").build()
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
    fun version(v: String) = v.split('.').fold(0L) { n, p -> n * 10000 + p.toLong() }
    return json
        .parseToJsonElement(data)
        .jsonArray
        .mapNotNull { row ->
            val r = row.jsonObject
            if (r.str("draft") != "false" || r.str("prerelease") != "false") return@mapNotNull null
            val tag = r.str("tag_name")
            if (!Regex("""$platform-v\d{1,4}\.\d{1,4}\.\d{1,4}""").matches(tag))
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
