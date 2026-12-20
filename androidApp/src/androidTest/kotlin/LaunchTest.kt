package house.movies

import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*

class PhoneTest {
    @get:Rule val ui = createAndroidComposeRule<Phone>()

    @Test
    fun touchNavigation() {
        ui.waitUntil(10000) {
            listOf("Choose a computer", "Discover").any {
                ui.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()
            }
        }
        if (ui.onAllNodesWithText("Choose a computer").fetchSemanticsNodes().isNotEmpty())
            ui.onNodeWithText("Browse movies first").performScrollTo().performClick()
        ui.onNodeWithText("Search movies").performClick()
        ui.onNodeWithText("More filters").performClick()
        ui.onNodeWithText("Year · All").assertExists()
        ui.onNodeWithText("Downloads").performClick()
        ui.onNodeWithText("Refresh").assertExists()
    }
}

class RemoteTest {
    @get:Rule val ui = createAndroidComposeRule<Television>()

    @Test
    fun remoteNavigation() {
        ui.waitUntil(10000) {
            listOf("Choose a computer", "Discover").any {
                ui.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()
            }
        }
        val device = InstrumentationRegistry.getInstrumentation()
        if (ui.onAllNodesWithText("Choose a computer").fetchSemanticsNodes().isNotEmpty())
            device.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        ui.waitUntil(5000) { ui.onAllNodesWithText("Discover").fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
        repeat(3) {
            if (ui.onAllNodes(hasText("Search") and isFocused()).fetchSemanticsNodes().isEmpty()) {
                device.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
                ui.waitForIdle()
            }
        }
        ui.onNodeWithText("Search").assertIsFocused()
        repeat(2) { device.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN) }
        ui.onNodeWithText("PC library").assertIsFocused()
        device.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.waitUntil(10000) {
            listOf("Refresh", "Connect a computer").any {
                ui.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()
            }
        }
        repeat(2) { device.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP) }
        device.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("More filters").assertExists()
    }
}
