package house.movies

import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody

class UpdateTest {
    private fun client(body: (HttpUrl) -> ByteArray) =
        http
            .newBuilder()
            .addInterceptor { call ->
                Response.Builder()
                    .request(call.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body(call.request().url).toResponseBody())
                    .build()
            }
            .build()

    @Test
    fun discoveryAndDismissalOnlyReadReleaseMetadata() = runBlocking {
        for ((platform, ext) in listOf("windows" to "msi", "android" to "apk")) {
            val requests = mutableListOf<HttpUrl>()
            val mock = client { url ->
                requests.add(url)
                val asset =
                    "https://github.com/narenmicom/movie-downloader/releases/download/${platform}-v99.0.0/FamilyMovies-99.0.0.$ext"
                """[{"draft":false,"prerelease":false,"tag_name":"${platform}-v99.0.0",
                    "assets":[{"browser_download_url":"$asset"},{"browser_download_url":"$asset.sig"}]}]"""
                    .toByteArray()
            }
            val updates = AppUpdates(platform, mock)
            updates.check()
            assertEquals("99.0.0", updates.state.value.offer?.version)
            updates.later()
            assertNull(updates.state.value.offer)
            assertEquals("api.github.com", requests.single().host)
        }
    }

    @Test
    fun onlyVerifiedInstallersReplaceTheCachedFile() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val original = "synthetic installer".toByteArray()
        val signature =
            Signature.getInstance("SHA256withRSA").run {
                initSign(pair.private)
                update("family-movies/apk/1.2.3\n".toByteArray())
                update(original)
                Base64.getEncoder().encode(sign())
            }
        val offer = Upgrade("1.2.3", "https://example.com/sample.apk", "apk", pair.public)
        var content = original
        val mock = client { if (it.encodedPath.endsWith(".sig")) signature else content }
        val dir = Files.createTempDirectory("updates").toFile()
        try {
            val file = offer.installFile(dir, mock)
            assertContentEquals(original, file.readBytes())
            assertEquals(file, offer.installFile(dir, mock))
            assertFails { offer.copy(version = "1.2.4").installFile(dir, mock) }
            assertFails { offer.copy(extension = "msi").installFile(dir, mock) }
            content = "modified installer".toByteArray()
            assertFails { offer.installFile(dir, mock) }
            assertContentEquals(original, dir.listFiles()!!.single().readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }
}
