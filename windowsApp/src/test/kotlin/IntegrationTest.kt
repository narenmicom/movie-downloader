package house.movies

import java.net.ServerSocket
import java.nio.file.Files
import java.time.LocalDate
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.*
import okhttp3.mockwebserver.*

class IntegrationTest {
    private val dir = Files.createTempDirectory("movies-test").toFile()
    private val hash = "1".repeat(40)
    private val movie = Movie("1", "Sample (2025)")
    private val release =
        Release(movie, "Sample Tamil 720p 1 MB", "magnet:?xt=urn:btih:$hash&dn=Sample")

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    @Test
    fun sleepingDevicesGetMissedCompletionsOnce() {
        val transfer = Transfer(hash, "Sample", "uploading", 1.0, 0, 0, 1, "movie", "gen-1")
        val live =
            Snapshot(listOf(transfer, transfer.copy(generation = "", name = "Personal")), null)
        val empty = Snapshot(emptyList(), null)
        val tv =
            Store(dir).use { db ->
                fun pair(name: String) = db.identity(db.pair(Login(db.issue(), name))!!.token)
                val phone = pair("Phone")
                val tv = pair("TV")
                val revoked = pair("Removed")
                db.observe(live)
                db.manage(revoked)
                assertTrue(db.observe(live, revoked).completions!!.isEmpty())
                val keys = db.observe(live, phone).completions!!.keys
                assertEquals(setOf("$hash/gen-1"), keys)
                repeat(2) { db.acknowledge(phone, keys) }
                assertTrue(db.observe(live, phone).completions!!.isEmpty())
                assertTrue(db.observe(live, pair("New")).completions!!.isEmpty())
                tv
            }
        Store(dir).use { db ->
            val missed = db.observe(empty, tv)
            assertEquals(mapOf("$hash/gen-1" to "Sample"), missed.completions)
            db.acknowledge(tv, missed.completions!!.keys)
            assertTrue(db.observe(empty, tv).completions!!.isEmpty())
        }
    }

    @Test
    fun setupPreservesExistingSettings() {
        val file = dir.resolve("qBittorrent.ini")
        val old = "[Preferences]\r\nOther=unchanged\r\n"
        file.writeText(old)
        configureFreshProfile(file, "fixture")
        val configured = file.readText()
        assertContains(configured, "Address=127.0.0.1")
        assertContains(configured, "Other=unchanged")
        assertFalse(configured.contains("fixture"))
        assertEquals(old, dir.listFiles()!!.single { it.extension == "bak" }.readText())
        assertFails { configureFreshProfile(file, "replacement") }
        assertEquals(configured, file.readText())
    }

    @Test
    fun updateSelection() {
        val key =
            java.security.KeyPairGenerator.getInstance("RSA")
                .apply { initialize(2048) }
                .generateKeyPair()
                .public
        val url =
            "https://github.com/example/movies/releases/download/android-v0.2.0/FamilyMovies-0.2.0.apk"
        val data =
            """[{"draft":false,"prerelease":false,"tag_name":"android-v0.2.0","assets":[{"browser_download_url":"$url"},{"browser_download_url":"$url.sig"}]}]"""
        fun select(body: String) = upgrade(body, "example/movies", "android", "0.1.0", "apk", key)
        assertEquals(url, select(data)?.url)
        assertNull(select(data.replace(".sig", ".txt")))
        assertNull(select(data.replace("github.com", "example.com")))
        assertNull(select(data.replace("0.2.0", "0.0.9")))
    }

    @Test
    fun companionUsesPrivateIpv4Only() {
        val invalid =
            listOf("127.0.0.1", "0.0.0.0", "192.0.2.1", "::1").map {
                java.net.InetAddress.getByName(it)
            }
        assertNull(privateAddress(invalid))
        val home = java.net.InetAddress.getByName("192.168.1.2")
        assertEquals(home, privateAddress(invalid + home))
    }

    @Test
    fun jackettStatusAndFallback() {
        MockWebServer().use { mock ->
            mock.start()
            val local = Jackett("fixture-secret", mock.port)
            mock.enqueue(
                MockResponse()
                    .setBody("""<caps><searching><search available="yes"/></searching></caps>""")
            )
            assertEquals(JackettStatus.READY, local.check())
            val request = mock.takeRequest().requestUrl!!
            assertEquals("/api/v2.0/indexers/tamilmv/results/torznab/api", request.encodedPath)
            assertEquals("caps", request.queryParameter("t"))
            mock.enqueue(MockResponse().setResponseCode(401))
            assertEquals(JackettStatus.KEY, local.check())
            mock.enqueue(MockResponse().setBody("""<error description="fixture-secret"/>"""))
            assertEquals(JackettStatus.ERROR, local.check())
            mock.enqueue(MockResponse().setBody("<rss><channel/></rss>"))
            assertTrue(local.search("Sample").isEmpty())
            mock.enqueue(MockResponse().setResponseCode(503))
            assertFailsWith<Status> { local.search("Sample") }
            assertEquals(5, mock.requestCount)
        }
    }

    @Test
    fun catalog() {
        val page =
            """<div data-role="commentContent">Intro</div><div data-role="commentContent"><a href="magnet:?xt=urn:btih:${"b".repeat(40)}&amp;dn=%ZZ">Broken</a><a href="magnet:?dn=Sample+720p&amp;xt=urn:btih:$hash">Magnet</a></div>"""
        assertEquals("Sample 720p", Catalog.versions(movie, page).single().label)
        val hybrid = release.magnet + "&xt=urn:btmh:1220" + "a".repeat(64)
        val escaped = hybrid.replace("&", "&amp;")
        assertEquals(
            release.magnet,
            Catalog.versions(movie, "<a href='$escaped'>Sample</a>").single().magnet,
        )
        assertEquals(
            release.magnet,
            Catalog.torznab(
                    "<rss><channel><item><title>Sample</title><link>$escaped</link></item></channel></rss>"
                )
                .single()
                .magnet,
        )
        val renamed = release.copy(movie = movie.copy(title = "Different indexer formatting"))
        assertEquals(
            listOf(renamed),
            Catalog.matchingVersions(
                movie,
                listOf(renamed, release.copy(movie = Movie("2", "Another title"))),
            ),
        )

        assertEquals(
            movie,
            Catalog.latest("""<a href="/index.php?/forums/topic/1-sample/">Sample (2025)</a>""")
                .single(),
        )
        assertEquals(emptyList(), Catalog.topics("""{"results":[]}"""))
        assertFails { Catalog.topics("<html>Unavailable</html>") }
        assertEquals(
            movie,
            Catalog.topics("""{"results":[{"tid":1,"title":"Sample (2025)"}]}""").single(),
        )
        assertEquals(
            hash,
            Catalog.versions(movie, "<a href='${release.magnet}'>Sample</a>").single().hash,
        )
        assertEquals(
            hash,
            Catalog.torznab(
                    "<rss><channel><item><title>Sample</title><link>${release.magnet.replace("&","&amp;")}</link></item></channel></rss>"
                )
                .single()
                .hash,
        )
    }

    @Test
    fun signedMigrationAndInterruptedCutover() {
        val q = Qbit("http://127.0.0.1:1", "fixture", "fixture")
        Store(dir).use { a ->
            Store(dir.resolve("second").apply { mkdir() }).use { b ->
                val old = Server(a, q)
                val new = Server(b, q)
                val source = Link(a.pc, old.cert, "https://127.0.0.1:9443")
                val target = Link(b.pc, new.cert, "https://127.0.0.1:9444")
                val tv = a.pair(Login(a.issue(), "TV"))!!
                val id = a.authorize(tv.token)!!
                val revoked = a.pair(Login(a.issue(), "Old"))!!
                a.manage(a.identity(revoked.token))
                val add = Edit("movie/1", json.encodeToString(movie), 2, "local", "op")
                a.sync(id, Sync(a.pc, listOf(add)))
                val data = old.migration.snapshot(source, target)
                assertEquals(digest(json.encodeToString(data)), new.migration.stage(data))
                val proof = old.migration.freeze(data)
                assertFails { proof.copy(target = source).verify(old.cert) }
                assertFails { a.sync(id, Sync(a.pc)) }
                assertEquals(proof, old.migration.freeze(data))
                assertEquals(b.pc, Server(b, q).migration.activate(proof))
                assertEquals(b.pc, new.migration.activate(proof))
                assertNull(b.session(syncToken(revoked.token)))
                val session = b.session(syncToken(tv.token))!!
                assertEquals(id, b.sessionId(session.token))
                assertTrue(id in b.visitors())
                assertFalse(id in b.devices())
                assertEquals(add.value, b.sync(id, Sync(b.pc)).edits.single().value)
                val remove = add.copy(timestamp = 3, value = "", op = "remove")
                b.sync(id, Sync(b.pc, listOf(remove)))
                assertEquals("", b.sync(id, Sync(b.pc, listOf(add))).edits.single().value)
            }
        }
    }

    @Test
    fun incrementalSyncSurvivesRestartAndResetsAfterRestoreOrScopeChanges() {
        val add = Edit("movie/1", json.encodeToString(movie), 1, "local", "add")
        val remove = add.copy(value = "", timestamp = 2, op = "remove")
        val (owner, initial) =
            Store(dir).use { db ->
                val owner = db.identity(db.pair(Login(db.issue(), "phone"))!!.token)
                val full =
                    db.sync(
                        owner,
                        Sync(db.pc, listOf(add, add.copy(key = "movie/2", op = "other"))),
                    )
                assertFalse(full.delta)
                assertEquals(2, full.edits.size)
                db.backup()
                owner to requireNotNull(full.cursor)
            }
        Store(dir).use { db ->
            fun sync(cursor: SyncCursor?, vararg edits: Edit) =
                db.sync(owner, Sync(db.pc, edits.toList(), cursor = cursor))
            val idle = sync(initial)
            assertTrue(idle.delta)
            assertEquals(initial, idle.cursor)
            assertTrue(idle.edits.isEmpty())
            val deleted = sync(initial, remove)
            assertEquals("", deleted.edits.single().value)
            // The first response was lost. Replaying the edit must not advance the cursor.
            assertEquals(deleted, sync(initial, remove))
            assertEquals("remove", sync(deleted.cursor, add).edits.single().op)
            assertEquals(2, sync(null).edits.size)
            assertFalse(sync(initial.copy(revision = Long.MAX_VALUE)).delta)
            db.restore(db.backups().single())
            val restored = sync(deleted.cursor)
            assertFalse(restored.delta)
            assertEquals("add", restored.edits.single { it.key == add.key }.op)

            val tv = db.identity(db.pair(Login(db.issue(), "tv"))!!.token)
            db.sync(
                owner,
                Sync(db.pc, invite = tv, mode = "Keep in sync", values = mapOf("Audio" to "Tamil")),
            )
            db.sync(tv, Sync(db.pc, invite = owner, mode = "Accept"))
            val linked = sync(restored.cursor)
            assertFalse(linked.delta)
            assertEquals("Tamil", linked.edits.single { it.key == "Audio" }.value)
            db.sync(tv, Sync(db.pc, mode = "Disconnect"))
            val independent = sync(linked.cursor)
            assertFalse(independent.delta)
            assertTrue(independent.edits.all { it.key.startsWith("movie/") })
        }
    }

    @Test
    fun household() {
        var now = 100L
        Store(dir) { now }
            .use { db ->
                val pin = db.issue()
                now += 120001
                assertNull(db.pair(Login(pin, "expired")))
                val a = db.pair(Login(db.issue(), "phone"))!!
                val b = db.pair(Login(db.issue(), "tv"))!!
                val x = db.authorize(a.token)!!
                val y = db.authorize(b.token)!!
                assertFails { db.sync(x, Sync("wrong")) }
                val pref = mapOf("Audio" to "Tamil")
                db.sync(x, Sync(db.pc, invite = y, mode = "Keep in sync", values = pref))
                assertEquals(pref, db.sync(y, Sync(db.pc)).values)
                db.sync(y, Sync(db.pc, invite = x, mode = "Accept"))
                assertEquals("Tamil", db.sync(x, Sync(db.pc)).edits.single().value)
                val language = Edit("Audio", "Hindi", now + 10, "phone", "lang")
                val quality = Edit("Quality", "720p", now + 2, "tv", "quality")
                db.sync(x, Sync(db.pc, listOf(language)))
                val offline =
                    db.sync(
                        y,
                        Sync(
                            db.pc,
                            listOf(quality, language.copy(timestamp = now + 3, value = "Tamil")),
                        ),
                    )
                assertEquals("Hindi", offline.edits.single { it.key == "Audio" }.value)
                assertEquals(
                    "720p",
                    db.sync(x, Sync(db.pc)).edits.single { it.key == "Quality" }.value,
                )
                db.sync(y, Sync(db.pc, mode = "Disconnect"))
                db.sync(x, Sync(db.pc, invite = y, mode = "Copy once", values = pref))
                val copied = db.sync(y, Sync(db.pc, invite = x, mode = "Accept"))
                assertEquals("", copied.peer)
                assertEquals("Tamil", copied.edits.single { it.key == "Audio" }.value)
                val short = db.session(b.token)!!
                now += 600001
                assertNull(db.sessionId(short.token))
                repeat(9) { db.backup(LocalDate.of(2026, 1, it + 1)) }
                assertEquals(7, db.backups().size)
                db.manage(x)
                db.restore(db.backups().last())
                assertNull(db.authorize(a.token))
            }
    }

    @Test
    fun offlineRestartAndLostResponse() {
        var tags = ""
        var adds = 0
        var progress = 0.0
        var deleted = ""
        MockWebServer().use { fake ->
            fake.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val body =
                            when (request.requestUrl!!.encodedPath.substringAfter("/api/v2/")) {
                                "auth/login" ->
                                    return MockResponse()
                                        .setResponseCode(204)
                                        .addHeader("Set-Cookie", "SID=fixture; Path=/")
                                "torrents/info" ->
                                    if (tags == "") "[]"
                                    else
                                        """[{"hash":"$hash","name":"Example","tags":"$tags","added_on":1,"state":"downloading","progress":$progress,"dlspeed":5,"eta":8}]"""
                                "torrents/add" -> {
                                    adds++
                                    tags =
                                        request.body.readUtf8().lineSequence().first {
                                            it.startsWith(FAMILY)
                                        }
                                    """{"success_count":1,"failure_count":0}"""
                                }
                                "torrents/delete" -> {
                                    deleted = request.body.readUtf8()
                                    "Ok."
                                }
                                else -> return MockResponse().setResponseCode(404)
                            }
                        return MockResponse().setBody(body)
                    }
                }
            fake.start()
            val q = Qbit(fake.url("/").toString().trimEnd('/'), "demo", "demo") { 2000000 }
            val saved = Store(dir).use { json.encodeToString(Ticket(uid(), it.pc, release)) }
            Store(dir).use { db ->
                val t = json.decodeFromString<Ticket>(saved)
                val port = ServerSocket(0).use { it.localPort }
                val address = "https://127.0.0.1:$port"
                val api = Server(db, q)
                val engine = api.start("127.0.0.1", port)
                try {
                    assertEquals(api.cert, inspect(address))
                    assertFails {
                        Remote(address, "0".repeat(64))
                            .post<Login, Access>("pairings", Login("000000", "Test"))
                    }
                    val login = Login(db.issue(), "Phone")
                    val access = Remote(address, api.cert).post<Login, Access>("pairings", login)
                    assertNull(db.pair(login))
                    val client = Remote(address, api.cert, access.token)
                    client.post<Ticket, Result>("downloads", t) // discard acknowledgement
                    val transfer = client.post<Ticket, Result>("downloads", t).transfer!!
                    assertEquals("ok", db.submit(q, t.copy(id = uid()), "tv").code)
                    assertEquals(1, adds)
                    progress = 1.0
                    runBlocking {
                        withTimeout(5000) {
                            assertEquals("Completed", client.events().first().items.single().group)
                        }
                    }
                    assertEquals(
                        "Completed",
                        client.get<Snapshot>("downloads").items.single().group,
                    )
                    assertEquals(
                        "Duplicate",
                        db.submit(
                                q,
                                t.copy(
                                    id = uid(),
                                    release =
                                        release.copy(
                                            magnet = "magnet:?xt=urn:btih:" + "b".repeat(40)
                                        ),
                                ),
                                "tv",
                            )
                            .code,
                    )
                    val pending = client.get<Snapshot>("downloads").completions!!
                    assertEquals(1, pending.size)
                    client.post<Set<String>, Result>("completions", pending.keys)
                    assertTrue(client.get<Snapshot>("downloads").completions!!.isEmpty())
                    assertEquals("ok", q.act(Action(transfer, "Cancel", uid())).code)
                    assertContains(deleted, "deleteFiles=false")
                    val savedTags = tags
                    tags = "$FAMILY, gen-replacement"
                    assertNotEquals("ok", q.act(Action(transfer, "Delete", uid())).code)
                    assertContains(deleted, "deleteFiles=false")
                    tags = savedTags
                    assertEquals("ok", q.act(Action(transfer, "Delete", uid())).code)
                    assertContains(deleted, "deleteFiles=true")
                    deleted = "no action"
                    tags = "personal"
                    assertTrue(q.snapshot().items.isEmpty())
                    assertNotEquals("ok", q.submit(t).code)
                    assertNotEquals("ok", q.act(Action(transfer, "Delete", uid())).code)
                    assertEquals("no action", deleted)
                    tags = ""
                    assertEquals(
                        "Storage",
                        q.submit(t.copy(release = release.copy(label = "2 GB"))).code,
                    )
                    assertEquals(1, adds)
                    db.manage(db.identity(access.token))
                    assertEquals(
                        403,
                        assertFailsWith<Status> { client.get<Snapshot>("downloads") }.status,
                    )
                } finally {
                    engine.stop(100, 1000)
                }
            }
        }
    }
}
