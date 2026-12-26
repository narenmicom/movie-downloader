package house.movies

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import java.util.Date

val LocalTv = staticCompositionLocalOf { false }
val mint = Color(0xff79e2c6)
val muted = Color(0xffafc1d7)

@Composable
fun Pill(
    label: String,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    click: () -> Unit,
) {
    if (LocalTv.current) {
        androidx.tv.material3.Button(
            onClick = click,
            modifier = modifier,
            colors =
                androidx.tv.material3.ButtonDefaults.colors(
                    containerColor = if (selected) mint else Color(0xff253449),
                    contentColor = if (selected) Color(0xff062e27) else Color.White,
                    focusedContainerColor = Color.White,
                    focusedContentColor = Color(0xff101722),
                ),
        ) {
            androidx.tv.material3.Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    var focus by remember { mutableStateOf(false) }
    Button(
        click,
        modifier
            .onFocusChanged { focus = it.isFocused }
            .border(
                if (focus) 3.dp else 0.dp,
                if (focus) Color.White else Color.Transparent,
                RoundedCornerShape(16.dp),
            ),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(12.dp, 9.dp),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = if (selected) mint else Color(0xff253449),
                contentColor = if (selected) Color(0xff062e27) else Color.White,
            ),
    ) {
        Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Strip(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
fun Heading(label: String) =
    Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)

@Composable
fun Note(label: String) = Text(label, color = muted, style = MaterialTheme.typography.bodyMedium)

@Composable
fun Cycle(label: String, current: String, options: List<String>, set: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Pill("$label · $current", current !in listOf("All", "Any")) { expanded = true }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { s ->
                DropdownMenuItem(
                    { Text(s) },
                    {
                        set(s)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
fun Cached(page: Page?) {
    page?.stale?.let { Note("Saved results · ${Date(it)}") }
}

@Composable
fun Shelf(
    vm: Movies,
    movies: List<Movie>,
    page: Page? = null,
    topics: List<Movie> = page?.movies.orEmpty(),
) {
    if (movies.isEmpty()) Note("Nothing here yet")
    else
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(movies) { m ->
                var focus by remember { mutableStateOf(false) }
                val shape = RoundedCornerShape(16.dp)
                val colors = listOf(0xff274953, 0xff634245, 0xff45426d, 0xff705334)
                Column(
                    Modifier.width(148.dp)
                        .onFocusChanged { focus = it.isFocused }
                        .border(3.dp, if (focus) mint else Color.Transparent, shape)
                        .clickable {
                            vm.open(
                                m,
                                page?.releases.orEmpty().filter { it.movie.key == m.key },
                                topics = topics,
                            )
                        }
                        .padding(5.dp)
                ) {
                    Box(
                        Modifier.fillMaxWidth()
                            .height(160.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(colors[m.id.hashCode().mod(4)]), Color(0xff182234))
                                ),
                                shape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            m.name.uppercase(),
                            Modifier.padding(10.dp),
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Black,
                        )
                        if (m.poster.startsWith("$SOURCE/"))
                            AsyncImage(
                                m.poster,
                                null,
                                Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                    }
                    Text(
                        m.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Bold,
                    )
                    Note(
                        listOf(
                                m.year,
                                languages.firstOrNull { m.title.contains(it, true) }.orEmpty(),
                            )
                            .filter(String::isNotEmpty)
                            .joinToString(" · ")
                    )
                }
            }
        }
}

@Composable
internal fun ActionButtons(content: @Composable () -> Unit) {
    if (LocalTv.current) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    else Strip { content() }
}
