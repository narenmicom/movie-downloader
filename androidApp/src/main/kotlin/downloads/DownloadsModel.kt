package house.movies.downloads

import android.app.Application
import house.movies.*
import kotlinx.coroutines.flow.asStateFlow

class DownloadsModel(app: Application) : MovieFeature(app) {
    val online = repo.online.asStateFlow()

    fun enqueue(pc: Destination, release: Release) = work {
        repo.change { s ->
            if (s.queue.any { it.pc == pc.id && it.release.hash == release.hash }) s
            else s.copy(queue = s.queue + Ticket(uid(), pc.id, release))
        }
        schedule(getApplication(), false)
        repo.poll()
    }

    fun replace(ticket: Ticket, replacement: Ticket?) = work {
        repo.replace(ticket, replacement)
        if (replacement != null) repo.poll()
    }

    fun act(pc: Destination, transfer: Transfer, command: String) = work {
        repo.action(pc, transfer, command)
        repo.poll()
    }

    fun refresh() = work { repo.poll() }
}
