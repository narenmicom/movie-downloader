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
                if (phase == "restart") check(before.queue.single().release.movie.id == "77")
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
