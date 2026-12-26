package house.movies.library

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.hierynomus.mssmb2.SMB2MessageCommandCode.SMB2_SESSION_SETUP
import com.hierynomus.mssmb2.SMBApiException
import house.movies.*
import java.net.URI
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class FolderState(
    val pc: Destination? = null,
    val data: PcLibrary? = null,
    val busy: Boolean = false,
    val notice: String = "",
    val location: LibraryLocation? = null,
    val path: List<String> = emptyList(),
    val smb: Boolean = false,
    val savedLogin: Boolean = false,
)

class LibraryModel(app: Application) : MovieFeature(app) {
    val online = repo.online.asStateFlow()
    private val folder = MutableStateFlow(FolderState())
    val state = folder.asStateFlow()
    private var operation: Job? = null

    fun load(pc: Destination, choice: String? = null) = start(pc, choice = choice)

    fun enter(pc: Destination, name: String) {
        val current = folder.value
        if (current.pc == pc && name in current.data?.folders.orEmpty() && folderComponent(name))
            start(pc, path = current.path + name)
    }

    fun up(pc: Destination) = start(pc, path = folder.value.path.dropLast(1))

    fun signIn(pc: Destination, user: String, password: String) =
        start(pc, login = WindowsLogin(user.trim(), password))

    fun forgetLogin(pc: Destination) {
        repo.saveWindowsLogin(pc, null)
        start(pc)
    }

    private fun start(
        pc: Destination,
        choice: String? = null,
        path: List<String>? = null,
        login: WindowsLogin? = null,
    ) {
        val current = folder.value.takeIf { it.pc == pc } ?: FolderState(pc)
        if (current.busy) return
        operation?.cancel()
        folder.value = current.copy(busy = true, notice = "")
        operation = viewModelScope.launch { read(pc, current, choice, path, login) }
    }

    private suspend fun read(
        pc: Destination,
        previous: FolderState,
        choice: String? = null,
        navigate: List<String>? = null,
        login: WindowsLogin? = null,
    ) {
        val requested = navigate ?: previous.path
        try {
            val chosen = choice?.let { repo.pcLibrary(pc, it).also { repo.poll() } }
            val location = repo.libraryLocation(pc)
            val path = if (previous.location?.folder == location?.folder) requested else emptyList()
            var notice = ""
            if (location?.share != null) {
                val credentials = login ?: repo.windowsLogin(pc)
                if (credentials != null) {
                    try {
                        val page =
                            withContext(Dispatchers.IO) {
                                SmbMovies(URI(pc.url).host, location, credentials).list(path)
                            }
                        currentCoroutineContext().ensureActive()
                        if (login != null) repo.saveWindowsLogin(pc, login)
                        folder.value =
                            FolderState(
                                pc,
                                page,
                                location = location,
                                path = path,
                                smb = true,
                                savedLogin = true,
                            )
                        return
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (
                            login == null &&
                                e is SMBApiException &&
                                e.failedCommand == SMB2_SESSION_SETUP
                        )
                            repo.saveWindowsLogin(pc, null)
                        notice = "Windows share unavailable or access denied. Using the companion."
                    }
                }
            }
            val library = chosen ?: repo.pcLibrary(pc)
            currentCoroutineContext().ensureActive()
            val actual =
                path.takeIf { location == null || library.folder == location.folder }.orEmpty()
            val page = if (library.folder.isEmpty()) library else library.page(actual)
            folder.value =
                FolderState(
                    pc,
                    page,
                    notice = notice,
                    location = location?.takeIf { it.folder == library.folder },
                    path = actual,
                    savedLogin = repo.windowsLogin(pc) != null,
                )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            val message =
                if (choice == null) "Library unavailable. Check the companion and movie folder."
                else "Couldn’t confirm the folder. Refresh to check the saved choice."
            folder.value = FolderState(pc, notice = message)
        }
    }

    fun delete(pc: Destination, file: MovieFile) {
        val current = folder.value
        val id = file.id ?: return
        if (current.pc != pc || current.busy || file !in current.data?.files.orEmpty()) return
        folder.value = current.copy(busy = true)
        operation =
            viewModelScope.launch {
                val result = runCatching {
                    if (!current.smb) repo.deleteMovie(pc, id)
                    else
                        withContext(Dispatchers.IO) {
                            val location = requireNotNull(repo.libraryLocation(pc))
                            check(
                                location.folder == current.location?.folder &&
                                    location.share == current.location.share
                            )
                            SmbMovies(
                                    URI(pc.url).host,
                                    location,
                                    requireNotNull(repo.windowsLogin(pc)),
                                )
                                .delete(current.path, file)
                        }
                }
                ensureActive()
                if (result.getOrNull()?.code == "ok") {
                    read(pc, current)
                    folder.update { it.copy(notice = "Deleted ${file.name}. ${it.notice}".trim()) }
                } else {
                    val message =
                        if (result.isSuccess)
                            "File changed or missing. Refresh and select a file again."
                        else
                            "Couldn’t confirm deletion. Check access and refresh before selecting a file again."
                    folder.value = current.copy(data = null, busy = false, notice = message)
                }
            }
    }
}
