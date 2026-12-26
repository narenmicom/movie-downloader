package house.movies

import house.movies.downloads.Downloads
import house.movies.settings.Settings

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*

class TvPanelsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val pc = Destination("pc", "Family PC", "https://127.0.0.1:9443", "fixture")
    private val state = Library(pcs = listOf(pc), preferred = pc.id)

    private fun key(code: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code)
        ui.waitForIdle()
    }

    @Test
    fun categoriesLeadToTheirControls() {
        ui.setContent {
            CompositionLocalProvider(LocalTv provides true) {
                Settings(ViewModelProvider(ui.activity)[Movies::class.java], state)
            }
        }
        ui.onNodeWithText("Devices").performSemanticsAction(SemanticsActions.RequestFocus)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Preferences").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.onNodeWithText("Selection · Recommend").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        ui.onNode(isFocused()).assertTextEquals("Preferences")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Failures · on").assertExists()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Manage storage").assertIsFocused()
    }

    @Test
    fun controlsFollowASelectedTransferAcrossUpdates() {
        val transfer = Transfer("abc", "Sample", "downloading", 0.2, 0, 0, 1, "", "gen-1")
        val current = mutableStateOf(transfer)
        val vm = ui.runOnUiThread { ViewModelProvider(ui.activity)[Movies::class.java] }
        Repository.of(ui.activity).online.value += pc.id
        try {
            ui.setContent {
                val snapshot = Snapshot(listOf(current.value), 5242880)
                CompositionLocalProvider(LocalTv provides true) {
                    Downloads(vm, state.copy(snapshots = mapOf(pc.id to snapshot)))
                }
            }
            ui.onNodeWithText("Pause").assertDoesNotExist()
            ui.onNodeWithText("Sample · 20%", substring = true)
                .performSemanticsAction(SemanticsActions.RequestFocus)
            ui.waitForIdle()
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            ui.onNode(isFocused()).assertTextEquals("Pause")
            current.value = transfer.copy(progress = 0.4)
            ui.onNodeWithText("40%  ·", substring = true).assertExists()
            repeat(2) { key(KeyEvent.KEYCODE_DPAD_DOWN) }
            ui.onNode(isFocused()).assertTextEquals("Delete files")
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            ui.onNodeWithText("Delete for everyone").assertExists()
            current.value = transfer.copy(generation = "gen-2")
            ui.onNodeWithText("Delete for everyone").assertDoesNotExist()
            ui.onNodeWithText("Pause").assertDoesNotExist()
        } finally {
            Repository.of(ui.activity).online.value -= pc.id
        }
    }
}
