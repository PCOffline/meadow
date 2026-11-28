package dev.pcoffline.meadow.ui.limits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.Breaks

/**
 * Breaks (#215): off, or a break after some use in a row and how long it lasts. Each amount opens
 * the keypad. On gives 30m, then a 1h break.
 */
@Composable
fun BreaksCard(breaks: Breaks?, enabled: Boolean, onChange: (Breaks?) -> Unit) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val title = stringResource(R.string.breaks_title)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            // A heading, as Your week's title is: a screen reader can jump to the card.
            Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { heading() }.toggleable(
                value = breaks != null,
                enabled = enabled,
                role = Role.Switch,
            ) { on -> onChange(if (on) Breaks(Breaks.DEFAULT_AFTER, Breaks.DEFAULT_REST) else null) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.LocalCafe, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 10.dp))
            // The row is the switch: one target, read once.
            Switch(checked = breaks != null, onCheckedChange = null, enabled = enabled)
        }
        if (breaks != null) {
            BreakRow(stringResource(R.string.breaks_after), Icons.Outlined.HourglassTop, breaks.afterMinutes, enabled) { editing = AFTER }
            BreakRow(stringResource(R.string.breaks_rest), Icons.Outlined.Bedtime, breaks.restMinutes, enabled) { editing = REST }
        }
    }
    val dismiss = { editing = null }
    when {
        breaks == null -> Unit
        editing == AFTER -> DurationKeypadDialog(
            stringResource(R.string.breaks_after), Icons.Outlined.HourglassTop, breaks.afterMinutes, Breaks.AFTER_RANGE.last,
            stringResource(R.string.breaks_after_max), listOf(15, 30, 45, 60, 90), dismiss,
        ) { onChange(breaks.copy(afterMinutes = it)); editing = null }
        editing == REST -> DurationKeypadDialog(
            stringResource(R.string.breaks_rest), Icons.Outlined.Bedtime, breaks.restMinutes, Breaks.REST_RANGE.last,
            stringResource(R.string.breaks_rest_max), listOf(15, 30, 60, 120, 180), dismiss,
            min = Breaks.REST_RANGE.first, tooShort = stringResource(R.string.breaks_rest_min),
        ) { onChange(breaks.copy(restMinutes = it)); editing = null }
    }
}

/** "Take a break after  [⧗ 30m ✎]": the text, then the field that opens the keypad. */
@Composable
private fun BreakRow(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, minutes: Int, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // The field says its label, so a screen reader hears it once.
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 12.dp).clearAndSetSemantics { })
        AmountField(label, icon, minutes, enabled, Modifier.width(FIELD_WIDTH), showLabel = false, onClick = onClick)
    }
}

private const val AFTER = "after"
private const val REST = "rest"
private val FIELD_WIDTH = 136.dp
