package house.movies

import com.sun.jna.Platform
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import java.io.File
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes

fun movieFolders(): List<File> =
    listOf(File(System.getProperty("user.home"), "Videos/Family Movies")) +
        File.listRoots()
            .filter { Kernel32.INSTANCE.GetDriveType(it.path) == WinNT.DRIVE_FIXED }
            .map { it.resolve("Family Movies") }

private fun linked(file: File): Boolean =
    if (Platform.isWindows())
        Kernel32.INSTANCE.GetFileAttributes(file.path) and WinNT.FILE_ATTRIBUTE_REPARSE_POINT != 0
    else Files.isSymbolicLink(file.toPath())

fun validFolder(file: File) =
    file.isAbsolute &&
        file.parentFile != null &&
        file.isDirectory &&
        file.canWrite() &&
        generateSequence(file) { it.parentFile }.none(::linked)

class MovieLibrary(
    initial: String,
    private val options: List<File>,
    private val discoverShare: (File) -> MovieShare? = ::windowsMovieShare,
    private val save: (String) -> Unit,
) {
    @Volatile private var folder = initial

    val needsFolder
        get() = folder.isEmpty()

    fun root(): File? = folder.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf(::validFolder)

    @Synchronized
    fun set(expected: String, selected: File) {
        check(folder == expected)
        require(validFolder(selected))
        save(selected.path)
        folder = selected.path
    }

    @Synchronized
    fun choose(path: String) {
        if (folder.isNotEmpty()) return
        val selected = requireNotNull(options.find { it.path == path })
        require(generateSequence(selected) { it.parentFile }.filter { it.exists() }.none(::linked))
        if (!selected.isDirectory) check(selected.mkdirs())
        set("", selected)
    }

    private fun scan(dir: File, folders: MutableList<String>? = null): List<MovieFile> {
        val files = mutableListOf<MovieFile>()
        Files.walkFileTree(
            dir.toPath(),
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(
                    path: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult {
                    if (linked(path.toFile())) return FileVisitResult.SKIP_SUBTREE
                    if (path != dir.toPath()) folders?.add(path.toString())
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(path: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val file = path.toFile()
                    if (attrs.isRegularFile && isMovieFile(file.name) && !linked(file)) {
                        val id = runCatching { movieId(file, attrs) }.getOrNull()
                        files.add(MovieFile(file.name, file.parent, attrs.size(), id))
                    }
                    return FileVisitResult.CONTINUE
                }
            },
        )
        return files.sortedWith(
            compareByDescending<MovieFile> { it.size }.thenBy { it.folder }.thenBy { it.name }
        )
    }

    @Synchronized
    fun delete(id: String): Result {
        require(id.length == 64)
        val selected =
            scan(checkNotNull(root())).singleOrNull { it.id == id } ?: return Result("Changed")
        val file = File(selected.folder, selected.name)
        return if (deleteMovie(file, id)) Result() else Result("Changed")
    }

    @Synchronized
    fun location(): LibraryLocation {
        if (needsFolder) return LibraryLocation()
        val dir = checkNotNull(root())
        return LibraryLocation(folder, discoverShare(dir), dir.usableSpace)
    }

    @Synchronized
    fun list(): PcLibrary {
        if (folder.isEmpty()) return PcLibrary(choices = options.map { it.path })
        val dir = checkNotNull(root())
        val folders = mutableListOf<String>()
        return PcLibrary(
            folder,
            free = dir.usableSpace,
            files = scan(dir, folders),
            folders = folders,
        )
    }
}
