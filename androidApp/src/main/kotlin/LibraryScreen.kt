package house.movies

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
fun FileDetails(file: MovieFile) {
    Text(file.name)
    Note(if (file.size < 1048576) "${file.size} bytes" else bytes(file.size))
    Note(file.folder)
}

@Composable
fun LibraryScreen(vm: Movies, pc: Destination?) {
    if (pc == null || pc.cert.isEmpty()) {
        Note("Pair with the Windows companion to browse files on the PC.")
        Pill("Connect a computer") { vm.go("Setup") }
        return
    }
    var data by remember { mutableStateOf<PcLibrary?>(null) }
    var busy by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<MovieFile?>(null) }
    var notice by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val online by vm.repo.online.collectAsState()

    suspend fun load(choice: String? = null) {
        if (busy) return
        selected = null
        busy = true
        notice = ""
        data = null
        try {
            data = vm.repo.pcLibrary(pc, choice)
            if (choice != null) vm.repo.poll()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            notice = if (choice == null) "Library unavailable. Check the companion and movie folder."
                else "Couldn’t confirm the folder. Refresh to check the saved choice."
        } finally {
            busy = false
        }
    }
    LaunchedEffect(pc.id in online) { load() }
    selected?.let { file ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("Permanently delete from ${pc.name}?") },
            text = {
                Column {
                    FileDetails(file)
                    Text("This removes this copy for everyone. It can’t be undone.")
                }
            },
            confirmButton = {
                TextButton({
                    if (selected != file || busy) return@TextButton
                    selected = null
                    busy = true
                    data = null
                    scope.launch {
                        val result = runCatching { vm.repo.deleteMovie(pc, checkNotNull(file.id)) }
                        ensureActive()
                        busy = false
                        if (result.getOrNull()?.code == "ok") {
                            load()
                            notice = "Deleted ${file.name}. $notice"
                        } else if (result.isSuccess) {
                            notice = "File changed or missing. Refresh and select a file again."
                        } else {
                            notice = "Couldn’t confirm deletion. Refresh before selecting a file again."
                        }
                    }
                }) { Text("Delete permanently") }
            },
            dismissButton = { TextButton({ selected = null }) { Text("Cancel") } },
        )
    }
    if (notice.isNotEmpty()) Text(notice)
    if (busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Pill("Refresh") { scope.launch { load() } } }
        val library = data ?: return@LazyColumn
        if (library.folder.isEmpty()) {
            item {
                Heading("Choose a movie folder")
                Note("Choose another location on the PC using the Windows companion.")
            }
            items(library.choices) { path ->
                Pill(path) { scope.launch { load(path) } }
            }
        } else {
            item {
                Text(library.folder)
                Note("${bytes(library.free)} free · ${library.files.size} files")
                if (library.files.isEmpty()) Note("No movies found in this folder.")
            }
            items(library.files) { file ->
                Column(Modifier.fillMaxWidth()) {
                    FileDetails(file)
                    if (file.id != null) Pill("Delete file") { selected = file }
                    else Note("File identity unavailable. Refresh to check again.")
                    HorizontalDivider(Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}
