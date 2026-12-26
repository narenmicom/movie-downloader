package house.movies.library

import android.app.Application
import androidx.lifecycle.viewModelScope
import house.movies.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class FolderState(
    val pc: Destination? = null,
    val data: PcLibrary? = null,
    val busy: Boolean = false,
    val notice: String = "",
)

class LibraryModel(app: Application) : MovieFeature(app) {
    val online = repo.online.asStateFlow()
    private val folder = MutableStateFlow(FolderState())
    val state = folder.asStateFlow()
    private var operation: Job? = null

    fun load(pc: Destination, choice: String? = null) {
        if (folder.value.pc == pc && folder.value.busy) return
        operation?.cancel()
        folder.value = FolderState(pc, busy = true)
        operation = viewModelScope.launch { read(pc, choice) }
    }

    private suspend fun read(pc: Destination, choice: String? = null) {
        folder.value =
            try {
                val data = repo.pcLibrary(pc, choice)
                if (choice != null) repo.poll()
                currentCoroutineContext().ensureActive()
                FolderState(pc, data)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                val message =
                    if (choice == null) "Library unavailable. Check the companion and movie folder."
                    else "Couldn’t confirm the folder. Refresh to check the saved choice."
                FolderState(pc, notice = message)
            }
    }

    fun delete(pc: Destination, file: MovieFile) {
        val current = folder.value
        val id = file.id ?: return
        if (current.pc != pc || current.busy || file !in current.data?.files.orEmpty()) return
        folder.value = FolderState(pc, busy = true)
        operation =
            viewModelScope.launch {
                val result = runCatching { repo.deleteMovie(pc, id) }
                ensureActive()
                if (result.getOrNull()?.code == "ok") {
                    read(pc)
                    folder.update { it.copy(notice = "Deleted ${file.name}. ${it.notice}".trim()) }
                } else {
                    val message =
                        if (result.isSuccess)
                            "File changed or missing. Refresh and select a file again."
                        else "Couldn’t confirm deletion. Refresh before selecting a file again."
                    folder.value = FolderState(pc, notice = message)
                }
            }
    }
}
