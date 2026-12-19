package uk.wardy.shiftwake.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

const val ADAPTIVE_COLUMN_TAG = "adaptiveColumn"
private val MAX_CONTENT_WIDTH = 600.dp

/** The window width class, recomputed on rotation and resizing. */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
fun windowWidthClass(): WindowWidthSizeClass {
    val c = LocalConfiguration.current
    return WindowSizeClass.calculateFromSize(DpSize(c.screenWidthDp.dp, c.screenHeightDp.dp)).widthSizeClass
}

/**
 * Compact screens use the whole width; Medium and Expanded screens get a centred column no wider than 600dp.
 * Set [scroll] to false when [content] scrolls by itself.
 */
@Composable
fun AdaptiveColumn(
    modifier: Modifier = Modifier,
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val compact = windowWidthClass() == WindowWidthSizeClass.Compact
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .testTag(ADAPTIVE_COLUMN_TAG)
                .widthIn(max = MAX_CONTENT_WIDTH)
                .fillMaxWidth()
                .let { if (scroll) it.verticalScroll(rememberScrollState()) else it.fillMaxSize() }
                .padding(horizontal = if (compact) 16.dp else 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

/**
 * A back button and optional title above [content], which is laid out in an [AdaptiveColumn].
 * Keeps clear of the system bars, cutouts and keyboard ([insets]) because the app draws edge to edge.
 */
@Composable
fun ScreenScaffold(
    title: String?,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    scroll: Boolean = true,
    insets: WindowInsets = WindowInsets.safeDrawing,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize().windowInsetsPadding(insets)) {
        if (onBack != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                TextButton(onClick = onBack) { Text("Back") }
            }
        }
        AdaptiveColumn(scroll = scroll) {
            if (title != null) {
                Text(
                    title,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { heading() },
                )
            }
            content()
        }
    }
}
