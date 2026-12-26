package house.movies.settings

import android.app.Application
import house.movies.*

class SettingsModel(app: Application) : MovieFeature(app) {
    fun prefer(pc: Destination) = work { repo.change { it.copy(preferred = pc.id) } }

    fun move(pc: Destination) = work {
        repo.migrate(pc)
        repo.sync()
    }

    fun preference(key: String, value: String) = work {
        repo.change { old ->
            val updated = old.copy(prefs = old.prefs + (key to value))
            if (old.peers?.peer.isNullOrEmpty()) updated else updated.edit(key, value)
        }
    }

    fun toggleRetry() = work { repo.change { it.copy(automatic = !it.automatic) } }

    fun toggleCompleted() = work { repo.change { it.copy(completed = !it.completed) } }

    fun toggleFailures() = work { repo.change { it.copy(failures = !it.failures) } }

    fun share(command: String, peer: String = "") = work {
        repo.sync(command, peer)
        if (command == "Copy once" || command == "Keep in sync") report("Invitation sent")
    }
}
