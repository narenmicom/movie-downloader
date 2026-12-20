package house.movies

import java.io.File
import kotlin.test.*
import okhttp3.*

class LocalOnlyTest {
    @Test
    fun isolatedTransfer() {
        org.junit.Assume.assumeNotNull(System.getenv("TEST_QB_TEMP"))
        val root = File(System.getenv("TEST_QB_TEMP") ?: return)
        require(root.name.startsWith("fm-qb-"))
        val port = root.resolve("port").readText().toInt()
        val url = "http://127.0.0.1:$port"
        val pass = root.resolve("pass").readText()
        val q = Qbit(url, "fixture", pass, root.resolve("sample").path) { root.usableSpace }
        q.login()
        val hash = "a19ad1453211a99ce05bb35b9dc593555cde324c"
        val r =
            Release(
                Movie("77", "Family sample (2026)"),
                "FamilySample.txt",
                "magnet:?xt=urn:btih:$hash&dn=FamilySample.txt",
            )
        val t = Ticket(uid(), "fixture", r)
        val initial = q.submit(t).transfer!!
        assertEquals(initial.generation, q.submit(t).transfer!!.generation)
        assertEquals("ok", q.act(Action(initial, "Pause", uid())).code)
        Thread.sleep(400)
        assertEquals("ok", q.act(Action(initial, "Resume", uid())).code)
        val sid =
            http
                .newCall(
                    Request.Builder()
                        .url("$url/api/v2/auth/login")
                        .post(
                            FormBody.Builder()
                                .add("username", "fixture")
                                .add("password", pass)
                                .build()
                        )
                        .build()
                )
                .execute()
                .use { it.header("Set-Cookie")!!.substringBefore(";") }
        for (i in 0..25) {
            if (q.snapshot().items.single().progress == 1.0) break
            if (i % 4 == 0)
                http.read(
                    Request.Builder()
                        .url("$url/api/v2/torrents/addPeers")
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
        assertEquals("Completed", q.snapshot().items.single().group)
        assertEquals(
            "Family Movies synthetic local test\n".repeat(3000),
            root.resolve("sample/FamilySample.txt").readText(),
        )
        assertEquals("ok", q.act(Action(initial, "Cancel", uid())).code)
        Thread.sleep(400)
        assertTrue(root.resolve("sample/FamilySample.txt").exists())
        assertTrue(q.snapshot().items.isEmpty())
    }
}
