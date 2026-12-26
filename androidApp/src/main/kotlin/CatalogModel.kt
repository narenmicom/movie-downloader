package house.movies

import android.app.Application
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class CatalogStatus(val loading: Boolean = false, val error: String = "")

abstract class CatalogModel(app: Application, protected val catalog: CatalogReader) :
    MovieFeature(app) {
    private val progress = MutableStateFlow(CatalogStatus())
    val status = progress.asStateFlow()
    private val retries = MutableStateFlow(0)
    val retryCount = retries.asStateFlow()

    fun retry() {
        retries.value++
    }

    private var activeLoad: Job? = null

    protected suspend fun load(fetch: suspend () -> Page) {
        val job = currentCoroutineContext().job
        activeLoad = job
        var wait = 15000L
        try {
            while (true) {
                progress.value = CatalogStatus(loading = true)
                val data =
                    try {
                        fetch()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        if (activeLoad !== job) return
                        progress.value =
                            CatalogStatus(
                                error = (e as? VersionLookupError)?.message ?: "Search unavailable"
                            )
                        null
                    }
                if (activeLoad !== job) return
                if (data != null) {
                    progress.value = CatalogStatus()
                    if (data.stale == null) return
                }
                delay(wait)
                wait = (wait * 2).coerceAtMost(300000)
            }
        } finally {
            if (activeLoad === job) {
                progress.value = CatalogStatus()
                activeLoad = null
            }
        }
    }
}

@Composable
fun CatalogProgress(model: CatalogModel) {
    val status by model.status.collectAsState()
    if (status.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (status.error.isNotEmpty()) {
        Text(status.error, color = MaterialTheme.colorScheme.error)
        Pill("Retry") { model.retry() }
    }
}
