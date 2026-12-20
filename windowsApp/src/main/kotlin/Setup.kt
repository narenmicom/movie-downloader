package house.movies

import java.io.File
import java.nio.file.*
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

// Only initialise an unconfigured, stopped desktop profile. Never replace existing Web UI settings.
fun configureFreshProfile(file: File, password: String) {
    require(file.isFile)
    val original = file.readBytes()
    val text = original.decodeToString(throwOnInvalidSequence = true)
    require(!text.contains("WebUI", true))
    val header = Regex("""(?m)^\[Preferences]\r?$""").find(text) ?: error("Missing preferences")
    val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
    val hash =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, 100000, 512))
            .encoded
    val encoded = listOf(salt, hash).joinToString(":") { Base64.getEncoder().encodeToString(it) }
    val updated =
        text.replaceRange(
            header.range,
            listOf(
                    "[Preferences]",
                    "WebUI\\Enabled=true",
                    "WebUI\\Address=127.0.0.1",
                    "WebUI\\Port=8080",
                    "WebUI\\Username=family",
                    "WebUI\\Password_PBKDF2=\"@ByteArray($encoded)\"",
                )
                .joinToString("\r\n"),
        )
    val tmp = Files.createTempFile(file.parentFile.toPath(), "profile", ".tmp")
    try {
        Files.writeString(tmp, updated)
        check(original.contentEquals(file.readBytes()))
        Files.copy(
            file.toPath(),
            file.resolveSibling("qBittorrent.before-family-${uid()}.bak").toPath(),
        )
        Files.move(
            tmp,
            file.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    } finally {
        Files.deleteIfExists(tmp)
    }
}

fun autoSetup(): Config {
    require(System.getProperty("os.name").startsWith("Windows"))
    require(File(System.getenv("ProgramFiles"), "qBittorrent/qbittorrent.exe").isFile)
    require(
        ProcessHandle.allProcesses().noneMatch {
            it.info().command().orElse("").endsWith("qbittorrent.exe", true)
        }
    )
    val pass = uid() + uid()
    configureFreshProfile(File(System.getenv("APPDATA"), "qBittorrent/qBittorrent.ini"), pass)
    return Config("family", pass)
}
