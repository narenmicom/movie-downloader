package house.movies.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import house.movies.*

@Composable
fun FileDetails(file: MovieFile) {
    Text(file.name)
    Note(if (file.size < 1048576) "${file.size} bytes" else bytes(file.size))
    Note(file.folder)
}

@Composable
fun LibraryScreen(vm: Movies, pc: Destination?, model: LibraryModel = viewModel()) {
    if (pc == null || pc.cert.isEmpty()) {
        Note("Pair with the Windows companion to browse files on the PC.")
        Pill("Connect a computer") { vm.go("Setup") }
        return
    }
    val state by model.state.collectAsState()
    val current = state.takeIf { it.pc == pc } ?: FolderState(pc, busy = true)
    val data = current.data
    val busy = current.busy
    var selected by remember { mutableStateOf<MovieFile?>(null) }
    val online by model.online.collectAsState()
    LaunchedEffect(pc, pc.id in online) {
        selected = null
        model.load(pc)
    }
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
                    model.delete(pc, file)
                }) {
                    Text("Delete permanently")
                }
            },
            dismissButton = { TextButton({ selected = null }) { Text("Cancel") } },
        )
    }
    if (current.notice.isNotEmpty()) Text(current.notice)
    if (busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Pill("Refresh") { model.load(pc) } }
        val library = data ?: return@LazyColumn
        if (library.folder.isEmpty()) {
            item {
                Heading("Choose a movie folder")
                Note("Choose another location on the PC using the Windows companion.")
            }
            items(library.choices) { path -> Pill(path) { model.load(pc, path) } }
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
