package house.movies.home

import android.app.Application
import house.movies.*
import kotlinx.coroutines.flow.*

class HomeModel
@JvmOverloads
constructor(app: Application, catalog: CatalogReader = Repository.of(app)) :
    CatalogModel(app, catalog) {
    private val latest = MutableStateFlow<Page?>(null)
    val page = latest.asStateFlow()
    private var fetched = 0L
    private val filter = MutableStateFlow("All")
    val language = filter.asStateFlow()

    fun selectLanguage(value: String) {
        filter.value = value
    }

    suspend fun refresh() {
        if (
            latest.value != null &&
                latest.value?.stale == null &&
                System.currentTimeMillis() - fetched < 600000
        )
            return
        load {
            catalog.browse("").also {
                latest.value = it
                fetched = System.currentTimeMillis()
            }
        }
    }
}
