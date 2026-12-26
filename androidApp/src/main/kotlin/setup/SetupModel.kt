package house.movies.setup

import android.app.Application
import house.movies.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class Connection(val pc: Destination, val needsFolder: Boolean)

data class PairingState(
    val visit: String = "",
    val busy: Boolean = false,
    val connection: Connection? = null,
)

class SetupModel(app: Application) : MovieFeature(app) {
    private val pairing = MutableStateFlow(PairingState())
    val state = pairing.asStateFlow()

    suspend fun fingerprint(url: String) = withContext(Dispatchers.IO) { inspect(url) }

    fun connect(
        visit: String,
        url: String,
        cert: String,
        user: String,
        secret: String,
        name: String,
        prefer: Boolean,
    ) {
        if (pairing.value.busy) return
        pairing.value = PairingState(visit, busy = true)
        work {
            try {
                val pc = repo.connect(url, cert, user, secret, name, prefer)
                val needsFolder =
                    pc.cert.isNotEmpty() && runCatching { repo.needsFolder(pc) }.getOrDefault(false)
                pairing.value = PairingState(visit, connection = Connection(pc, needsFolder))
            } finally {
                pairing.update { it.copy(busy = false) }
            }
        }
    }
}
