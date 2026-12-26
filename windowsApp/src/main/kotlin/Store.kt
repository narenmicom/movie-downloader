package house.movies

import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.DriverManager
import java.time.LocalDate
import kotlinx.serialization.*

@Serializable
data class Device(
    val name: String,
    val last: Long,
    val revoked: Boolean = false,
    val syncVerifier: String = "",
)

@Serializable data class Invitation(val from: String, val mode: String, val values: Prefs)

@Serializable private data class Completion(val title: String, val waiting: Set<String>)

@Serializable data class Receipt(val request: Ticket, val result: Result? = null)

class Store(val dir: File, val clock: () -> Long = System::currentTimeMillis) : AutoCloseable {
    private val db =
        DriverManager.getConnection("jdbc:sqlite:${dir.resolve("family.db").absolutePath}")

    init {
        db.createStatement().use {
            it.execute("CREATE TABLE IF NOT EXISTS records(k TEXT PRIMARY KEY,v TEXT NOT NULL)")
        }
    }

    @Synchronized
    fun put(key: String, value: String) {
        db.prepareStatement("INSERT OR REPLACE INTO records VALUES(?,?)").use {
            it.setString(1, key)
            it.setString(2, value)
            it.executeUpdate()
        }
    }

    @Synchronized
    fun read(key: String): String? =
        db.prepareStatement("SELECT v FROM records WHERE k=?").use {
            it.setString(1, key)
            it.executeQuery().use { rows -> if (rows.next()) rows.getString(1) else null }
        }

    inline fun <reified T> load(key: String): T? = read(key)?.let { json.decodeFromString<T>(it) }

    inline fun <reified T> save(key: String, data: T) = put(key, json.encodeToString(data))

    val pc = read("pc") ?: uid().also { put("pc", it) }

    fun devices() = load<Map<String, Device>>("devices").orEmpty()

    fun visitors() = load<Map<String, Device>>("visitors").orEmpty()

    @Synchronized fun roster() = devices() + visitors()

    @Synchronized
    fun transaction(block: () -> Unit) {
        db.autoCommit = false
        try {
            block()
            db.commit()
        } catch (e: Exception) {
            db.rollback()
            throw e
        } finally {
            db.autoCommit = true
        }
    }

    private var pin = ""
    private var until = 0L
    private var attempts = 0

    @Synchronized
    fun issue(): String {
        attempts = 5
        until = clock() + 120000
        pin = SecureRandom().nextInt(1000000).toString().padStart(6, '0')
        return pin
    }

    @Synchronized fun valid() = clock() < until && attempts > 0

    @Synchronized
    fun pair(login: Login): Access? {
        if (!valid() || attempts-- <= 0 || login.pin != pin) return null
        attempts = 0
        val token = uid() + uid()
        save(
            "devices",
            devices() +
                (identity(token) to
                    Device(login.name.take(48), clock(), syncVerifier = identity(syncToken(token)))),
        )
        return Access(pc, token)
    }

    fun identity(token: String) =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") {
            "%02x".format(it)
        }

    private val sessions = mutableMapOf<String, Pair<String, Long>>()

    @Synchronized
    fun session(token: String): Access? {
        val id =
            authorize(token)
                ?: visitors()
                    .entries
                    .firstOrNull { it.value.syncVerifier == identity(token) && !it.value.revoked }
                    ?.key
                ?: return null
        sessions.entries.removeIf { it.value.second <= clock() }
        val access = Access(pc, uid() + uid())
        sessions[identity(access.token)] = id to clock() + 600000
        return access
    }

    @Synchronized
    fun sessionId(token: String): String? {
        val (id, end) = sessions[identity(token)] ?: return null
        return if (clock() >= end) null else id
    }

    @Synchronized fun authorize(token: String): String? = active(identity(token))

    @Synchronized
    fun active(id: String): String? {
        val device = roster()[id]?.takeUnless { it.revoked } ?: return null
        if (clock() - device.last > 30000 && id in devices())
            save("devices", devices() + (id to device.copy(last = clock())))
        return id
    }

    @Synchronized
    fun manage(id: String, name: String? = null) {
        val visitor = id in visitors()
        val d = roster().getValue(id)
        save(
            if (visitor) "visitors" else "devices",
            (if (visitor) visitors() else devices()) +
                (id to if (name == null) d.copy(revoked = true) else d.copy(name = name)),
        )
    }

    private fun completions() = load<Map<String, Completion>>("completions").orEmpty()

    @Synchronized
    fun observe(snapshot: Snapshot, recipient: String? = null): Snapshot {
        val paired = devices().filterValues { !it.revoked }.keys
        val old = completions()
        val finished =
            snapshot.items
                .filter { it.generation.isNotEmpty() && it.group == "Completed" }
                .associateBy { "${it.hash}/${it.generation}" }
        val next =
            old.mapValues { (_, event) -> event.copy(waiting = event.waiting.intersect(paired)) }
                .filterValues { it.waiting.isNotEmpty() }
                .toMutableMap()
        for ((key, t) in finished) {
            // Retain an acknowledged marker while qBittorrent still returns this generation.
            next.putIfAbsent(
                key,
                if (key in old) Completion("", emptySet()) else Completion(t.name, paired),
            )
        }
        if (next != old) save("completions", next)
        val pending =
            next
                .filterValues { recipient in it.waiting }
                .entries
                .take(100)
                .associate { it.key to it.value.title }
        return snapshot.copy(completions = pending)
    }

    @Synchronized
    fun acknowledge(id: String, keys: Set<String>): Result {
        require(keys.size <= 100 && devices()[id]?.revoked == false)
        val old = completions()
        val next =
            old.mapValues { (k, event) ->
                if (k in keys) event.copy(waiting = event.waiting - id) else event
            }
        if (next != old) save("completions", next)
        return Result()
    }

    @Synchronized
    fun submit(q: Qbit, t: Ticket, owner: String): Result {
        require(t.pc == pc && t.id.length == 36)
        val key = "request/$owner/${t.id}"
        val receipt = load<Receipt>(key)
        if (receipt != null) {
            if (receipt.request.release != t.release) return Result("Request conflict")
            receipt.result?.let {
                return it
            }
        }
        save(key, Receipt(t))
        val result = q.submit(t)
        if (result.code == "ok") save(key, Receipt(t, result))
        return result
    }

    @Synchronized
    fun act(q: Qbit, action: Action): Result {
        val key = "action/${action.operation}"
        if (read(key) != null) return Result("Refresh to verify action")
        put(key, "reserved")
        return q.act(action)
    }

    @Synchronized
    fun sync(id: String, s: Sync): Sync {
        require(s.pc == pc)
        require(read("outgoing") == null)
        if (read("stage") != null && read("incoming") == null)
            require(s.edits.isEmpty() && s.mode.isEmpty())
        val names = roster().filterValues { !it.revoked }.mapValues { it.value.name }
        require(id in names)
        val offers = load<Map<String, Invitation>>("offers").orEmpty().toMutableMap()
        val links = load<Map<String, String>>("links").orEmpty().toMutableMap()
        val offer = offers[id]?.takeIf { it.from in names }
        val previous = load<Map<String, Edit>>("house").orEmpty()
        var changes = previous
        fun disconnect(device: String) {
            links.remove(device)?.let { links.remove(it) }
        }
        when (s.mode) {
            "Copy once",
            "Keep in sync" -> {
                require(
                    s.invite in names &&
                        s.invite != id &&
                        s.values.all { it.value in choices.getValue(it.key) }
                )
                offers[s.invite] = Invitation(id, s.mode, s.values)
            }
            "Accept",
            "Decline" ->
                if (offer != null && offer.from == s.invite) {
                    offers.remove(id)
                    if (s.mode == "Accept") {
                        disconnect(id)
                        if (offer.mode == "Keep in sync") {
                            disconnect(offer.from)
                            links[id] = offer.from
                            links[offer.from] = id
                        }
                        val group = listOfNotNull(id, links[id]).sorted().joinToString("-")
                        changes =
                            merge(
                                changes,
                                offer.values.map { (k, v) ->
                                    Edit("$group/$k", v, clock(), id, uid())
                                },
                            )
                    }
                }
            "Disconnect" -> disconnect(id)
        }
        val peer = links[id]?.takeIf { it in names }
        val group = listOfNotNull(id, peer).sorted().joinToString("-")
        val incoming =
            s.edits.map { e ->
                require(e.timestamp <= clock() + 300000)
                if (e.key.startsWith("movie/")) {
                    if (e.value.isNotEmpty())
                        require(
                            json.decodeFromString<Movie>(e.value).poster.let {
                                it.isEmpty() || it.startsWith("$SOURCE/")
                            }
                        )
                    e.copy(device = id, revision = 0)
                } else {
                    require(e.value in choices.getValue(e.key))
                    e.copy(key = "$group/${e.key}", device = id, revision = 0)
                }
            }
        changes = merge(changes, incoming)
        val lastRevision = previous.values.maxOfOrNull { it.revision } ?: 0
        val revision = if (changes == previous) lastRevision else lastRevision + 1
        val savedEpoch = read("sync-epoch")
        val epoch = savedEpoch ?: uid()
        transaction {
            if (savedEpoch == null) put("sync-epoch", epoch)
            if (changes != previous) {
                changes =
                    changes.mapValues { (k, e) ->
                        if (previous[k] == e) e else e.copy(revision = revision)
                    }
                save("house", changes)
            }
            save("links", links)
            save("offers", offers)
        }
        val since =
            s.cursor?.takeIf {
                it.epoch == epoch && it.group == group && it.revision in 0..lastRevision
            }
        // Echo authoritative values for submitted keys even if an offline edit lost a conflict.
        val submitted = incoming.mapTo(mutableSetOf()) { it.key }
        val pending = offers[id]?.takeIf { it.from in names }
        return Sync(
            pc,
            changes.values
                .filter { it.key.startsWith("movie/") || it.key.startsWith("$group/") }
                .filter { since == null || it.revision > since.revision || it.key in submitted }
                .map { it.copy(key = it.key.removePrefix("$group/")) },
            names - id,
            pending?.from.orEmpty(),
            pending?.mode.orEmpty(),
            pending?.values.orEmpty(),
            peer.orEmpty(),
            cursor = SyncCursor(epoch, group, revision),
            delta = since != null,
        )
    }

    fun backups() =
        dir.listFiles()
            .orEmpty()
            .filter { it.name.matches(Regex("backup-\\d{4}-\\d{2}-\\d{2}.db")) }
            .sortedDescending()

    private fun verify(file: File): String {
        return DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { backup ->
            backup.createStatement().use { st ->
                st.executeQuery("PRAGMA integrity_check").use {
                    require(it.next() && it.getString(1) == "ok")
                }
                st.executeQuery("SELECT v FROM records WHERE k='pc'").use {
                    require(it.next() && it.getString(1) == pc)
                }
                for (key in listOf("incoming", "outgoing")) {
                    st.executeQuery("SELECT v FROM records WHERE k='$key'").use {
                        require((if (it.next()) it.getString(1) else null) == read(key))
                    }
                }
                st.executeQuery("SELECT v FROM records WHERE k='house'").use {
                    if (it.next()) it.getString(1) else "{}"
                }
            }
        }
    }

    @Synchronized
    fun backup(date: LocalDate = LocalDate.now()) {
        val file = dir.resolve("backup-$date.db")
        if (file.exists()) return
        val temp = dir.resolve(uid() + ".tmp")
        try {
            db.prepareStatement("VACUUM INTO ?").use {
                it.setString(1, temp.absolutePath)
                it.execute()
            }
            verify(temp)
            check(temp.renameTo(file))
            backups().drop(7).forEach { it.delete() }
        } finally {
            temp.delete()
        }
    }

    @Synchronized
    fun restore(file: File) {
        require(file in backups())
        require(read("frozen") == null)
        val restored = verify(file)
        transaction {
            put("house", restored)
            put("sync-epoch", uid())
        }
    }

    override fun close() = db.close()
}
