package house.movies

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.nsd.*
import androidx.room.*
import androidx.security.crypto.*
import androidx.work.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import kotlinx.serialization.*

@Entity data class LibraryRow(@PrimaryKey val key: String, val data: String, val time: Long)

@Dao
interface LibraryRows {
    @Query("SELECT * FROM LibraryRow WHERE `key`=:key") fun read(key: String): LibraryRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE) fun write(record: LibraryRow)

    @Query("DELETE FROM LibraryRow WHERE `key` LIKE 'cache/%' AND time<=:cut") fun clean(cut: Long)
}

@Database(entities = [LibraryRow::class], version = 1)
abstract class Local : RoomDatabase() {
    abstract fun records(): LibraryRows
}

@Serializable
data class Destination(val id: String, val name: String, val url: String, val cert: String = "")

@Serializable data class Recovery(val count: Int = 0, val next: Long = 0)

@Serializable
data class Library(
    val first: Boolean = true,
    val pcs: List<Destination> = emptyList(),
    val preferred: String = "",
    val primary: String = "",
    val personal: List<Movie> = emptyList(),
    val shared: Map<String, Edit> = emptyMap(),
    val outbox: List<Edit> = emptyList(),
    val prefs: Prefs = choices.mapValues { it.value.first() },
    val automatic: Boolean = true,
    val completed: Boolean = true,
    val failures: Boolean = true,
    val queue: List<Ticket> = emptyList(),
    val snapshots: Map<String, Snapshot> = emptyMap(),
    val seen: Set<String> = emptySet(),
    val migrated: Link? = null,
    val migration: Handoff? = null,
    val recoveries: Map<String, Recovery> = emptyMap(),
    val mine: Set<String> = emptySet(),
    val peers: Sync? = null,
) {
    val destination
        get() = pcs.find { it.id == preferred }

    val family
        get() =
            shared.values
                .filter { it.key.startsWith("movie/") && it.value.isNotEmpty() }
                .map { json.decodeFromString<Movie>(it.value) }

    fun edit(key: String, value: String): Library {
        val edit = Edit(key, value, System.currentTimeMillis(), "local", uid())
        return copy(
            outbox = outbox.filterNot { it.key == key } + edit,
            shared = merge(shared, listOf(edit)),
        )
    }
}

@Serializable
data class Page(
    val movies: List<Movie>,
    val releases: List<Release> = emptyList(),
    val stale: Long? = null,
)

internal class VersionLookupError(message: String) : java.io.IOException(message)

interface CatalogReader {
    suspend fun browse(query: String, movie: Movie? = null, page: Int = 1): Page
}

class Repository private constructor(val context: Context) : CatalogReader {
    companion object {
        private var instance: Repository? = null

        @Synchronized
        fun of(context: Context) =
            instance ?: Repository(context.applicationContext).also { instance = it }
    }

    val state = MutableStateFlow(Library())
    val online = MutableStateFlow(setOf<String>())
    val problems = MutableStateFlow(mapOf<String, String>())
    private val db =
        Room.databaseBuilder(context, Local::class.java, "library.db").build().records()
    private val secrets by lazy {
        EncryptedSharedPreferences.create(
            context,
            "secrets",
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }
    private val lock = Mutex()
    private val polling = Mutex()
    private val submission = Mutex()

    suspend fun replace(ticket: Ticket, next: Ticket?) =
        submission.withLock {
            change { s ->
                require(ticket in s.queue)
                s.copy(queue = (s.queue - ticket) + listOfNotNull(next))
            }
        }

    private var ready = false

    suspend fun change(block: (Library) -> Library) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (!ready) {
                    db.read("state")?.let { state.value = json.decodeFromString(it.data) }
                    ready = true
                }
                val new = block(state.value)
                if (new != state.value) {
                    db.write(
                        LibraryRow("state", json.encodeToString(new), System.currentTimeMillis())
                    )
                    state.value = new
                }
                new
            }
        }

    private fun Destination.remote() = Remote(url, cert, secrets.getString(id, "")!!)

    suspend fun deleteMovie(pc: Destination, id: String) =
        withContext(Dispatchers.IO) { pc.remote().post<String, Result>("library/delete", id) }

    suspend fun needsFolder(pc: Destination) =
        withContext(Dispatchers.IO) {
            pc.remote().get<Map<String, String>>("capabilities")["needsFolder"] == "true"
        }

    internal suspend fun libraryLocation(pc: Destination) =
        withContext(Dispatchers.IO) {
            try {
                pc.remote().get<LibraryLocation>("library/location")
            } catch (e: Status) {
                if (e.status == 404) null else throw e
            }
        }

    internal fun windowsLogin(pc: Destination): house.movies.library.WindowsLogin? {
        val key = "smb/${pc.cert}"
        val user = secrets.getString("$key/user", null) ?: return null
        return house.movies.library.WindowsLogin(
            user,
            secrets.getString("$key/pass", null) ?: return null,
        )
    }

    internal fun saveWindowsLogin(pc: Destination, login: house.movies.library.WindowsLogin?) {
        val key = "smb/${pc.cert}"
        secrets
            .edit()
            .putString("$key/user", login?.user)
            .putString("$key/pass", login?.password)
            .apply()
    }

    suspend fun pcLibrary(pc: Destination, choice: String? = null): PcLibrary =
        withContext(Dispatchers.IO) {
            if (choice == null) pc.remote().get<PcLibrary>("library")
            else pc.remote().post<String, PcLibrary>("library/folder", choice)
        }

    private fun Destination.direct() =
        Qbit(url, secrets.getString("$id/user", "")!!, secrets.getString(id, "")!!).apply {
            login()
        }

    suspend fun connect(
        url: String,
        cert: String,
        user: String,
        secret: String,
        name: String,
        prefer: Boolean = true,
    ) =
        withContext(Dispatchers.IO) {
            require(url.matches(Regex("https://[A-Za-z0-9.-]+:[0-9]{1,5}")))
            val a =
                if (cert.isEmpty()) {
                    Qbit(url, user, secret).apply {
                        login()
                        snapshot()
                    }
                    Access(java.util.UUID.nameUUIDFromBytes(url.toByteArray()).toString(), secret)
                } else Remote(url, cert).post<Login, Access>("pairings", Login(secret, name))
            require(state.value.pcs.none { it.id == a.pc && it.cert != cert })
            val d = Destination(a.pc, url.substringAfter("//"), url, cert)
            check(secrets.edit().putString(d.id, a.token).putString("${d.id}/user", user).commit())
            change { s ->
                s.copy(
                    first = false,
                    pcs = s.pcs.filterNot { it.id == d.id } + d,
                    preferred = if (prefer || s.preferred.isEmpty()) d.id else s.preferred,
                    primary = if (s.primary.isEmpty() && cert.isNotEmpty()) d.id else s.primary,
                )
            }
            online.update { it + d.id }
            d
        }

    override suspend fun browse(query: String, movie: Movie?, page: Int): Page =
        withContext(Dispatchers.IO) {
            val key = if (movie == null) "cache/query/$page/$query" else "cache/topic/${movie.id}"
            val now = System.currentTimeMillis()
            db.clean(now - WEEK)
            val cached = db.read(key)
            val result =
                runCatching {
                        if (movie == null) Page(Catalog.search(query, page))
                        else Page(listOf(movie), Catalog.resolve(movie))
                    }
                    .recoverCatching {
                        val s = state.value
                        val pc =
                            s.destination?.takeIf { it.cert.isNotBlank() }
                                ?: s.pcs.firstOrNull { it.cert.isNotBlank() }
                                ?: throw VersionLookupError(
                                    "TamilMV is unavailable. Pair a companion to try Jackett."
                                )
                        val list =
                            pc.remote()
                                .post<String, List<Release>>("search", movie?.name ?: query)
                                .let {
                                    if (movie == null) it else Catalog.matchingVersions(movie, it)
                                }
                        if (movie != null && list.isEmpty())
                            throw VersionLookupError(
                                "Jackett returned no matching versions for this movie."
                            )
                        Page(list.map { it.movie }, list)
                    }
                    .getOrElse {
                        if (movie == null) refreshSearchLater(context, query, page)
                        if (cached != null)
                            return@withContext json
                                .decodeFromString<Page>(cached.data)
                                .copy(stale = cached.time)
                        if (movie != null)
                            throw when (it) {
                                is VersionLookupError -> it
                                is Status ->
                                    VersionLookupError(
                                        when (it.status) {
                                            401,
                                            403 ->
                                                "The companion denied access. Reconnect it in Settings."
                                            else ->
                                                "The companion returned HTTP ${it.status}. Test TamilMV in its Jackett dashboard."
                                        }
                                    )
                                is java.net.SocketTimeoutException ->
                                    VersionLookupError(
                                        "The companion timed out while looking up versions. Retry."
                                    )
                                else ->
                                    VersionLookupError(
                                        "Couldn’t load versions from TamilMV or reach the companion. Check the PC connection and retry."
                                    )
                            }
                        throw java.io.IOException()
                    }
            db.write(LibraryRow(key, json.encodeToString(result), now))
            result
        }

    private fun notifyOnce(key: String, message: String): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                "movies",
                "Family downloads",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
        if (
            !manager.areNotificationsEnabled() ||
                manager.getNotificationChannel("movies")?.importance ==
                    NotificationManager.IMPORTANCE_NONE
        )
            return false
        return runCatching {
                manager.notify(
                    key.hashCode(),
                    Notification.Builder(context, "movies")
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle("Family Movies")
                        .setContentText(message)
                        .setAutoCancel(true)
                        .build(),
                )
            }
            .isSuccess
    }

    private val syncing = Mutex()

    private fun Destination.link() = Link(id, cert, url)

    private fun host(s: Library) = s.migrated ?: s.pcs.first { it.id == s.primary }.link()

    private fun syncHost(s: Library): Remote {
        val link = host(s)
        val token = secrets.getString(s.primary, "")!!
        return Remote(
            link.url,
            link.cert,
            if (s.migrated == null) token
            else secrets.getString("migrated-token", null) ?: syncToken(token),
        )
    }

    suspend fun migrate(target: Destination) =
        withContext(Dispatchers.IO) {
            syncing.withLock {
                val s = state.value
                val current = host(s)
                val from = s.pcs.first { it.id == current.pc }.remote()
                val to = target.remote()
                val proof =
                    s.migration
                        ?: run {
                            val data =
                                from.post<List<Link>, Household>(
                                    "export",
                                    listOf(current, target.link()),
                                )
                            require(data.source == current && data.target == target.link())
                            val hash = to.post<Household, String>("stage", data)
                            require(hash == digest(json.encodeToString(data)))
                            from.post<Household, Handoff>("freeze", data).also { confirmed ->
                                confirmed.verify(current.cert)
                                require(confirmed.target == target.link())
                                change { it.copy(migration = confirmed) }
                            }
                        }
                require(
                    proof.target == target.link() &&
                        to.post<Handoff, String>("activate", proof) == target.id
                )
                follow(proof)
            }
        }

    private suspend fun follow(proof: Handoff) {
        val s = state.value
        val old = host(s)
        proof.verify(old.cert)
        require(proof.source.pc == old.pc)
        if (s.migrated == null)
            check(
                secrets
                    .edit()
                    .putString("migrated-token", syncToken(secrets.getString(s.primary, "")!!))
                    .commit()
            )
        val next = s.copy(migrated = proof.target, migration = null)
        val accepted = syncHost(next).post<Sync, Sync>("sync", Sync(proof.target.pc))
        require(accepted.pc == proof.target.pc)
        change { it.copy(migrated = proof.target, migration = null) }
    }

    private var lastDiscovery = 0L

    // Pairing identity survives DHCP changes. Never send manual credentials to a discovered URL.
    internal suspend fun reconnect(url: String, cert: String) =
        withContext(Dispatchers.IO) {
            val s = state.value
            val saved = s.pcs.firstOrNull { it.cert.isNotEmpty() && it.cert == cert }
            val migrated = s.migrated?.takeIf { it.cert == cert }
            if (saved == null && migrated == null) return@withContext false
            if (saved != null) {
                val identity =
                    saved.copy(url = url).remote().get<Map<String, String>>("capabilities")
                require(identity["pc"] == saved.id)
            } else {
                val target = requireNotNull(migrated).copy(url = url)
                require(
                    syncHost(s.copy(migrated = target))
                        .post<Sync, Sync>("sync", Sync(target.pc))
                        .pc == target.pc
                )
            }
            change { current ->
                current.copy(
                    pcs =
                        current.pcs.map { d ->
                            if (d == saved) d.copy(url = url, name = url.substringAfter("//"))
                            else d
                        },
                    migrated =
                        if (migrated != null && migrated == current.migrated)
                            migrated.copy(url = url)
                        else current.migrated,
                )
            }
            true
        }

    private suspend fun rediscover(syncFailed: Boolean) {
        val s = state.value
        if (
            s.primary.isEmpty() ||
                s.migration != null ||
                System.currentTimeMillis() - lastDiscovery < 60000
        )
            return
        lastDiscovery = System.currentTimeMillis()
        val nsd = context.getSystemService(NsdManager::class.java)
        val found = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val listener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(t: String) {}

                override fun onDiscoveryStopped(t: String) {}

                override fun onStartDiscoveryFailed(t: String, e: Int) {}

                override fun onStopDiscoveryFailed(t: String, e: Int) {}

                override fun onServiceLost(s: NsdServiceInfo) {}

                override fun onServiceFound(info: NsdServiceInfo) {
                    nsd.resolveService(
                        info,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(
                                serviceInfo: NsdServiceInfo,
                                errorCode: Int,
                            ) {}

                            override fun onServiceResolved(resolved: NsdServiceInfo) {
                                resolved.host
                                    ?.takeIf { it.isSiteLocalAddress }
                                    ?.let {
                                        found.add("https://${it.hostAddress}:${resolved.port}")
                                    }
                            }
                        },
                    )
                }
            }
        try {
            nsd.discoverServices("_familymovies._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
            delay(2500)
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        val known = s.pcs.filter { it.cert.isNotEmpty() }.map { it.url }
        for (url in found.take(12)) {
            runCatching {
                val cert = inspect(url)
                val saved = s.pcs.firstOrNull { it.cert == cert }
                if (saved != null && saved.id in online.value && s.migrated?.cert != cert)
                    return@runCatching
                if (reconnect(url, cert) && saved != null && saved.id !in online.value)
                    refresh(saved.copy(url = url))
            }
        }
        if (!syncFailed) return
        if (runCatching { sync() }.isSuccess) return
        for (url in (known + found).distinct().take(12)) {
            val proof =
                runCatching {
                        val cert = inspect(url)
                        val handoff =
                            Remote(url, cert).get<Handoff?>("handoff") ?: return@runCatching null
                        require(handoff.target.cert == cert && handoff.source.pc == host(s).pc)
                        handoff
                    }
                    .getOrNull() ?: continue
            syncing.withLock { follow(proof) }
            return
        }
    }

    suspend fun sync(mode: String = "", invite: String = "") =
        withContext(Dispatchers.IO) {
            syncing.withLock {
                val s = state.value
                if (s.primary.isBlank()) return@withLock
                val d = host(s)
                val pending =
                    s.outbox.filter {
                        it.key.startsWith("movie/") || !s.peers?.peer.isNullOrEmpty()
                    }
                val result =
                    syncHost(s)
                        .post<Sync, Sync>(
                            "sync",
                            Sync(
                                d.pc,
                                pending,
                                cursor = s.peers?.takeIf { it.pc == d.pc }?.cursor,
                                invite = invite,
                                mode = mode,
                                values =
                                    if (mode == "Copy once" || mode == "Keep in sync") s.prefs
                                    else emptyMap(),
                            ),
                        )
                require(result.pc == d.pc)
                change { current ->
                    val left = current.outbox - s.outbox.toSet()
                    val base = if (result.delta) s.shared else emptyMap()
                    val edits =
                        base + result.edits.associateBy { it.key } + left.associateBy { it.key }
                    val updates =
                        edits
                            .filterKeys { it in choices }
                            .filter { (key, e) ->
                                e.op != current.shared[key]?.op &&
                                    (mode == "Accept" || result.peer.isNotEmpty())
                            }
                            .mapValues { it.value.value }
                    current.copy(
                        shared = edits,
                        outbox = left,
                        peers = result,
                        prefs = current.prefs + updates,
                    )
                }
            }
        }

    suspend fun action(d: Destination, t: Transfer, cmd: String) =
        withContext(Dispatchers.IO) {
            val a = Action(t, cmd, uid())
            val result =
                if (d.cert.isEmpty()) d.direct().act(a)
                else d.remote().post<Action, Result>("downloads/${t.hash}/actions", a)
            require(result.code == "ok")
        }

    suspend fun poll() =
        withContext(Dispatchers.IO) {
            if (!polling.tryLock()) return@withContext
            try {
                val s = change { it }
                supervisorScope {
                    val syncFailed = async { runCatching { sync() }.isFailure }
                    s.pcs
                        .map { d ->
                            launch {
                                runCatching { refresh(d) }
                                    .onFailure { e ->
                                        online.update { it - d.id }
                                        problems.update {
                                            it +
                                                (d.id to
                                                    when ((e as? Status)?.status) {
                                                        401,
                                                        403 -> "Access denied · reconnect in setup"
                                                        503 -> "PC online · check qBittorrent"
                                                        else -> "Waiting for PC"
                                                    })
                                        }
                                    }
                            }
                        }
                        .joinAll()
                    val failed = syncFailed.await()
                    if (failed || s.pcs.any { it.cert.isNotBlank() && it.id !in online.value })
                        runCatching { rediscover(failed) }
                }
            } finally {
                polling.unlock()
            }
        }

    private suspend fun record(d: Destination, snap: Snapshot) {
        online.update { it + d.id }
        problems.update { it - d.id }
        val retry = mutableListOf<Transfer>()
        change { s ->
            val seen = s.seen.toMutableSet()
            val recoveries = s.recoveries.toMutableMap()
            val now = System.currentTimeMillis()
            val finished =
                snap.completions
                    ?: snap.items
                        .filter { it.group == "Completed" }
                        .associate { "${it.hash}/${it.generation}" to it.name }
            for ((transfer, title) in finished) {
                val key = "${d.id}/$transfer"
                if (key !in seen && (!s.completed || notifyOnce(key, "Finished · $title")))
                    seen.add(key)
            }
            for (t in snap.items) {
                val key = "${d.id}/${t.hash}/${t.generation}"
                if (t.group != "Failed") {
                    recoveries.remove(key)
                    continue
                }
                if (key !in s.mine) continue
                val recovery =
                    recoveries[key] ?: Recovery(next = now + 30000).also { recoveries[key] = it }
                if (!s.automatic || t.state != "error" || recovery.count >= 3) {
                    if (seen.add("error$key") && s.failures)
                        notifyOnce(key, "Download failed · ${t.name}")
                } else if (recovery.next <= now) {
                    recoveries[key] =
                        Recovery(recovery.count + 1, now + 30000L * (2 shl recovery.count))
                    retry.add(t)
                }
            }
            s.copy(
                snapshots = s.snapshots + (d.id to snap.copy(completions = null)),
                seen = seen,
                recoveries = recoveries,
            )
        }
        // Acknowledge only after Room commits the seen set. A lost response is safe to repeat.
        val delivered = snap.completions.orEmpty().keys.filter { "${d.id}/$it" in state.value.seen }
        if (d.cert.isNotBlank() && delivered.isNotEmpty()) {
            runCatching { d.remote().post<List<String>, Result>("completions", delivered) }
        }
        for (t in retry) action(d, t, "Resume")
    }

    private val recent = java.util.concurrent.ConcurrentHashMap<String, Long>()

    suspend fun events(d: Destination) =
        withContext(Dispatchers.IO) {
            while (isActive) {
                runCatching {
                        d.remote().events().collect { snap ->
                            recent[d.id] = System.currentTimeMillis()
                            record(d, snap)
                        }
                    }
                    .onFailure { if ((it as? Status)?.status == 403) return@withContext }
                recent.remove(d.id)
                delay(15000)
            }
        }

    private suspend fun refresh(d: Destination) {
        val direct = if (d.cert.isEmpty()) d.direct() else null
        val remote = if (direct == null) d.remote() else null
        if (
            System.currentTimeMillis() - (recent[d.id] ?: 0) < 5000 &&
                state.value.queue.none { it.pc == d.id }
        )
            return
        val snap = direct?.snapshot() ?: remote!!.get<Snapshot>("downloads")
        record(d, snap)
        for (t in
            state.value.queue.filter { it.pc == d.id && it.next <= System.currentTimeMillis() }) {
            submission.withLock {
                if (t !in state.value.queue) return@withLock
                val r = direct?.submit(t) ?: remote!!.post<Ticket, Result>("downloads", t)
                change { s ->
                    if (t !in s.queue) return@change s
                    val rest = s.queue - t
                    when (r.code) {
                        "ok" -> {
                            val accepted = requireNotNull(r.transfer)
                            val current = s.snapshots[d.id] ?: snap
                            val items =
                                if (current.items.any { it.hash == accepted.hash }) current.items
                                else current.items + accepted
                            s.copy(
                                queue = rest,
                                mine = s.mine + "${d.id}/${accepted.hash}/${accepted.generation}",
                                snapshots = s.snapshots + (d.id to current.copy(items = items)),
                            )
                        }
                        "Folder" ->
                            s.copy(queue = rest + t.copy(reason = "Choose a folder in PC library"))
                        "Storage" ->
                            s.copy(
                                queue =
                                    rest +
                                        t.copy(
                                            reason =
                                                "Storage · need ${bytes(t.release.size)}, free ${bytes(r.free)}",
                                            next = System.currentTimeMillis() + 60000,
                                        )
                            )
                        "Duplicate" ->
                            s.copy(
                                queue =
                                    rest +
                                        t.copy(
                                            reason = "Duplicate · ${r.transfer?.name}",
                                            next = Long.MAX_VALUE,
                                        )
                            )
                        else -> {
                            val retry =
                                t.failed(
                                    System.currentTimeMillis(),
                                    s.automatic && r.code in listOf("Pending", "Rejected"),
                                    r.code,
                                )
                            if (retry.next == Long.MAX_VALUE && s.failures)
                                notifyOnce(t.id, "${t.release.movie.name} · ${r.code}")
                            s.copy(queue = rest + retry)
                        }
                    }
                }
            }
        }
    }
}

fun refreshSearchLater(context: Context, query: String, page: Int) {
    if (query.length > 512) return
    val job =
        OneTimeWorkRequestBuilder<RefreshSearch>()
            .setInputData(workDataOf("query" to query, "page" to page))
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .setInitialDelay(1, TimeUnit.MINUTES)
            .build()
    WorkManager.getInstance(context)
        .enqueueUniqueWork("refresh-" + digest("$page/$query"), ExistingWorkPolicy.KEEP, job)
}

class RefreshSearch(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = Repository.of(applicationContext)
        repo.change { it }
        val page =
            runCatching {
                    repo.browse(
                        inputData.getString("query").orEmpty(),
                        page = inputData.getInt("page", 1),
                    )
                }
                .getOrNull()
        return if (page != null && page.stale == null || runAttemptCount >= 6) Result.success()
        else Result.retry()
    }
}

class Refresh(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = Repository.of(applicationContext)
        repo.poll()
        return if (repo.state.value.queue.any { it.next < Long.MAX_VALUE }) Result.retry()
        else Result.success()
    }
}

fun schedule(context: Context, periodic: Boolean) {
    val manager = WorkManager.getInstance(context)
    val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    if (periodic)
        manager.enqueueUniquePeriodicWork(
            "family",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<Refresh>(15, TimeUnit.MINUTES)
                .setConstraints(network)
                .build(),
        )
    else
        manager.enqueueUniqueWork(
            "reconnect",
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<Refresh>().setConstraints(network).build(),
        )
}
