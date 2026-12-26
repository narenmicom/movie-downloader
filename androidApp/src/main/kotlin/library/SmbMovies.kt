package house.movies.library

import com.hierynomus.msdtyp.AccessMask.*
import com.hierynomus.msdtyp.FileTime
import com.hierynomus.msfscc.FileAttributes.*
import com.hierynomus.msfscc.fileinformation.FileBasicInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN
import com.hierynomus.mssmb2.SMB2CreateOptions.FILE_OPEN_REPARSE_POINT
import com.hierynomus.mssmb2.SMB2ShareAccess.*
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.Directory
import com.hierynomus.smbj.share.DiskShare
import house.movies.*
import java.util.concurrent.TimeUnit

internal class WindowsLogin(val user: String, val password: String)

internal class SmbMovies(
    private val host: String,
    private val location: LibraryLocation,
    private val login: WindowsLogin,
    private val port: Int = 445,
) {
    private val share = requireNotNull(location.share)
    private val config =
        SmbConfig.builder()
            .withSigningRequired(true)
            .withDirectoryLeasingEnabled(false)
            .withTimeout(6, TimeUnit.SECONDS)
            .withSoTimeout(8, TimeUnit.SECONDS)
            .build()

    private fun <T> directory(path: List<String>, action: (DiskShare, Directory, String) -> T): T {
        val parts = share.prefix + path
        require(
            folderComponent(share.name) && !share.name.endsWith('$') && parts.all(::folderComponent)
        )
        require(login.user.isNotBlank() && login.password.isNotEmpty())
        val auth =
            AuthenticationContext(
                login.user.substringAfter('\\'),
                login.password.toCharArray(),
                login.user.substringBefore('\\', ""),
            )
        return SMBClient(config).use { client ->
            client.connect(host, port).use { connection ->
                connection.authenticate(auth).use { session ->
                    (session.connectShare(share.name) as DiskShare).use { disk ->
                        // Hold each parent without delete sharing so it cannot be replaced during
                        // the operation.
                        fun visit(index: Int, current: String): T {
                            val access =
                                if (index == parts.size)
                                    setOf(FILE_READ_ATTRIBUTES, FILE_LIST_DIRECTORY)
                                else setOf(FILE_READ_ATTRIBUTES)
                            return disk
                                .openDirectory(
                                    current,
                                    access,
                                    null,
                                    setOf(FILE_SHARE_READ, FILE_SHARE_WRITE),
                                    FILE_OPEN,
                                    setOf(FILE_OPEN_REPARSE_POINT),
                                )
                                .use { dir ->
                                    val attrs =
                                        dir.getFileInformation(FileBasicInformation::class.java)
                                            .fileAttributes
                                    check(attrs and FILE_ATTRIBUTE_REPARSE_POINT.value == 0L)
                                    if (index == parts.size) action(disk, dir, current)
                                    else visit(index + 1, child(current, parts[index]))
                                }
                        }
                        visit(0, "")
                    }
                }
            }
        }
    }

    private fun child(parent: String, name: String) =
        if (parent.isEmpty()) name else "$parent\\$name"

    private fun identity(index: Long, created: FileTime, modified: FileTime, size: Long) =
        if (index == 0L) null
        else "$index/${created.windowsTimeStamp}/${modified.windowsTimeStamp}/$size"

    fun list(path: List<String>): PcLibrary =
        directory(path) { _, dir, _ ->
            val folder = path.fold(location.folder, ::child)
            val files = mutableListOf<MovieFile>()
            val folders = mutableListOf<String>()
            for (entry in dir.list()) {
                val name = entry.fileName
                if (
                    !folderComponent(name) ||
                        entry.fileAttributes and FILE_ATTRIBUTE_REPARSE_POINT.value != 0L
                )
                    continue
                if (entry.fileAttributes and FILE_ATTRIBUTE_DIRECTORY.value != 0L) folders.add(name)
                else if (isMovieFile(name)) {
                    files.add(
                        MovieFile(
                            name,
                            folder,
                            entry.endOfFile,
                            identity(
                                entry.fileId,
                                entry.creationTime,
                                entry.lastWriteTime,
                                entry.endOfFile,
                            ),
                        )
                    )
                }
            }
            PcLibrary(
                folder,
                free = location.free,
                files =
                    files.sortedWith(compareByDescending<MovieFile> { it.size }.thenBy { it.name }),
                folders = folders.sorted(),
            )
        }

    fun delete(path: List<String>, file: MovieFile): Result =
        directory(path) { disk, _, current ->
            require(
                folderComponent(file.name) &&
                    isMovieFile(file.name) &&
                    file.id != null &&
                    file.folder == path.fold(location.folder, ::child)
            )
            disk
                .openFile(
                    child(current, file.name),
                    setOf(DELETE, FILE_READ_ATTRIBUTES),
                    null,
                    setOf(FILE_SHARE_READ),
                    FILE_OPEN,
                    setOf(FILE_OPEN_REPARSE_POINT),
                )
                .use { handle ->
                    val info = handle.fileInformation
                    val basic = info.basicInformation
                    val id =
                        identity(
                            info.internalInformation.indexNumber,
                            basic.creationTime,
                            basic.lastWriteTime,
                            info.standardInformation.endOfFile,
                        )
                    if (
                        basic.fileAttributes and FILE_ATTRIBUTE_REPARSE_POINT.value != 0L ||
                            id != file.id
                    )
                        Result("Changed")
                    else {
                        handle.deleteOnClose()
                        Result()
                    }
                }
        }
}

internal fun PcLibrary.page(path: List<String>): PcLibrary {
    require(path.all(::folderComponent))
    val separator = if (folder.contains('\\')) "\\" else "/"
    val current = (listOf(folder.trimEnd('\\', '/')) + path).joinToString(separator)
    val prefix = current + separator
    val children =
        (folders.asSequence() + files.asSequence().map { it.folder })
            .filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix).substringBefore(separator) }
            .filter(::folderComponent)
            .distinct()
            .sorted()
            .toList()
    return copy(folder = current, folders = children, files = files.filter { it.folder == current })
}
