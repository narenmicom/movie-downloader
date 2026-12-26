package house.movies.downloads

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel
import house.movies.*
import house.movies.details.DetailsModel

@Composable
fun Pending(
    vm: Movies,
    t: Ticket,
    model: DownloadsModel = viewModel(),
    details: DetailsModel = viewModel(),
) {
    Text(t.release.movie.name)
    Note(t.reason.ifEmpty { "Waiting for PC" })
    fun update(replacement: Ticket?) = model.replace(t, replacement)
    ActionButtons {
        if (t.reason.startsWith("Duplicate"))
            Pill("Keep both") { update(t.copy(confirmed = true, reason = "", next = 0)) }
        else if (t.reason.isNotEmpty())
            Pill("Retry") { update(t.copy(reason = "", attempts = 0, next = 0)) }
        Pill("Cancel") { update(null) }
    }
    if (t.reason.startsWith("Storage")) {
        Note("Waiting for space. Your selected version stays queued.")
        val versions by details.state.collectAsState()
        val smaller =
            versions.page
                ?.releases
                .orEmpty()
                .filter {
                    it.movie.key == t.release.movie.key &&
                        (it.size ?: Long.MAX_VALUE) < (t.release.size ?: 0)
                }
                .maxByOrNull { it.size ?: 0 }
        if (smaller != null)
            Pill("Switch to ${smaller.quality.orEmpty()} · ${bytes(smaller.size)}") {
                details.choose(smaller)
                update(Ticket(uid(), t.pc, smaller))
            }
        else if (vm.screen == "Downloads") Pill("Compare versions") { vm.open(t.release.movie) }
    }
    if (t.reason.startsWith("Storage") || t.reason.startsWith("Choose a folder")) {
        Pill("Manage storage") { vm.go("PC library", t.pc) }
    }
}

@Composable
fun Live(d: Destination, t: Transfer, files: Boolean, model: DownloadsModel = viewModel()) {
    var confirm by remember(t.generation) { mutableStateOf(false) }
    val online by model.online.collectAsState()
    Text(t.name, fontWeight = FontWeight.SemiBold)
    LinearProgressIndicator(progress = { t.progress.toFloat() }, modifier = Modifier.fillMaxWidth())
    Note(
        "${(t.progress*100).toInt()}%  ·  ${t.state}  ·  ${t.speed/1024} KB/s  ·  ${if(t.eta !in 0..8639999)"ETA unknown" else "${t.eta/60} min left"}"
    )
    fun act(cmd: String) = model.act(d, t, cmd)
    if (d.id !in online) Note("Waiting for PC · last known status")
    else
        ActionButtons {
            if (t.group == "Failed") Pill("Retry") { act("Resume") }
            else if (t.group != "Completed")
                Pill(if (t.paused) "Resume" else "Pause") {
                    act(if (t.paused) "Resume" else "Pause")
                }
            Pill("Cancel · keep files") { act("Cancel") }
            if (files) Pill("Delete files") { confirm = true }
        }
    if (confirm)
        AlertDialog(
            { confirm = false },
            title = { Text("Delete ${t.name}?") },
            text = {
                Text(
                    "This removes the movie from the shared computer for everyone. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton({
                    confirm = false
                    act("Delete")
                }) {
                    Text("Delete for everyone")
                }
            },
            dismissButton = { TextButton({ confirm = false }) { Text("Keep files") } },
        )
}

@Composable
internal fun Storage(vm: Movies, d: Destination, snapshot: Snapshot?) {
    Note("Space available · ${bytes(snapshot?.free)}")
    if (d.cert.isNotEmpty()) Pill("Manage storage") { vm.go("PC library", d.id) }
}

@Composable
fun Downloads(vm: Movies, s: Library, model: DownloadsModel = viewModel()) {
    FeatureMessage(model)
    if (LocalTv.current && s.pcs.isNotEmpty()) {
        TvDownloads(vm, s, model)
        return
    }
    if (s.pcs.isEmpty()) Pill("Connect a computer") { vm.go("Setup") }
    Pill("Refresh") { model.refresh() }
    s.pcs.forEach { d ->
        Heading(d.name)
        Storage(vm, d, s.snapshots[d.id])
        DownloadGroups(s, d, { Pending(vm, it) }, { Live(d, it, true) })
    }
}

@Composable
private fun DownloadGroups(
    s: Library,
    d: Destination,
    pending: @Composable (Ticket) -> Unit,
    transfer: @Composable (Transfer) -> Unit,
) {
    val snapshot = s.snapshots[d.id]
    listOf("Active", "Queued", "Failed", "Completed").forEach { group ->
        var expanded by remember(d.id, group) { mutableStateOf(group != "Completed") }
        val local =
            s.queue.filter { it.pc == d.id && group == if (it.attempts > 0) "Failed" else "Queued" }
        val live = snapshot?.items.orEmpty().filter { it.group == group }
        Pill("${if(expanded)"−" else "+"} $group · ${local.size+live.size}") {
            expanded = !expanded
        }
        if (expanded) {
            local.forEach { key(it.id) { pending(it) } }
            live.forEach { key(it.hash, it.generation, it.added) { transfer(it) } }
        }
    }
}

private val Transfer.selectionId
    get() = "$hash/$generation/$added"

@Composable
private fun TvDownloads(vm: Movies, s: Library, model: DownloadsModel) {
    var pcId by remember { mutableStateOf(s.preferred) }
    var selected by remember { mutableStateOf("") }
    val pc = s.pcs.find { it.id == pcId } ?: s.pcs.first()
    val snapshot = s.snapshots[pc.id]
    val request = s.queue.find { it.pc == pc.id && it.id == selected }
    val transfer = snapshot?.items?.find { it.selectionId == selected }
    TvPanes(
        1.05f,
        pc.id to selected,
        { controls ->
            s.pcs.forEach { d ->
                key(d.id) {
                    if (s.pcs.size > 1) {
                        TvChoice(d.name, pc.id == d.id, controls) {
                            pcId = d.id
                            selected = ""
                        }
                    }
                    DownloadGroups(
                        s,
                        d,
                        pending = { ticket ->
                            val label = if (ticket.attempts > 0) "Failed" else "Waiting on this TV"
                            TvChoice(
                                "${ticket.release.movie.name} · $label",
                                selected == ticket.id,
                                controls,
                            ) {
                                pcId = d.id
                                selected = ticket.id
                            }
                        },
                        transfer = { item ->
                            val label =
                                if (item.group == "Queued") "Queued on PC"
                                else "${(item.progress * 100).toInt()}% · ${item.state}"
                            TvChoice(
                                "${item.name} · $label",
                                pc.id == d.id && selected == item.selectionId,
                                controls,
                            ) {
                                pcId = d.id
                                selected = item.selectionId
                            }
                        },
                    )
                }
            }
        },
    ) {
        Heading(pc.name)
        when {
            request != null -> Pending(vm, request)
            transfer != null -> Live(pc, transfer, true)
            selected.isNotEmpty() -> Note("This request has changed. Select a download.")
            else -> Note("Select a download to see its controls.")
        }
        HorizontalDivider()
        Storage(vm, pc, snapshot)
        Pill("Refresh") { model.refresh() }
    }
}
