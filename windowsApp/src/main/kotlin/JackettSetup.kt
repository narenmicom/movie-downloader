package house.movies

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.*
import okhttp3.Cookie
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal fun installJackett() {
    val winget = File(System.getenv("LOCALAPPDATA"), "Microsoft/WindowsApps/winget.exe")
    val process =
        ProcessBuilder(
                winget.absolutePath,
                "install",
                "--id",
                "Jackett.Jackett",
                "--exact",
                "--source",
                "winget",
                "--interactive",
                "--no-upgrade",
            )
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    process.outputStream.close()
    check(process.waitFor(15, TimeUnit.MINUTES) && process.exitValue() == 0)
}

// Use a single local dashboard session. Password-protected instances use manual setup.
internal fun configureJackett(port: Int = 9117): String {
    val base = "http://127.0.0.1:$port"
    val login = Request.Builder().url("$base/UI/Login?cookiesChecked=1").build()
    val session =
        jackettHttp.newCall(login).execute().use { response ->
            Cookie.parseAll(login.url, response.headers).singleOrNull { it.name == "Jackett" }
                ?: throw Status(401)
        }
    fun api(path: String) =
        Request.Builder().url("$base/api/v2.0/$path").header("Cookie", "Jackett=${session.value}")
    fun read(path: String) = json.parseToJsonElement(jackettHttp.read(api(path).build()))

    val key = read("server/config").jsonObject.str("api_key")
    require(key.isNotBlank())
    val configured = read("indexers?configured=true").jsonArray
    if (configured.none { it.jsonObject.str("id") == "tamilmv" }) {
        val path = "indexers/tamilmv/config"
        val defaults = read(path).jsonArray.toString()
        val request =
            api(path).post(defaults.toRequestBody("application/json".toMediaType())).build()
        // Jackett checks the upstream site when adding an indexer.
        jackettHttp
            .newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
            .read(request)
    }
    return key
}
