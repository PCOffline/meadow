package dev.pcoffline.meadow.ui.limits

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.ui.currentLocale
import java.time.DayOfWeek
import java.time.format.TextStyle

/** The height of a limit's week in a sheet. */
val SHEET_WEEK_HEIGHT = 168.dp

/** The height of the small week on a limit card in a chat. */
val CARD_WEEK_HEIGHT = 96.dp

/**
 * A limit's week, read only, as the week view draws it: the day names, then each day's hours from
 * 00 to 24, with its caps. Screen readers hear [description] for the whole week, or nothing when
 * it is null. With [onClick], a tap anywhere on the week calls it, and [clickLabel] says what it
 * does.
 */
@Composable
fun LimitWeek(
    limit: AppLimit,
    modifier: Modifier = Modifier,
    height: Dp = SHEET_WEEK_HEIGHT,
    description: String? = null,
    onClick: (() -> Unit)? = null,
    clickLabel: String? = null,
) {
    val week by AppGraph.store.weekRule.collectAsStateWithLifecycle()
    val days = weekFrom(week.first)
    val locale = currentLocale()
    // Named apart from the semantics action `onClick` that it calls.
    val tap = onClick
    Box(
        modifier.fillMaxWidth().clearAndSetSemantics {
            description?.let { contentDescription = it }
            if (tap != null) {
                role = Role.Button
                onClick(label = clickLabel) {
                    tap()
                    true
                }
            }
        },
    ) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = AXIS_WIDTH, bottom = 2.dp)) {
                days.forEach { day ->
                    Text(
                        DayOfWeek.of(day).getDisplayName(TextStyle.SHORT, locale),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            WeekGrid(
                schedule = limit.schedule,
                caps = limit.caps,
                days = days,
                step = DEFAULT_DRAG_STEP,
                hoursShown = 24f,
                scroll = rememberScrollState(),
                colors = weekColors(),
                picked = null,
                redrawing = null,
                enabled = false,
                onZoom = {},
                onTap = { _, _ -> },
                onDraw = { _, _, _ -> },
                onResize = { _, _, _ -> },
                onStill = {},
                onEditStart = { _, _ -> },
                dayDescription = { "" },
                dayActions = { emptyList() },
                height = height,
            )
        }
        // On top of the grid, which takes each tap for itself.
        if (tap != null) Box(Modifier.matchParentSize().clickable(onClick = tap))
    }
}
