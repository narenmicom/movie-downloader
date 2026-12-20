package house.movies

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.*

/** Opt-in, driven by EmulatorBridge on a disposable emulator across two processes. */
class HandoffTest {
    @Test
    fun handoff() {
        val args = InstrumentationRegistry.getArguments()
        Assume.assumeNotNull(args.getString("phase"))
        val phase = args.getString("phase")!!
        val repo = Repository.of(InstrumentationRegistry.getInstrumentation().targetContext)
        runBlocking {
            val before = repo.change { it }
            if (phase == "pair") {
                require(before.pcs.isEmpty())
                val base = "https://127.0.0.1:19443"
                val cert = withContext(Dispatchers.IO) { inspect(base) }
                require(cert == args.getString("cert"))
                repo.connect(base, cert, "", args.getString("code")!!, "Emulator")
            } else if (phase == "wake") {
                check(before.seen.isEmpty())
                repo.poll()
                check(repo.state.value.snapshots.getValue(before.preferred).items.isEmpty())
                val seen = repo.state.value.seen.single()
                check(seen.startsWith(before.preferred + "/"))
                repo.poll()
                check(repo.state.value.seen.single() == seen)
            } else if (phase == "offline") {
                val hash =
                    if (args.getString("real") == "true") "a19ad1453211a99ce05bb35b9dc593555cde324c"
                    else "9".repeat(40)
                val r =
                    Release(
                        Movie("77", "Sample (2026)"),
                        "Sample Tamil 720p 1 MB",
                        "magnet:?xt=urn:btih:" + hash + "&dn=Sample",
                    )
                repo.change { it.copy(queue = listOf(Ticket(uid(), it.preferred, r))) }
                repo.poll()
                check(repo.state.value.queue.single().attempts == 0)
            } else {
                if (phase == "restart") {
                    check(before.queue.single().release.movie.id == "77")
                    val pc = before.pcs.single()
                    repo.change { it.copy(pcs = listOf(pc.copy(url = "https://127.0.0.1:19444"))) }
                    check(!repo.reconnect(pc.url, "0".repeat(64)))
                    check(repo.state.value.pcs.single().url != pc.url)
                    check(repo.reconnect(pc.url, pc.cert))
                    check(repo.state.value.queue == before.queue)
                }
                repo.poll()
                check(repo.state.value.queue.isEmpty())
                repo.poll()
                if (phase == "completed" || args.getString("real") != "true")
                    check(
                        repo.state.value.snapshots
                            .getValue(before.preferred)
                            .items
                            .single()
                            .group == "Completed"
                    )
            }
        }
    }
}
