package house.movies

import com.sun.jna.Platform
import com.sun.jna.platform.win32.COM.WbemcliUtil.WmiQuery
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WinError
import java.io.File

internal data class WindowsShare(val name: String, val path: String)

private enum class ShareProperty {
    NAME,
    PATH,
}

internal fun matchingShare(root: File, shares: List<WindowsShare>): MovieShare? {
    val folder = root.toPath().normalize()
    return shares
        .asSequence()
        .filter { folderComponent(it.name) && !it.name.endsWith('$') && it.path.isNotBlank() }
        .map { it to File(it.path).toPath().normalize() }
        .filter { (_, path) -> path.isAbsolute && folder.startsWith(path) }
        .sortedByDescending { (_, path) -> path.nameCount }
        .map { (share, path) ->
            MovieShare(
                share.name,
                path.relativize(folder).map { it.toString() }.filter { it.isNotEmpty() },
            )
        }
        .firstOrNull { it.prefix.all(::folderComponent) }
}

internal fun windowsMovieShare(root: File): MovieShare? {
    if (!Platform.isWindows()) return null
    return runCatching {
            val com = Ole32.INSTANCE
            val result = com.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED).toInt()
            // An existing apartment is usable, but only our own initialization must be balanced.
            check(result >= 0 || result == WinError.RPC_E_CHANGED_MODE)
            try {
                val rows =
                    WmiQuery("Win32_Share WHERE Type = 0", ShareProperty::class.java).execute(5000)
                val shares =
                    (0 until rows.resultCount).mapNotNull { row ->
                        val name =
                            rows.getValue(ShareProperty.NAME, row) as? String
                                ?: return@mapNotNull null
                        val path =
                            rows.getValue(ShareProperty.PATH, row) as? String
                                ?: return@mapNotNull null
                        WindowsShare(name, path)
                    }
                matchingShare(root, shares)
            } finally {
                if (result >= 0) com.CoUninitialize()
            }
        }
        .getOrNull()
}
