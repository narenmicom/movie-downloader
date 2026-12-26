package house.movies

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.*

internal class PaneFocus {
    val controls = FocusRequester()
    var choice by mutableStateOf(FocusRequester.Default)
}

@Composable
internal fun TvPanes(
    menuWeight: Float,
    selection: Any,
    menu: @Composable (PaneFocus) -> Unit,
    panel: @Composable () -> Unit,
) {
    val focus = remember { PaneFocus() }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(
            Modifier.weight(menuWeight)
                .focusGroup()
                .verticalScroll(rememberScrollState())
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            menu(focus)
        }
        key(selection) {
            Column(
                Modifier.weight(1f)
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                    .onPreviewKeyEvent {
                        if (
                            it.key == Key.DirectionLeft &&
                                it.type == KeyEventType.KeyDown &&
                                focus.choice != FocusRequester.Default
                        ) {
                            focus.choice.requestFocus()
                            true
                        } else false
                    }
                    .focusRequester(focus.controls)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                panel()
            }
        }
    }
}

@Composable
internal fun TvChoice(title: String, selected: Boolean, focus: PaneFocus, select: () -> Unit) {
    val row = remember { FocusRequester() }
    DisposableEffect(row) {
        onDispose { if (focus.choice == row) focus.choice = FocusRequester.Default }
    }
    Pill(
        title,
        selected,
        Modifier.fillMaxWidth()
            .focusRequester(row)
            .focusProperties { right = focus.controls }
            .onFocusChanged {
                if (it.isFocused) {
                    focus.choice = row
                    select()
                }
            },
    ) {
        select()
        focus.controls.requestFocus()
    }
}
