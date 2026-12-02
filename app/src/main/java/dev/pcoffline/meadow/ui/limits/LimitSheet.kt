@file:OptIn(ExperimentalMaterial3Api::class)

package dev.pcoffline.meadow.ui.limits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.ui.components.AppIcon
import dev.pcoffline.meadow.ui.requests.LimitLines
import dev.pcoffline.meadow.ui.requests.limitLines

/**
 * A limit, bigger, in a sheet: whose it is ([whose]), its app ([appName]), its week read only and
 * its rows. [onSuggest] and [onCopy] show as buttons when given. Each closes the sheet first.
 */
@Composable
fun LimitSheet(
    limit: AppLimit,
    appName: String,
    whose: String,
    onDismiss: () -> Unit,
    onSuggest: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        LimitSheetContent(
            limit, appName, whose,
            onSuggest = onSuggest?.let { suggest -> { onDismiss(); suggest() } },
            onCopy = onCopy?.let { copy -> { onDismiss(); copy() } },
        )
    }
}

/** What [LimitSheet] shows. */
@Composable
internal fun LimitSheetContent(limit: AppLimit, appName: String, whose: String, onSuggest: (() -> Unit)?, onCopy: (() -> Unit)?) {
    val res = LocalResources.current
    val lines = remember(limit, res) { res.limitLines(limit, null) }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(limit.packageName, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(whose, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(appName, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            }
        }
        LimitWeek(limit, description = stringResource(R.string.limit_week_of, appName))
        LimitLines(lines, tinted = false)
        if (onSuggest != null || onCopy != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                onSuggest?.let { OutlinedButton(onClick = it, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.limit_menu_suggest_change)) } }
                onCopy?.let { FilledTonalButton(onClick = it, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.limit_menu_copy)) } }
            }
        }
    }
}
