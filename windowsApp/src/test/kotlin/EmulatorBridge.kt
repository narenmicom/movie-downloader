package house.movies

import java.io.File
import java.nio.file.Files
import kotlin.test.*
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.mockwebserver.*

/** Only run against a disposable emulator with both APKs installed. */
class EmulatorBridge {
    @Test
    fun handoff() {
        org.junit.Assume.assumeNotNull(System.getenv("FAMILY_DISPOSABLE_AVD"))
        val serial = System.getenv("FAMILY_DISPOSABLE_AVD") ?: return
        require(serial.matches(Regex("emulator-[0-9]+")))
        fun adb(vararg args: String): String {
            val p =
                ProcessBuilder(listOf("adb", "-s", serial) + args).redirectErrorStream(true).start()
            val result = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0)
            return result
        }
        val dir = Files.createTempDirectory("bridge").toFile()
        try {
            Store(dir).use { store ->
                MockWebServer().use { fake ->
                    var adds = 0
                    var tags = ""
                    fake.dispatcher =
                        object : Dispatcher() {
                            override fun dispatch(request: RecordedRequest): MockResponse {
                                val response =
                                    when (
                                        request.requestUrl!!.encodedPath.substringAfter("/api/v2/")
                                    ) {
                                        "auth/login" -> "Ok."
                                        "torrents/info" ->
                                            if (tags.isEmpty()) "[]"
                                            else
                                                """[{"hash":"${"9".repeat(40)}","name":"Sample","tags":"$tags","added_on":2,"state":"uploading","progress":1.0,"dlspeed":0,"eta":0}]"""
                                        "torrents/add" -> {
                                            adds++
                                            tags =
                                                request.body.readUtf8().lineSequence().first {
                                                    it.startsWith(FAMILY)
                                                }
                                            "Ok."
                                        }
                                        else -> return MockResponse().setResponseCode(404)
                                    }
                                return MockResponse().setBody(response)
                            }
                        }
                    fake.start()
                    val profile = System.getenv("TEST_QB_TEMP")?.let { File(it) }
                    val q =
                        if (profile == null)
                            Qbit(fake.url("/").toString().trimEnd('/'), "sample", "sample") {
                                2000000
                            }
                        else {
                            require(profile.name.startsWith("fm-qb-"))
                            val port = profile.resolve("port").readText().toInt()
                            Qbit(
                                "http://127.0.0.1:$port",
                                "fixture",
                                profile.resolve("pass").readText(),
                                profile.resolve("sample").path,
                            ) {
                                profile.usableSpace
                            }
                        }
                    val movies = dir.canonicalFile.resolve("Movies").apply { mkdir() }
                    val large =
                        movies.resolve("Library.Sample.2026.mkv").apply { writeText("large") }
                    val small =
                        movies.resolve("nested/Library.Sample.2026.mkv").apply {
                            parentFile.mkdir()
                            writeText("one")
                        }
                    val library =
                        MovieLibrary("", listOf(movies), { MovieShare("Unavailable fixture") }) {}
                    val api = Server(store, q, library = library)
                    // A fresh certificate can be newer than the disposable emulator's clock.
                    val cert =
                        api.migration.ks.getCertificate("pc") as java.security.cert.X509Certificate
                    val waitMillis =
                        cert.notBefore.time - adb("shell", "date", "+%s").trim().toLong() * 1000
                    check(waitMillis < 60000) {
                        "Sync the emulator clock before running the handoff test."
                    }
                    if (waitMillis > 0) Thread.sleep(waitMillis + 1000)
                    val pin = store.issue()
                    fun phase(name: String) {
                        val out =
                            adb(
                                "shell",
                                "am",
                                "instrument",
                                "-w",
                                "-e",
                                "class",
                                "house.movies.HandoffTest",
                                "-e",
                                "phase",
                                name,
                                "-e",
                                "real",
                                (profile != null).toString(),
                                "-e",
                                "cert",
                                api.cert,
                                "-e",
                                "code",
                                pin,
                                "house.movies.test/androidx.test.runner.AndroidJUnitRunner",
                            )
                        check("OK (1 test)" in out) { out.replace(pin, "[redacted]") }
                    }
                    adb("reverse", "tcp:19443", "tcp:19443")
                    val server = api.start("127.0.0.1", 19443)
                    try {
                        phase("pair")
                        phase("sync")
                        phase("library")
                        assertFalse(large.exists())
                        assertEquals("one", small.readText())
                    } finally {
                        server.stop(100, 1000)
                    }
                    phase("offline")
                    val restarted =
                        Server(store, api.q, library = library).start("127.0.0.1", 19443)
                    try {
                        phase("restart")
                        if (profile == null) {
                            assertEquals(1, adds)
                            if (
                                adb("shell", "getprop", "ro.build.version.sdk").trim().toInt() >= 33
                            ) {
                                tags = ""
                                adb(
                                    "shell",
                                    "pm",
                                    "grant",
                                    "house.movies",
                                    "android.permission.POST_NOTIFICATIONS",
                                )
                                phase("wake")
                                val device = store.devices().keys.single()
                                assertTrue(
                                    store
                                        .observe(Snapshot(emptyList(), null), device)
                                        .completions!!
                                        .isEmpty()
                                )
                            }
                        } else {
                            val hash = q.snapshot().items.single().hash
                            require(hash == "a19ad1453211a99ce05bb35b9dc593555cde324c")
                            val sid =
                                http
                                    .newCall(
                                        Request.Builder()
                                            .url("${q.base}/api/v2/auth/login")
                                            .post(
                                                FormBody.Builder()
                                                    .add("username", "fixture")
                                                    .add(
                                                        "password",
                                                        profile.resolve("pass").readText(),
                                                    )
                                                    .build()
                                            )
                                            .build()
                                    )
                                    .execute()
                                    .use { it.header("Set-Cookie")!!.substringBefore(";") }
                            for (i in 0..20) {
                                if (q.snapshot().items.single().progress == 1.0) break
                                if (i % 4 == 0)
                                    http.read(
                                        Request.Builder()
                                            .url("${q.base}/api/v2/torrents/addPeers")
                                            .header("Cookie", sid)
                                            .post(
                                                FormBody.Builder()
                                                    .add("hashes", hash)
                                                    .add("peers", "127.0.0.1:59390")
                                                    .build()
                                            )
                                            .build()
                                    )
                                Thread.sleep(1000)
                            }
                            phase("completed")
                            assertEquals(
                                "Family Movies synthetic local test\n".repeat(3000),
                                profile.resolve("sample/FamilySample.txt").readText(),
                            )
                        }
                    } finally {
                        restarted.stop(100, 1000)
                    }
                }
            }
        } finally {
            adb("reverse", "--remove", "tcp:19443")
            dir.deleteRecursively()
        }
    }
}
