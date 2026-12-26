package house.movies

import com.sun.jna.Platform
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable

@Serializable internal data class WindowsShare(val Name: String, val Path: String)

internal fun matchingShare(root: File, shares: List<WindowsShare>): MovieShare? {
    val folder = root.toPath().normalize()
    return shares
        .asSequence()
        .filter { folderComponent(it.Name) && !it.Name.endsWith('$') && it.Path.isNotBlank() }
        .map { it to File(it.Path).toPath().normalize() }
        .filter { (_, path) -> path.isAbsolute && folder.startsWith(path) }
        .sortedByDescending { (_, path) -> path.nameCount }
        .map { (share, path) ->
            MovieShare(
                share.Name,
                path.relativize(folder).map { it.toString() }.filter { it.isNotEmpty() },
            )
        }
        .firstOrNull { it.prefix.all(::folderComponent) }
}

internal fun windowsMovieShare(root: File): MovieShare? {
    if (!Platform.isWindows()) return null
    // Query existing local shares. The movie path and share names never enter the command.
    val script =
        """
        [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding
        ConvertTo-Json -Compress -InputObject @(Get-SmbShare -Special ${'$'}false -ErrorAction Stop | Select-Object Name,Path)
    """
            .trimIndent()
    return runCatching {
            val output = File.createTempFile("movie-shares-", ".json")
            try {
                val powershell =
                    File(
                        System.getenv("SystemRoot"),
                        "System32/WindowsPowerShell/v1.0/powershell.exe",
                    )
                val process =
                    ProcessBuilder(
                            powershell.path,
                            "-NoProfile",
                            "-NonInteractive",
                            "-Command",
                            script,
                        )
                        .redirectOutput(output)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start()
                try {
                    check(process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0)
                    matchingShare(
                        root,
                        json.decodeFromString<List<WindowsShare>>(
                            output.readText().removePrefix("\uFEFF")
                        ),
                    )
                } finally {
                    if (process.isAlive) process.destroyForcibly().waitFor()
                }
            } finally {
                output.delete()
            }
        }
        .getOrNull()
}
