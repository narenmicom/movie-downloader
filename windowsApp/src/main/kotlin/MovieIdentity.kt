package house.movies

import com.sun.jna.Memory
import com.sun.jna.Platform
import com.sun.jna.platform.win32.*
import com.sun.jna.platform.win32.WinNT.HANDLE
import java.io.File
import java.nio.file.attribute.BasicFileAttributes

private fun <T> withMovieHandle(file: File, deleting: Boolean, block: (HANDLE) -> T): T {
    val access = WinNT.FILE_READ_ATTRIBUTES or (if (deleting) WinNT.DELETE else 0)
    val share =
        if (deleting) WinNT.FILE_SHARE_READ
        else WinNT.FILE_SHARE_READ or WinNT.FILE_SHARE_WRITE or WinNT.FILE_SHARE_DELETE
    val handle =
        Kernel32.INSTANCE.CreateFile(
            file.path,
            access,
            share,
            null,
            WinNT.OPEN_EXISTING,
            WinNT.FILE_FLAG_OPEN_REPARSE_POINT,
            null,
        )
    check(handle != WinBase.INVALID_HANDLE_VALUE)
    try {
        return block(handle)
    } finally {
        Kernel32.INSTANCE.CloseHandle(handle)
    }
}

private fun windowsKey(handle: HANDLE): String {
    val size = WinBase.FILE_ID_INFO.sizeOf()
    return Memory(size.toLong()).use { info ->
        check(
            Kernel32.INSTANCE.GetFileInformationByHandleEx(
                handle,
                WinBase.FileIdInfo,
                info,
                WinDef.DWORD(size.toLong()),
            )
        )
        info.getByteArray(0, size).contentToString()
    }
}

internal fun movieId(file: File, attrs: BasicFileAttributes, handle: HANDLE? = null): String {
    val key =
        when {
            handle != null -> windowsKey(handle)
            Platform.isWindows() -> withMovieHandle(file, false, ::windowsKey)
            else -> checkNotNull(attrs.fileKey()).toString()
        }
    return digest(
        listOf(file.path, key, attrs.creationTime(), attrs.lastModifiedTime(), attrs.size())
            .joinToString("\u0000")
    )
}

internal fun deleteMovie(file: File, id: String): Boolean {
    fun sameMovie(handle: HANDLE?): Boolean {
        if (!validFolder(file.parentFile)) return false
        val attrs =
            java.nio.file.Files.readAttributes(
                file.toPath(),
                BasicFileAttributes::class.java,
                java.nio.file.LinkOption.NOFOLLOW_LINKS,
            )
        return attrs.isRegularFile && movieId(file, attrs, handle) == id
    }

    if (!Platform.isWindows()) {
        if (!sameMovie(null)) return false
        java.nio.file.Files.delete(file.toPath())
        return true
    }
    // Mark the verified handle for deletion so a path replacement cannot redirect the delete.
    return withMovieHandle(file, true) { handle ->
        if (!sameMovie(handle)) return@withMovieHandle false
        Memory(1).use { disposition ->
            disposition.setByte(0, 1)
            check(
                Kernel32.INSTANCE.SetFileInformationByHandle(
                    handle,
                    WinBase.FileDispositionInfo,
                    disposition,
                    WinDef.DWORD(1),
                )
            )
        }
        true
    }
}
