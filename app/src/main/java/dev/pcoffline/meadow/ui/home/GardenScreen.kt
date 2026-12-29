package dev.pcoffline.meadow.ui.home

import dev.pcoffline.meadow.ui.components.rememberIconColour
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import dev.pcoffline.meadow.ui.LocalSnackbarClearance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.ui.components.ShareCommitment
import dev.pcoffline.meadow.ui.components.asHeading
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.data.UserProfile
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.ui.components.AppIcon
import dev.pcoffline.meadow.ui.components.BloomFlower
import dev.pcoffline.meadow.ui.components.MeadowCard
import dev.pcoffline.meadow.ui.components.PersonAvatar
import dev.pcoffline.meadow.ui.components.SectionTitle
import dev.pcoffline.meadow.ui.components.SkyScene
import dev.pcoffline.meadow.ui.components.arcAt
import dev.pcoffline.meadow.ui.components.SleepyZs
import dev.pcoffline.meadow.ui.components.rememberResumedNow
import dev.pcoffline.meadow.ui.components.rememberSkyMood
import dev.pcoffline.meadow.ui.currentLocale
import dev.pcoffline.meadow.ui.durationText
import dev.pcoffline.meadow.ui.emergency.EmergencyBanner
import dev.pcoffline.meadow.ui.minutesText
import dev.pcoffline.meadow.ui.stateWhileVisible
import dev.pcoffline.meadow.ui.theme.Garden
import dev.pcoffline.meadow.ui.ticker
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.pcoffline.meadow.ui.requests.AskForTimeDialog
import dev.pcoffline.meadow.ui.closesAtText
import dev.pcoffline.meadow.ui.openTimeText
import dev.pcoffline.meadow.ui.opensAtText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import dev.pcoffline.meadow.ui.components.flora.plantsOf
import dev.pcoffline.meadow.ui.components.flora.plantFor

data class GardenState(
    val budgets: List<AppBudget> = emptyList(),
    val todayTotalMs: Long = 0L,
    val appsUsed: Int = 0,
    val essentialsReady: Boolean = true,
    /** Android may put Meadow to sleep to save battery. */
    val batteryRestricted: Boolean = false,
    val loaded: Boolean = false,
)

class GardenViewModel : ViewModel() {
    val state: StateFlow<GardenState> = combine(
        AppGraph.store.limits,
        AppGraph.store.grants,
        AppGraph.store.emergency,
        ticker(30_000L),
    ) { _, _, _, _ ->
        val usage = AppGraph.catalog.userFacing(AppGraph.engine.todayUsage())
        val protection = AppGraph.protection.current()
        GardenState(
            // A steady order: sorting by time left would shuffle the rows (and replay their
            // sprouting) every time one app's remaining time passed another's.
            budgets = AppGraph.engine.budgets().sortedBy { it.limit.appName.lowercase() },
            todayTotalMs = usage.values.sum(),
            appsUsed = usage.size,
            essentialsReady = protection.essentialsReady,
            batteryRestricted = !protection.batteryUnrestricted,
            loaded = true,
        )
    }.flowOn(Dispatchers.IO).stateWhileVisible(this, GardenState())
}

@Composable
fun GardenScreen(
    profile: UserProfile,
    onOpenSettings: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenSetup: () -> Unit,
    onPlantLimit: () -> Unit,
    onOpenLimit: (String) -> Unit,
    onOpenTroubleshoot: () -> Unit = {},
    viewModel: GardenViewModel = viewModel { GardenViewModel() },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var askFor by rememberSaveable { mutableStateOf<String?>(null) }
    GardenContent(
        profile, state, onOpenSettings, onOpenProfile, onOpenSetup, onPlantLimit, onOpenLimit,
        onOpenTroubleshoot = onOpenTroubleshoot,
        onAsk = { askFor = it },
    )
    askFor?.let { AskForTimeDialog(packageName = it, onDismiss = { askFor = null }) }
}

/** The garden itself, drawn from plain state (also used for previews and screenshots). */
@Composable
fun GardenContent(
    profile: UserProfile,
    state: GardenState,
    onOpenSettings: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    onOpenSetup: () -> Unit = {},
    onPlantLimit: () -> Unit = {},
    onOpenLimit: (String) -> Unit = {},
    onOpenTroubleshoot: () -> Unit = {},
    onAsk: (String) -> Unit = {},
    sides: PaddingValues = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues(),
) {
    val canAsk = profile.approverIds.isNotEmpty()
    // In landscape, a camera cutout or the navigation bar can take a side of the screen. The sky
    // reaches under it; the words, cards and buttons keep clear of it.
    val direction = LocalLayoutDirection.current
    val clear = Modifier.padding(start = sides.calculateStartPadding(direction), end = sides.calculateEndPadding(direction))
    Box(Modifier.fillMaxSize()) {
        // Room at the bottom so the last flowers can scroll clear of the Plant button.
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                // One item, so no gap is left when there's no emergency unlock to show.
                Column {
                    GardenHeader(profile, state, onOpenSettings, onOpenProfile, clear)
                    EmergencyBanner(clear.padding(start = 20.dp, end = 20.dp, top = 12.dp))
                }
            }

            if (!state.essentialsReady) {
                item(contentType = "notice") {
                    Notice(
                        clear,
                        emoji = "🍂",
                        text = stringResource(R.string.garden_notice_setup),
                        action = stringResource(R.string.garden_notice_setup_action),
                        onClick = onOpenSetup,
                    )
                }
            }
            if (state.essentialsReady && state.batteryRestricted) {
                item(contentType = "notice") {
                    Notice(
                        clear,
                        emoji = "🔋",
                        text = stringResource(R.string.garden_notice_battery),
                        action = stringResource(R.string.trouble_button),
                        onClick = onOpenTroubleshoot,
                    )
                }
            }

            item { SectionTitle(stringResource(R.string.garden_title), clear.padding(horizontal = 20.dp)) }

            if (state.loaded && state.budgets.isEmpty()) {
                item {
                    MeadowCard(clear.padding(horizontal = 20.dp).fillMaxWidth(), onClick = onPlantLimit) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BloomFlower(1f, plantsOf(Garden.theme).first(), Modifier.size(56.dp, 84.dp), sway = false)
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(R.string.garden_empty_title), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }

            items(state.budgets.chunked(2), key = { row -> row.joinToString { it.limit.packageName } }) { row ->
                // Both cards as tall as the taller one, so a line more on one doesn't stagger the row.
                Row(
                    Modifier.animateItem().then(clear).padding(horizontal = 20.dp).height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    row.forEach { budget ->
                        FlowerTile(
                            budget,
                            Modifier.weight(1f).fillMaxHeight(),
                            onAsk = if (canAsk && !budget.emergency) ({ onAsk(budget.limit.packageName) }) else null,
                        ) { onOpenLimit(budget.limit.packageName) }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        // Planting a limit is what the garden is for, so it's the one big button, always in reach.
        val plant = stringResource(R.string.garden_plant)
        // Snackbars sit above the button rather than over it (they'd take its taps), only while it's here.
        val clearance = LocalSnackbarClearance.current
        val density = LocalDensity.current
        DisposableEffect(clearance) { onDispose { clearance.height = 0.dp } }
        ExtendedFloatingActionButton(
            onClick = onPlantLimit,
            icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
            text = { Text(plant) },
            // Material keeps the label's text from screen readers, so the button names itself.
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .then(clear)
                .padding(16.dp)
                .onSizeChanged { clearance.height = with(density) { it.height.toDp() } + 16.dp }
                .semantics { contentDescription = plant },
        )
    }
}

@Composable
private fun GardenHeader(
    profile: UserProfile,
    state: GardenState,
    onOpenSettings: () -> Unit,
    onOpenProfile: () -> Unit,
    clear: Modifier = Modifier,
) {
    val mood = rememberSkyMood()
    val minutes by animateIntAsState((state.todayTotalMs / 60_000L).toInt(), tween(1100), label = "todayMinutes")
    val now = rememberResumedNow()
    val locale = currentLocale()
    val today = remember(now.toLocalDate(), locale) { now.toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)) }
    val density = LocalDensity.current
    // Where the top row (your picture and Settings) ends and today's total begins, within the
    // header: the sky between them is the sun's. They stay put while the garden scrolls, so the
    // header only redraws when its layout changes.
    val layout = remember { HeaderLayout() }
    var rowEnds by remember { mutableFloatStateOf(0f) }
    var totalStarts by remember { mutableFloatStateOf(0f) }
    var headerHeight by remember { mutableIntStateOf(0) }
    fun measure() {
        val header = layout.header ?: return
        val row = layout.row ?: return
        val total = layout.total ?: return
        if (!header.isAttached || !row.isAttached || !total.isAttached) return
        rowEnds = header.localPositionOf(row, Offset(0f, row.size.height.toFloat())).y
        totalStarts = header.localPositionOf(total, Offset.Zero).y
        headerHeight = header.size.height
    }
    Box(Modifier.fillMaxWidth().onGloballyPositioned { layout.header = it; measure() }) {
        val h = headerHeight.toFloat()
        // The sun (or moon) crosses that sky through the day, low on the left in the morning, high
        // at midday and low on the right in the evening, clear of the row above and the words below.
        val arc = arcAt(mood.progress)
        val highest = rowEnds + with(density) { SUN_BELOW_ROW.toPx() }
        val lowest = maxOf(highest, totalStarts - with(density) { SUN_ABOVE_TOTAL.toPx() })
        val y = lowest + (highest - lowest) * arc.y
        // SkyScene draws the sun 2% right of and 2% above where it's asked, so that comes back off.
        val celestial = if (h == 0f) Offset(0.82f, 0.5f) else Offset(arc.x - 0.02f, y / h + 0.02f)
        SkyScene(
            mood,
            Modifier.matchParentSize(),
            celestial = celestial,
            clearAbove = if (h == 0f) 0f else rowEnds / h,
            horizon = if (h == 0f) 0f else totalStarts / h,
        )
        Column(Modifier.statusBarsPadding().then(clear).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.onGloballyPositioned { layout.row = it; measure() },
            ) {
                Column(Modifier.weight(1f)) {
                    Text(today, style = MaterialTheme.typography.labelLarge, color = mood.onSky)
                    Text(
                        stringResource(R.string.garden_greeting, stringResource(mood.greeting), profile.avatar.nameWithEmoji(profile.displayName)),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.asHeading(),
                        color = mood.onSky,
                    )
                }
                IconButton(onClick = onOpenProfile) {
                    PersonAvatar(profile.avatar, size = 34.dp, contentDescription = stringResource(R.string.profile_open))
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.action_settings), tint = mood.onSky)
                }
            }
            // The sky the sun crosses.
            Spacer(Modifier.height(SUN_BAND))
            Text(
                stringResource(R.string.garden_screen_time_today),
                style = MaterialTheme.typography.labelLarge,
                color = mood.onSky,
                modifier = Modifier.onGloballyPositioned { layout.total = it; measure() },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                minutesText(minutes),
                style = MaterialTheme.typography.displaySmall.copy(fontSize = 46.sp),
                fontWeight = FontWeight.SemiBold,
                color = mood.onSky,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                pluralStringResource(R.plurals.garden_across_apps, state.appsUsed, state.appsUsed),
                style = MaterialTheme.typography.bodyMedium,
                color = mood.onSky,
            )
        }
    }
}

/** The garden header, its top row and today's total, as last laid out. */
private class HeaderLayout {
    var header: LayoutCoordinates? = null
    var row: LayoutCoordinates? = null
    var total: LayoutCoordinates? = null
}

/** The sky between the header's top row and today's total, where the sun travels. */
private val SUN_BAND = 116.dp

/** How far below the top row the sun's middle is at its highest: its rays end 10dp above the row. */
private val SUN_BELOW_ROW = 45.dp

/** How far above today's total the sun's middle is at its lowest: its glow ends just above it. */
private val SUN_ABOVE_TOTAL = 44.dp

@Composable
private fun FlowerTile(budget: AppBudget, modifier: Modifier, onAsk: (() -> Unit)?, onClick: () -> Unit) {
    // A chosen plant keeps its place in each theme's five. With no plant chosen, the plant is the
    // one in the theme nearest in colour to the app's icon.
    val plant = plantFor(budget.limit, Garden.theme, rememberIconColour(budget.limit.packageName))
    // A long press offers the limit's choices: share it as saved, or change it. A screen reader
    // offers sharing as an action on the card.
    var menu by remember { mutableStateOf(false) }
    val res = LocalResources.current
    val shareLabel = stringResource(R.string.limit_share)
    Box(modifier) {
        MeadowCard(
            Modifier.fillMaxSize().semantics {
                customActions = listOf(CustomAccessibilityAction(shareLabel) { ShareCommitment.openLimit(res, budget.limit); true })
            },
            onClick = onClick,
            onLongClick = { menu = true },
            onLongClickLabel = stringResource(R.string.garden_tile_options),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                BloomFlower(1f - budget.usedFraction, plant, Modifier.size(90.dp, 120.dp), asleep = budget.sleeping)
                AppIcon(budget.limit.packageName, Modifier.align(Alignment.TopStart), size = 28.dp)
                if (budget.exhausted) SleepyZs(Modifier.align(Alignment.TopEnd))
            }
            Text(
                budget.limit.appName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            Text(
                when {
                    budget.emergency -> stringResource(R.string.garden_tile_emergency)
                    budget.restingByBreak && budget.closedAfterRestMs == 0L && !budget.approvedFirst -> stringResource(R.string.garden_tile_on_break, opensAtText(budget.wakesInMs ?: 0L))
                    budget.sleeping -> budget.wakesInMs
                        ?.let { stringResource(R.string.garden_tile_resting_until, opensAtText(it)) }
                        ?: stringResource(R.string.garden_tile_resting_hours)
                    budget.exhausted && budget.approvedFirst ->
                        stringResource(R.string.garden_tile_resting_until, opensAtText(budget.wakesInMs ?: 0L))
                    budget.exhausted && RestReason.WEEK in budget.askReasons -> stringResource(R.string.garden_tile_resting_week)
                    budget.exhausted && budget.opensAfterTomorrow && budget.wakesInMs != null ->
                        stringResource(R.string.garden_tile_resting_until, opensAtText(budget.wakesInMs ?: 0L))
                    budget.exhausted -> stringResource(R.string.garden_tile_resting_today)
                    // A time approved ahead is on: it says when it ends.
                    budget.open != null -> closesAtText(budget.open.endsInMs).let { until ->
                        budget.open.totalLeftMs?.let { stringResource(R.string.garden_tile_left_until, durationText(it), until) }
                            ?: stringResource(R.string.garden_tile_open_until, until)
                    }
                    // A break that comes before the day's time, or with nothing else to say, is the news.
                    budget.showsBreak -> stringResource(R.string.garden_tile_until_break, durationText(budget.breakLeftMs ?: 0L))
                    else -> openText(budget)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (budget.exhausted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            if (budget.grantedTodayMinutes > 0) {
                Text(
                    stringResource(R.string.garden_tile_extra, minutesText(budget.grantedTodayMinutes)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            }
            budget.opensLater?.let {
                Text(
                    stringResource(R.string.garden_tile_opens_later, openTimeText(it)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            }
            if (onAsk != null) {
                TextButton(onClick = onAsk, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.garden_tile_ask), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(shareLabel) },
                leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                onClick = { menu = false; ShareCommitment.openLimit(res, budget.limit) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.limit_editor_existing)) },
                leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                onClick = { menu = false; onClick() },
            )
        }
    }
}

@Composable
private fun Notice(modifier: Modifier, emoji: String, text: String, action: String, onClick: () -> Unit) {
    MeadowCard(
        modifier.padding(horizontal = 20.dp).fillMaxWidth(),
        tint = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(emoji, fontSize = 22.sp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                TextButton(onClick = onClick, modifier = Modifier.padding(top = 2.dp)) { Text(action) }
            }
        }
    }
}

/** What an open app's card says: the limit that rests it next, and the time left under that limit. */
@Composable
private fun openText(budget: AppBudget): String = when (budget.nextRest) {
    RestReason.HOURS if !budget.outsideHours -> stringResource(R.string.garden_tile_open_until, opensAtText(budget.untilScheduleChangeMs ?: 0L))
    // Extra time outside the hours.
    RestReason.HOURS -> stringResource(R.string.garden_tile_left_today, durationText(budget.outsideHoursAllowanceMs))
    RestReason.CAP -> stringResource(R.string.garden_tile_left_cap, durationText(budget.capRemainingMs ?: 0L), opensAtText(budget.untilCapEndsMs ?: 0L))
    RestReason.WEEK -> stringResource(R.string.garden_tile_left_week, durationText(budget.weeklyRemainingMs ?: 0L))
    RestReason.DAY -> stringResource(R.string.garden_tile_left_today, durationText(budget.dailyRemainingMs ?: 0L))
    RestReason.BREAK, null -> stringResource(R.string.garden_tile_open)
}
