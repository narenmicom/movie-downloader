package house.movies

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

abstract class MovieFeature(app: Application) : AndroidViewModel(app) {
    protected val repo = Repository.of(app)
    val library = repo.state.asStateFlow()
    private val notice = MutableStateFlow("")
    val message = notice.asStateFlow()

    protected fun report(text: String) {
        notice.value = text
    }

    protected fun work(block: suspend () -> Unit) = viewModelScope.launch { attempt(block) }

    suspend fun attempt(block: suspend () -> Unit) {
        report("")
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report(
                when ((e as? Status)?.status) {
                    401,
                    403 -> "Access denied. Check credentials or pair again."
                    else ->
                        "Could not confirm. Check the connection and refresh before trying again."
                }
            )
        }
    }
}

@Composable
fun FeatureMessage(model: MovieFeature) {
    val message by model.message.collectAsState()
    if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
}
