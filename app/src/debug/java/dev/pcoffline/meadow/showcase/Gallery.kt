package dev.pcoffline.meadow.showcase

import dev.pcoffline.meadow.ui.requests.OpenLaterForm
import dev.pcoffline.meadow.ui.requests.LaterDraft
import dev.pcoffline.meadow.ui.LocalNow
import dev.pcoffline.meadow.enforcement.OpenNow
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.data.Days
import android.text.format.DateFormat
import androidx.compose.foundation.layout.fillMaxWidth
import dev.pcoffline.meadow.ui.components.MeadowCard
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.ui.limits.LimitSheet
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.data.LimitCardMode
import dev.pcoffline.meadow.data.LimitPreset
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.SealedText
import androidx.compose.material.icons.outlined.Bedtime
import dev.pcoffline.meadow.ui.limits.BreaksCard
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Grant
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.data.UserProfile
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.RequestType
import dev.pcoffline.meadow.data.LimitRequest
import dev.pcoffline.meadow.data.BeeStats
import dev.pcoffline.meadow.data.Connectivity
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.SharedPage
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.enforcement.PhoneMaker
import dev.pcoffline.meadow.enforcement.ProtectionState
import dev.pcoffline.meadow.enforcement.RestContent
import dev.pcoffline.meadow.ui.Badges
import dev.pcoffline.meadow.ui.MeadowTabBar
import dev.pcoffline.meadow.ui.SnackbarScope
import dev.pcoffline.meadow.ui.Tab
import dev.pcoffline.meadow.ui.auth.AuthScreen
import dev.pcoffline.meadow.ui.chat.ChatContent
import dev.pcoffline.meadow.ui.circle.People
import dev.pcoffline.meadow.ui.circle.PeopleContent
import dev.pcoffline.meadow.ui.circle.FriendPage
import dev.pcoffline.meadow.ui.components.OfflineBar
import dev.pcoffline.meadow.ui.components.SectionTitle
import dev.pcoffline.meadow.ui.components.TabTitle
import dev.pcoffline.meadow.ui.home.GardenContent
import dev.pcoffline.meadow.ui.home.GardenState
import dev.pcoffline.meadow.ui.limits.AsNowNote
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.DurationKeypadDialog
import dev.pcoffline.meadow.ui.limits.FineTune
import dev.pcoffline.meadow.ui.limits.FineTuneSheet
import dev.pcoffline.meadow.ui.limits.KeypadChoice
import dev.pcoffline.meadow.ui.limits.Picked
import dev.pcoffline.meadow.ui.limits.Stretch
import dev.pcoffline.meadow.ui.limits.WeekCard
import dev.pcoffline.meadow.ui.limits.WeekGuide
import dev.pcoffline.meadow.ui.limits.WeekLimit
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.TimerOff
import java.time.DayOfWeek
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorMenu
import dev.pcoffline.meadow.ui.limits.LimitCardMessage
import dev.pcoffline.meadow.ui.limits.PresetsList
import dev.pcoffline.meadow.ui.limits.SavePresetDialog
import dev.pcoffline.meadow.ui.components.flora.namedPlace
import dev.pcoffline.meadow.data.PLANTS_PER_THEME
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import dev.pcoffline.meadow.ui.profile.ProfileScreen
import dev.pcoffline.meadow.ui.requests.BeeStatsContent
import dev.pcoffline.meadow.ui.requests.RequestCard
import dev.pcoffline.meadow.ui.settings.PrivacyPreviewContent
import dev.pcoffline.meadow.ui.settings.SettingsScreen
import dev.pcoffline.meadow.ui.update.UpdatePhase
import dev.pcoffline.meadow.ui.setup.SetupScreen
import dev.pcoffline.meadow.ui.setup.StrictGateContent
import dev.pcoffline.meadow.ui.setup.ReportSave
import dev.pcoffline.meadow.ui.setup.TroubleshootContent
import dev.pcoffline.meadow.ui.stats.Period
import dev.pcoffline.meadow.ui.stats.PeriodStats
import dev.pcoffline.meadow.ui.stats.Selection
import dev.pcoffline.meadow.ui.stats.StatsContent
import dev.pcoffline.meadow.ui.stats.StatsUiState
import dev.pcoffline.meadow.ui.theme.DarkMode
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import java.time.LocalDate
import java.time.ZonedDateTime
import androidx.compose.runtime.CompositionLocalProvider
import dev.pcoffline.meadow.data.Weather
import dev.pcoffline.meadow.ui.components.LocalSkyWeather
import kotlinx.coroutines.flow.flowOf

/**
 * Debug builds only: every screen in each of its states, drawn from [DemoGarden], with the theme,
 * day or night, the weather in the sky and being offline switched from the list. Opened from its own launcher icon,
 * "Meadow screens". The data is made up; what a screen does when tapped (saving a limit, say)
 * still acts on whoever is signed in to this build.
 */
class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Gallery() }
    }
}

/**
 * One state of one screen. A state with [defaultScreen] is drawn by the Robolectric gallery tests
 * on Robolectric's default screen, not on their tall phone: there a dialog with a text field never
 * settles (`.agents/lessons.md`). The Pictures workflow draws every state on the emulator.
 */
internal class Scenario(val screen: String, val name: String, val defaultScreen: Boolean = false, val content: @Composable () -> Unit)

@Composable
internal fun Gallery(scenarios: List<Scenario> = Scenarios.all) {
    var open by rememberSaveable { mutableStateOf<Int?>(null) }
    var theme by rememberSaveable { mutableStateOf(GardenTheme.MEADOW) }
    var mode by rememberSaveable { mutableStateOf(DarkMode.LIGHT) }
    var offline by rememberSaveable { mutableStateOf(false) }
    // Null follows the phone's own weather setting.
    var weather by rememberSaveable { mutableStateOf<Weather?>(null) }
    // Offline here is pretend: the real state comes back on leaving the gallery.
    val wasOnline = remember { Connectivity.online.value }
    DisposableEffect(offline) {
        Connectivity.set(!offline)
        onDispose { Connectivity.set(wasOnline) }
    }
    MeadowTheme(theme, mode) {
        CompositionLocalProvider(LocalSkyWeather provides weather) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                val index = open
                if (index == null) {
                    ScenarioList(
                        scenarios, theme, mode, offline, weather,
                        onTheme = { theme = it }, onMode = { mode = it }, onOffline = { offline = it }, onWeather = { weather = it }, onOpen = { open = it },
                    )
                } else {
                    BackHandler { open = null }
                    // As in the app: below the status bar, with the offline strip on top.
                    Column(Modifier.fillMaxSize().statusBarsPadding()) {
                        OfflineBar()
                        Box(Modifier.weight(1f)) { SnackbarScope { scenarios[index].content() } }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScenarioList(
    scenarios: List<Scenario>,
    theme: GardenTheme,
    mode: DarkMode,
    offline: Boolean,
    weather: Weather?,
    onTheme: (GardenTheme) -> Unit,
    onMode: (DarkMode) -> Unit,
    onOffline: (Boolean) -> Unit,
    onWeather: (Weather?) -> Unit,
    onOpen: (Int) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        item { TabTitle(stringResource(R.string.gallery_label)) }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GardenTheme.entries.forEach { t ->
                    FilterChip(selected = t == theme, onClick = { onTheme(t) }, label = { Text("${t.emoji} ${stringResource(t.label)}") })
                }
            }
        }
        item {
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DarkMode.entries.forEach { m ->
                    FilterChip(selected = m == mode, onClick = { onMode(m) }, label = { Text(stringResource(m.label)) })
                }
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf(null) + Weather.entries).forEach { w ->
                    val label = w?.name?.lowercase()?.replace('_', ' ')?.replaceFirstChar { it.uppercase() } ?: "Phone's weather"
                    FilterChip(selected = w == weather, onClick = { onWeather(w) }, label = { Text(label) })
                }
            }
        }
        item {
            ListItem(
                headlineContent = { Text("Offline") },
                trailingContent = { Switch(checked = offline, onCheckedChange = null) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                modifier = Modifier.toggleable(value = offline, role = Role.Switch, onValueChange = onOffline),
            )
        }
        scenarios.withIndex().groupBy { it.value.screen }.forEach { (screen, states) ->
            item(key = screen) { SectionTitle(screen, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) }
            items(states, key = { "${it.value.screen}/${it.value.name}" }) { (i, scenario) ->
                ListItem(
                    headlineContent = { Text(scenario.name) },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                    modifier = Modifier.clickable { onOpen(i) },
                )
            }
        }
    }
}

@Composable
private fun WithTabs(tab: Tab, content: @Composable () -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = { MeadowTabBar(tab, Badges(requests = 1, invites = 1, chats = 1)) {} },
    ) { padding -> Box(Modifier.padding(padding).consumeWindowInsets(padding)) { content() } }
}

/** A screen of its own, below the status bar and above the navigation bar. */
@Composable
private fun Page(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().navigationBarsPadding()) { content() }
}

/** Growth, with its periods and days switched as in the app. */
@Composable
private fun Growth(start: StatsUiState) {
    var state by remember { mutableStateOf(start) }
    WithTabs(Tab.STATS) {
        StatsContent(
            state,
            onSelect = { state = if (it == Period.MONTH) DemoGarden.monthStats else if (it == Period.WEEK) DemoGarden.stats else Demo.day(Demo.yesterday) },
            onOpenDay = { state = Demo.day(it) },
        )
    }
}

/** Made-up states the screens need beyond [DemoGarden]'s. */
private object Demo {
    private const val MIN = 60_000L

    /** A public chat key for the gallery: any 32 bytes in Base64 count. */
    const val DEMO_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
    private val now get() = System.currentTimeMillis()
    val yesterday: LocalDate get() = LocalDate.now().minusDays(1)

    fun day(day: LocalDate): StatsUiState {
        val selection = Selection.ofDay(day, LocalDate.now())
        val apps = DemoGarden.stats.stats!!.apps.map { it.copy(ms = it.ms / 7) }
        return StatsUiState(selection, PeriodStats(selection, day, day, listOf(day to apps.sumOf { it.ms }), apps, apps.sumOf { it.ms }, 150 * MIN))
    }

    val missingDays: StatsUiState = DemoGarden.stats.let { s ->
        val stats = s.stats!!
        s.copy(stats = stats.copy(days = stats.days.mapIndexed { i, (d, ms) -> d to ms.takeIf { i > 1 } }, previousTotalMs = null))
    }

    val emergencyGarden: GardenState
        get() = DemoGarden.garden.copy(budgets = DemoGarden.garden.budgets.map { it.copy(emergencyUntilMillis = now + 30 * MIN) })

    val youtube = AppLimit("demo.youtube", "YouTube", 60, 0)

    /** YouTube with hours on weekdays, all day at weekends with a cap, and a weekly limit. */
    val youtubeWithHours = AppLimit(
        "demo.youtube", "YouTube", 60, 300,
        schedule = Schedule((1..5).associateWith { listOf(TimeWindow(480, 600), TimeWindow(1080, 1320)) }),
        caps = listOf(TimeCap(listOf(6, 7), 840, 1080, 30)),
    )

    /** Robin's limit presets (#255): no nights every day, and work hours off on weekdays. */
    val presets = listOf(
        LimitPreset("p0", "No nights", AppLimit("", "", 60, 0, schedule = Schedule.everyDay(TimeWindow(420, 1320)))),
        LimitPreset(
            "p1", "Work hours off",
            AppLimit("", "", 30, 0, schedule = Schedule((1..5).associateWith { listOf(TimeWindow(0, 540), TimeWindow(1080, 1440)) })),
        ),
    )

    /** Robin's chat with Maya once both have a chat key (#256). */
    val encryptedChat = DemoGarden.chat.copy(keys = mapOf(DemoGarden.robin.uid to DEMO_KEY, DemoGarden.maya.uid to DEMO_KEY))

    /**
     * Robin's chat with Maya: two messages from before it encrypted (#256), then encrypted ones.
     * With [unreadable], on a phone that doesn't have the key they were sealed to.
     */
    fun encryptedMessages(unreadable: Boolean = false): List<ChatMessage> {
        fun plain(id: String, from: UserProfile, text: String, minsAgo: Int) =
            ChatMessage(id, from.uid, text, MessageKind.TEXT, null, DemoGarden.now - minsAgo * MIN, pending = false)
        fun sealed(id: String, from: UserProfile, text: String, minsAgo: Int) = plain(id, from, if (unreadable) "" else text, minsAgo)
            .copy(sealed = SealedText("c2VhbGVk", DEMO_KEY, DEMO_KEY), unreadable = unreadable)
        return listOf(
            plain("e1", DemoGarden.maya, "How was the weekend without TikTok?", 95),
            plain("e2", DemoGarden.robin, "Great! I read a whole book 📚", 90),
            sealed("e3", DemoGarden.maya, "Proud of you 🌸", 20),
            sealed("e4", DemoGarden.robin, "Thanks! Reading hour tonight? 📖", 2),
        )
    }

    /** [preset] as a card in Maya's chat with Robin, from Maya, or from Robin when [mine]. */
    fun presetCard(preset: LimitPreset, mine: Boolean = false) = ChatMessage(
        "preset", if (mine) DemoGarden.robin.uid else DemoGarden.maya.uid, "", MessageKind.LIMIT, null, DemoGarden.now, pending = false,
        limit = preset.limit, limitMode = LimitCardMode.PRESET, presetName = preset.name,
    )

    /** [limit] as a card in Maya's chat with Robin, from Maya, or from Robin when [mine]. */
    fun limitCard(limit: AppLimit, mode: LimitCardMode, mine: Boolean = false) = ChatMessage(
        "limit", if (mine) DemoGarden.robin.uid else DemoGarden.maya.uid, "", MessageKind.LIMIT, null, DemoGarden.now, pending = false, limit = limit, limitMode = mode,
    )
    private val youtubeBudget get() = AppBudget(youtube, 52 * MIN, 240 * MIN, 0, 0)

    fun editor(bumblebees: Int, existing: AppLimit? = youtube, pending: Boolean = false, waiting: LimitRequest? = null) = LimitEditorState(
        existing = existing, appName = "YouTube", budget = youtubeBudget, bumblebeeCount = bumblebees,
        pending = waiting ?: DemoGarden.waitingAsk.copy(packageName = "demo.youtube", appName = "YouTube").takeIf { pending }, loaded = true,
    )

    /**
     * A full week: weekdays 10:00–22:00, Friday also to 24:00 and Saturday from 00:00 to 02:00,
     * weekends 06:00–22:00 and Sunday resting. Caps at weekends, and one past midnight on Friday.
     * Saturday has an hour of its own, and Sunday no limit.
     */
    val week = WeekLimit(
        schedule = Schedule(
            (1..4).associateWith { listOf(TimeWindow(600, 1320)) } +
                mapOf(5 to listOf(TimeWindow(600, 1080), TimeWindow(1320, 1440)), 6 to listOf(TimeWindow(0, 120), TimeWindow(360, 1320)), 7 to emptyList()),
        ),
        caps = listOf(TimeCap(listOf(6), 840, 1320, 30), TimeCap(listOf(5), 1320, 1560, 20)),
        daily = 30,
        weekly = 180,
        dayMinutes = mapOf(6 to 60, 7 to 0),
    )

    /**
     * Caps over allowed hours and outside them (#241): weekdays 10:00–18:00 and Sunday resting. A
     * cap on Monday to Wednesday from 16:00 to 21:00 goes past the end of the hours; Sunday's cap
     * is on a resting day.
     */
    val capsWeek = WeekLimit(
        schedule = Schedule((1..5).associateWith { listOf(TimeWindow(600, 1080)) } + mapOf(7 to emptyList())),
        caps = listOf(TimeCap(listOf(1, 2, 3), 960, 1260, 30), TimeCap(listOf(7), 600, 840, 45)),
        daily = 30,
        weekly = 0,
        dayMinutes = emptyMap(),
    )

    /** Ana's Instagram limit as it is, and her question to change it. */
    private val anaLimit = AppLimit(
        "demo.instagram", "Instagram", 30, 180,
        schedule = Schedule((1..7).associateWith { if (it == 7) emptyList() else listOf(TimeWindow(10 * 60, 16 * 60)) }),
        caps = listOf(TimeCap(listOf(7), 8 * 60, 12 * 60, 60)),
    )
    val changeFromAna = DemoGarden.askFromAna.copy(
        id = "r4", type = RequestType.CHANGE_LIMIT, minutes = 0, dailyMinutes = 45, weeklyMinutes = 180,
        schedule = Schedule((1..7).associateWith { if (it == 6) listOf(TimeWindow(10 * 60, 20 * 60)) else if (it == 7) listOf(TimeWindow.ALL_DAY) else listOf(TimeWindow(10 * 60, 16 * 60)) }),
        caps = listOf(TimeCap(listOf(1, 2, 3, 4, 5), 18 * 60, 22 * 60, 30)),
        message = "Weekends are for long calls with family.", usedMinutes = 25, allowedMinutes = 30, previous = anaLimit,
    )

    /** Ana asks for a later break on Instagram (#215). */
    val breaksFromAna = DemoGarden.askFromAna.copy(
        id = "r6", type = RequestType.CHANGE_LIMIT, minutes = 0, dailyMinutes = 30, weeklyMinutes = 0,
        breaks = Breaks(45, 60), message = "Long calls with family.", previous = AppLimit("demo.instagram", "Instagram", 30, 0, breaks = Breaks(30, 60)),
    )

    /** Ana asks to remove her limit on Instagram. */
    val removalFromAna = DemoGarden.askFromAna.copy(
        id = "r10", type = RequestType.REMOVE_LIMIT, minutes = 0, dailyMinutes = 0, weeklyMinutes = 0, message = "I only use it for work now.",
    )

    /** Ana's weekday hours as they are: 09:00–10:00 and 11:00–12:00, and all day at weekends. */
    private val anaHours = AppLimit(
        "demo.instagram", "Instagram", 30, 0,
        schedule = Schedule((1..5).associateWith { listOf(TimeWindow(9 * 60, 10 * 60), TimeWindow(11 * 60, 12 * 60)) }),
    )

    /** Ana asks to start an hour earlier on weekdays: only 09:00 changes (#250). */
    val hoursFromAna = DemoGarden.askFromAna.copy(
        id = "r7", type = RequestType.CHANGE_LIMIT, minutes = 0, dailyMinutes = 30, weeklyMinutes = 0, message = "",
        schedule = Schedule((1..5).associateWith { listOf(TimeWindow(8 * 60, 10 * 60), TimeWindow(11 * 60, 12 * 60)) }),
        previous = anaHours,
    )

    /**
     * Ana asks for an evening stretch on weekdays instead of the morning one, no Sunday, and a cap
     * past midnight on Friday (#250).
     */
    val stretchesFromAna = DemoGarden.askFromAna.copy(
        id = "r8", type = RequestType.CHANGE_LIMIT, minutes = 0, dailyMinutes = 30, weeklyMinutes = 0, message = "",
        schedule = Schedule((1..5).associateWith { listOf(TimeWindow(11 * 60, 12 * 60), TimeWindow(18 * 60, 20 * 60)) } + mapOf(7 to emptyList())),
        caps = listOf(TimeCap(listOf(5), 22 * 60, 25 * 60, 30)),
        previous = anaHours,
    )

    /** In a use with 12m until a break, and on a break for 40m more (#215). */
    val breaksGarden
        get() = DemoGarden.garden.let { g ->
            g.copy(
                budgets = g.budgets.map { b ->
                    val breaks = b.limit.copy(breaks = Breaks(30, 60))
                    when (b.limit.packageName) {
                        "demo.instagram" -> b.copy(limit = breaks, breakLeftMs = 12 * MIN, useStartedAt = now - 18 * MIN)
                        "demo.news" -> b.copy(limit = breaks, breakLeftMs = 0, breakUntilMillis = now + 40 * MIN)
                        else -> b
                    }
                },
            )
        }

    /** TikTok rests for a break after 30m in a row (#215). */
    val restBreak
        get() = rest.copy(
            budget = AppBudget(
                AppLimit("demo.tiktok", "TikTok", 60, 0, breaks = Breaks(30, 60)),
                usedTodayMs = 30 * MIN, usedWeekMs = 30 * MIN, bonusTodayMinutes = 0, bonusWeekMinutes = 0,
                breakLeftMs = 0, breakUntilMillis = now + 60 * MIN,
            ),
        )

    /** The same question, as one asked before Meadow kept the limit as it was. */
    val olderChangeFromAna = changeFromAna.copy(previous = null)

    /** Robin's own question to change YouTube's limit, still waiting. */
    val waitingChange = changeFromAna.copy(
        id = "r5", requesterId = DemoGarden.robin.uid, requesterName = DemoGarden.robin.displayName,
        packageName = "demo.youtube", appName = "YouTube", message = "", previous = youtube.copy(schedule = anaLimit.schedule, caps = anaLimit.caps),
    )

    private val rest = DemoGarden.rest
    val restWeek get() = rest.copy(budget = DemoGarden.budget("demo.tiktok", "TikTok", daily = 0, usedToday = 40, weekly = 300, usedWeek = 300))
    val restHours
        get() = rest.copy(
            budget = AppBudget(
                AppLimit("demo.tiktok", "TikTok", 0, 0, Schedule.everyDay(TimeWindow(17 * 60, 20 * 60))),
                usedTodayMs = 0, usedWeekMs = 0, bonusTodayMinutes = 0, bonusWeekMinutes = 0,
                outsideHours = true, untilScheduleChangeMs = 3 * 60 * MIN,
            ),
        )
    /** TikTok's 30m cap from 14:00 to 18:00 is used (#254). */
    val restCap
        get() = rest.copy(
            budget = AppBudget(
                AppLimit("demo.tiktok", "TikTok", 60, 0), usedTodayMs = 30 * MIN, usedWeekMs = 30 * MIN, bonusTodayMinutes = 0, bonusWeekMinutes = 0,
                capRemainingMs = 0, untilCapEndsMs = 2 * 60 * MIN,
            ),
        )

    /** The same cap, with no allowed hours for 3h after it. */
    val restCapThenClosed get() = rest.copy(budget = restCap.budget!!.copy(closedAfterRestMs = 3 * 60 * MIN))

    /** A break, with no allowed hours for 3h after it. */
    val restBreakThenClosed get() = rest.copy(budget = restBreak.budget!!.copy(closedAfterRestMs = 3 * 60 * MIN))

    /** Today's time is used, and tomorrow has no allowed hours. */
    val restDayThenClosed get() = rest.copy(budget = rest.budget!!.copy(untilDayEndsMs = 10 * 60 * MIN, closedAfterRestMs = 34 * 60 * MIN))

    /** Today's and this week's time are both used: the week ends last, so the ask is for it (#254). */
    val restDayAndWeek
        get() = rest.copy(
            budget = AppBudget(
                AppLimit("demo.tiktok", "TikTok", 30, 300), usedTodayMs = 30 * MIN, usedWeekMs = 300 * MIN, bonusTodayMinutes = 0, bonusWeekMinutes = 0,
                untilDayEndsMs = 10 * 60 * MIN, untilWeekEndsMs = 3 * 24 * 60 * MIN,
            ),
        )

    /** After a yes, by the grant's reason (#254). */
    private fun yes(budget: AppBudget, vararg reasons: RestReason) =
        rest.copy(budget = budget, grant = Grant("g", "demo.tiktok", 15, "", now, reasons.toList()))
    val restYesWeek get() = yes(restDayAndWeek.budget!!.copy(bonusTodayMinutes = 15, bonusWeekMinutes = 15), RestReason.WEEK, RestReason.DAY)
    val restYesHours get() = yes(restHours.budget!!.copy(outsideHoursAllowanceMs = 15 * MIN), RestReason.HOURS)
    val restYesCap get() = yes(restCap.budget!!.copy(capRemainingMs = 15 * MIN), RestReason.CAP)

    /** Robin asks about TikTok, for each reason it can rest (#254). */
    fun askFor(reason: RestReason) = DemoGarden.askFromAna.copy(
        packageName = "demo.tiktok", appName = "TikTok", minutes = 15, reasons = listOf(reason),
        capFrom = (14 * 60).takeIf { reason == RestReason.CAP }, capTo = (18 * 60).takeIf { reason == RestReason.CAP },
    )

    /** Ana asks to open YouTube the day after tomorrow, from 00:00 to 03:00. */
    fun openLater(today: LocalDate, total: Int? = null, breaks: Breaks? = null) = DemoGarden.askFromAna.copy(
        id = "r9", type = RequestType.OPEN_LATER, packageName = "demo.youtube", appName = "YouTube", minutes = 180, message = "The final is on then",
        usedMinutes = 52, allowedMinutes = 60, open = nightAfterNext(today).copy(totalMinutes = total, breaks = breaks),
    )

    fun nightAfterNext(today: LocalDate) = OpenTime(Days.key(today.plusDays(2)), 0, 180)

    /** Apps with a time approved ahead: TikTok's is to come, YouTube's is on, Instagram's has a total, News is on its break. */
    fun openGarden(today: LocalDate) = DemoGarden.garden.let { g ->
        g.copy(
            budgets = g.budgets.map { b ->
                when (b.limit.packageName) {
                    "demo.tiktok" -> b.copy(opensLater = nightAfterNext(today))
                    "demo.youtube" -> b.copy(open = OpenNow(endsInMs = 120 * MIN))
                    "demo.instagram" -> b.copy(open = OpenNow(endsInMs = 120 * MIN, totalLeftMs = 40 * MIN, usedMs = 20 * MIN))
                    "demo.news" -> b.copy(open = OpenNow(endsInMs = 120 * MIN, breaks = Breaks(30, 15)), breakLeftMs = 0, breakUntilMillis = now + 10 * MIN)
                    else -> b
                }
            },
        )
    }

    /** The cap ends in 2 hours, and a time approved ahead starts in one. */
    fun restApprovedFirst(now: ZonedDateTime) = now.plusHours(1).let { at ->
        val later = OpenTime(Days.key(at.toLocalDate()), at.hour * 60 + at.minute, 60)
        rest.copy(budget = restCap.budget!!.copy(opensLater = later, opensLaterInMs = 60 * MIN))
    }

    fun restOpensLater(today: LocalDate) = rest.copy(budget = DemoGarden.tiktok.copy(opensLater = nightAfterNext(today)))
    val restOpen get() = rest.copy(budget = DemoGarden.tiktok.copy(open = OpenNow(endsInMs = 120 * MIN)))
    val restOpenTotal get() = rest.copy(budget = DemoGarden.tiktok.copy(open = OpenNow(endsInMs = 120 * MIN, totalLeftMs = 40 * MIN, usedMs = 20 * MIN)))

    val restAsked get() = rest.copy(pendingRequest = DemoGarden.waitingAsk)
    val restYes get() = rest.copy(budget = DemoGarden.tiktok.copy(bonusTodayMinutes = 15))

    /** Its hours opened, with no yes from a Bumblebee. */
    val restOpenedByItself get() = rest.copy(budget = DemoGarden.tiktok.copy(usedTodayMs = 0, untilScheduleChangeMs = 4 * 60 * MIN), openedByItself = true)
    val restLimitGone get() = rest.copy(budget = null, limitGone = true, openedByItself = true)
    val restEmergency get() = rest.copy(budget = DemoGarden.tiktok.copy(emergencyUntilMillis = now + 30 * MIN))

    fun protection(essentials: Boolean, rest: Boolean) = ProtectionState(
        usageAccess = essentials, accessibility = essentials, notifications = rest, overlay = rest,
        deviceAdmin = rest, batteryUnrestricted = rest, notificationListener = essentials,
    )

    val noAnswers = BeeStats(0, 0, 0, 0, 0, 0, emptyList(), leniency = null)
}

internal object Scenarios {
    private val d = DemoGarden
    private val nobody = d.robin.copy(approverIds = emptyList(), approveeIds = emptyList())

    val all: List<Scenario> = listOf(
        Scenario("Welcome", "Intro, name and sign-in") { AuthScreen() },

        Scenario("Garden", "Lived in") { WithTabs(Tab.GARDEN) { GardenContent(d.robin, d.garden) } },
        Scenario("Garden", "Nothing planted yet") { WithTabs(Tab.GARDEN) { GardenContent(nobody, GardenState(loaded = true)) } },
        Scenario("Garden", "Setup unfinished") { WithTabs(Tab.GARDEN) { GardenContent(d.robin, d.garden.copy(essentialsReady = false)) } },
        Scenario("Garden", "Battery saver may stop Meadow") { WithTabs(Tab.GARDEN) { GardenContent(d.robin, d.garden.copy(batteryRestricted = true)) } },
        Scenario("Garden", "Breaks: one app in a use, one on a break") { WithTabs(Tab.GARDEN) { GardenContent(d.robin, Demo.breaksGarden) } },
        Scenario("Garden", "Times approved ahead: to come, on, with a total, on a break") {
            WithTabs(Tab.GARDEN) { GardenContent(d.robin, Demo.openGarden(LocalNow.current().toLocalDate())) }
        },
        Scenario("Garden", "Emergency unlock on") { WithTabs(Tab.GARDEN) { GardenContent(d.robin, Demo.emergencyGarden) } },
        Scenario("Garden", "Loading") { WithTabs(Tab.GARDEN) { GardenContent(d.robin, GardenState()) } },
    ) + Weather.entries.filter { it != Weather.CLEAR }.map { weather ->
        // The sky in each weather, over the lived-in garden; the clear sky is the state above.
        Scenario("Garden", "Weather: ${weather.name.lowercase().replace('_', ' ')}") {
            CompositionLocalProvider(LocalSkyWeather provides weather) { WithTabs(Tab.GARDEN) { GardenContent(d.robin, d.garden) } }
        }
    } + listOf(

        // The theme's five plants, as the time of their apps goes.
        Scenario("Plants", "All the time left") { Page { PlantSheet(1f) } },
        Scenario("Plants", "A third of the time left") { Page { PlantSheet(0.33f) } },
        Scenario("Plants", "A tenth of the time left") { Page { PlantSheet(0.1f) } },
        Scenario("Plants", "Time used up") { Page { PlantSheet(0f) } },
        Scenario("Plants", "Asleep") { Page { PlantSheet(1f, asleep = true) } },

        Scenario("Growth", "Week (tap Day, Week, Month, or a day of the month)") { Growth(d.stats) },
        Scenario("Growth", "Month") { Growth(d.monthStats) },
        Scenario("Growth", "A day") { Growth(Demo.day(Demo.yesterday)) },
        Scenario("Growth", "Days with no record") { Growth(Demo.missingDays) },
        Scenario("Growth", "No usage access") { WithTabs(Tab.STATS) { StatsContent(StatsUiState(hasPermission = false)) } },
        Scenario("Growth", "Loading") { WithTabs(Tab.STATS) { StatsContent(StatsUiState()) } },

        Scenario("People", "Everyone, with what's waiting") { WithTabs(Tab.PEOPLE) { PeopleContent(d.robin, d.people) } },
        Scenario("People", "Invites, to you and from you") {
            WithTabs(Tab.PEOPLE) {
                PeopleContent(d.robin, People(listOf(d.maya), listOf(d.ana), listOf(d.inviteToRobin), listOf(d.inviteFromRobin)))
            }
        },
        Scenario("People", "Nobody yet") { WithTabs(Tab.PEOPLE) { PeopleContent(nobody, People()) } },
        Scenario("People", "Bumblebees, no gardens yet") {
            WithTabs(Tab.PEOPLE) { PeopleContent(d.robin.copy(approveeIds = emptyList()), People(bumblebees = d.people.bumblebees, chats = d.people.chats)) }
        },
        Scenario("People", "Nobody wrote a bio") {
            WithTabs(Tab.PEOPLE) {
                PeopleContent(d.robin, People(bumblebees = d.people.bumblebees.map { it.copy(bio = "") }, lookingAfter = d.people.lookingAfter.map { it.copy(bio = "") }))
            }
        },
        Scenario("People", "Your answers as a Bumblebee") { Page { BeeStatsContent(d.beeStats) } },
        Scenario("People", "Your answers, none yet") { Page { BeeStatsContent(Demo.noAnswers) } },
        Scenario("People", "A friend's garden, all shared") { FriendDemo(d.anaPage) },
        Scenario("People", "A friend's garden, nothing shared") { FriendDemo(SharedPage(d.ana, null, null, null, null)) },
        Scenario("People", "A friend's garden, loading") { FriendDemo(d.anaPage, waiting = true) },
        Scenario("People", "A Bumblebee's limit, with hours and caps") {
            Page { LimitSheet(Demo.youtubeWithHours, "YouTube", stringResource(R.string.limit_sheet_theirs, d.ana.displayName), onDismiss = {}, onSuggest = {}, onCopy = {}) }
        },
        Scenario("People", "A Bumblebee's limit, with no hours or caps") {
            Page { LimitSheet(Demo.youtube, "YouTube", stringResource(R.string.limit_sheet_theirs, d.ana.displayName), onDismiss = {}, onSuggest = {}, onCopy = {}) }
        },

        Scenario("Chats", "A conversation") { Page { ChatDemo() } },
        Scenario("Chats", "A message that didn't send") { Page { ChatDemo(error = "Something went wrong. Try again.") } },
        Scenario("Chats", "A change to a limit, with what changes") { Page { ChatDemo(request = Demo.changeFromAna, from = d.ana) } },
        Scenario("People", "A change to a limit, with what changes") { ChangeDemo(Demo.changeFromAna) },
        Scenario("People", "A change asked before Meadow kept the old limit") { ChangeDemo(Demo.olderChangeFromAna) },
        Scenario("People", "A change to one time, struck and bold") { ChangeDemo(Demo.hoursFromAna) },
        Scenario("People", "A change that adds and removes hours, and adds a cap past midnight") { ChangeDemo(Demo.stretchesFromAna) },
        Scenario("People", "A change to Breaks") { ChangeDemo(Demo.breaksFromAna) },
        Scenario("People", "The removal of a limit") { ChangeDemo(Demo.removalFromAna) },
        Scenario("People", "More time today") { ChangeDemo(Demo.askFor(RestReason.DAY)) },
        Scenario("People", "More time this week") { ChangeDemo(Demo.askFor(RestReason.WEEK)) },
        Scenario("People", "Open outside its hours") { ChangeDemo(Demo.askFor(RestReason.HOURS)) },
        Scenario("People", "More time in a cap") { ChangeDemo(Demo.askFor(RestReason.CAP)) },
        Scenario("People", "More time in a late cap") { ChangeDemo(Demo.askFor(RestReason.CAP).copy(capFrom = 22 * 60, capTo = 23 * 60)) },
        Scenario("People", "Open later, with no rules") { ChangeDemo(Demo.openLater(LocalNow.current().toLocalDate())) },
        Scenario("People", "Open later, with a total and breaks") { ChangeDemo(Demo.openLater(LocalNow.current().toLocalDate(), 60, Breaks(30, 15))) },
        Scenario("People", "Ask for later, as it starts") { OpenLaterDemo() },
        Scenario("People", "Ask for later, past midnight with a total and breaks") { OpenLaterDemo(OpenTime("", 23 * 60, 120, 60, Breaks(30, 15))) },
        Scenario("People", "Ask for later, a time that has passed") { OpenLaterDemo(OpenTime("", 0, 180), today = true) },
        Scenario("People", "Ask for later, a time already open") { OpenLaterDemo(OpenTime("", 0, 180), open = true) },
        Scenario("People", "An end to a break") { ChangeDemo(Demo.askFor(RestReason.BREAK)) },
        Scenario("Chats", "A shared limit, with its week") {
            Page { ChatContent(d.robin, d.chat, listOf(Demo.limitCard(Demo.youtubeWithHours, LimitCardMode.SHARED))) }
        },
        Scenario("Chats", "A suggested limit with no hours or caps") {
            Page { ChatContent(d.robin, d.chat, listOf(Demo.limitCard(Demo.youtube, LimitCardMode.SUGGESTED))) }
        },
        Scenario("Chats", "A limit I shared") {
            Page { ChatContent(d.robin, d.chat, listOf(Demo.limitCard(Demo.youtubeWithHours, LimitCardMode.SHARED, mine = true))) }
        },
        Scenario("Chats", "A shared preset") { Page { ChatContent(d.robin, d.chat, listOf(Demo.presetCard(Demo.presets[1]))) } },
        Scenario("Chats", "A shared preset that I have") {
            Page {
                LimitCardMessage(
                    d.chat.id, Demo.presetCard(Demo.presets[1]), mine = false, fromBumblebee = false, senderName = d.maya.displayName, onCopy = {},
                    savePreset = { _, _ -> }, ownPresets = flowOf(Demo.presets),
                )
            }
        },
        Scenario("Chats", "A preset I shared") { Page { ChatContent(d.robin, d.chat, listOf(Demo.presetCard(Demo.presets[0], mine = true))) } },
        Scenario("Chats", "Encryption starts after older words") {
            Page { ChatContent(d.robin, Demo.encryptedChat, Demo.encryptedMessages()) }
        },
        Scenario("Chats", "Encrypted, before the first encrypted words") {
            Page { ChatContent(d.robin, Demo.encryptedChat, Demo.encryptedMessages().take(2)) }
        },
        Scenario("Chats", "Words this phone can't open") {
            Page { ChatContent(d.robin, Demo.encryptedChat, Demo.encryptedMessages(unreadable = true)) }
        },
        Scenario("Chats", "A closed chat") { Page { ChatContent(d.robin, null, emptyList()) } },
        Scenario("Chats", "Loading") { Page { ChatContent(d.robin, null, emptyList(), loading = true) } },

        Scenario("Limit", "Planting a new one") { EditorDemo(Demo.editor(bumblebees = 2, existing = null)) },
        Scenario("Limit", "Tending one, no Bumblebees") { EditorDemo(Demo.editor(bumblebees = 0)) },
        Scenario("Limit", "Tending one, with its plant chosen") {
            EditorDemo(Demo.editor(bumblebees = 0, existing = Demo.youtube.copy(plant = (namedPlace(Demo.youtube.packageName) + 2) % PLANTS_PER_THEME)))
        },
        Scenario("Limit", "Tending one, with Bumblebees (loosening asks)") { EditorDemo(Demo.editor(bumblebees = 2)) },
        Scenario("Limit", "Presets to start from") { EditorDemo(Demo.editor(bumblebees = 0).copy(presets = Demo.presets)) },
        Scenario("Limit", "Save as a preset", defaultScreen = true) { Page { SavePresetDialog(Demo.youtube, Demo.presets, onDismiss = {}, save = { _, _, _ -> }) } },
        Scenario("Limit", "Save as a preset, a name ready", defaultScreen = true) {
            Page { SavePresetDialog(Demo.youtube, Demo.presets, onDismiss = {}, save = { _, _, _ -> }, startName = "Evenings") }
        },
        Scenario("Limit", "Save as a preset, a name that is taken", defaultScreen = true) {
            Page { SavePresetDialog(Demo.youtube, Demo.presets, onDismiss = {}, save = { _, _, _ -> }, startName = "no nights") }
        },
        Scenario("Limit", "Save as a preset, a name too long", defaultScreen = true) {
            Page { SavePresetDialog(Demo.youtube, Demo.presets, onDismiss = {}, save = { _, _, _ -> }, startName = "Evenings and weekends, and holidays") }
        },
        Scenario("Limit", "Save as a preset, all 20 taken", defaultScreen = true) {
            val full = (0 until LimitPreset.MAX).map { Demo.presets[0].copy(id = "p$it", name = "Preset ${it + 1}") }
            Page { SavePresetDialog(Demo.youtube, full, onDismiss = {}, save = { _, _, _ -> }) }
        },
        Scenario("Limit", "Your week, with hours, caps and days' own limits") { WeekDemo(Demo.week) },
        Scenario("Limit", "Your week, a stretch picked") { WeekDemo(Demo.week, Picked.Hours(Stretch(5, 1320, 1440))) },
        Scenario("Limit", "Your week, caps over allowed and resting hours") { WeekDemo(Demo.capsWeek) },
        Scenario("Limit", "Your week, caps over allowed and resting hours, at night") {
            MeadowTheme(GardenTheme.MEADOW, DarkMode.DARK) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { WeekDemo(Demo.capsWeek) }
            }
        },
        Scenario("Limit", "Your week, a cap past midnight picked") { WeekDemo(Demo.week, Picked.Cap(1)) },
        Scenario("Limit", "Your week, a day picked") { WeekDemo(Demo.week, Picked.Day(6)) },
        Scenario("Limit", "Your week, nothing drawn yet") { WeekDemo(WeekLimit(null, emptyList(), 30, 0, emptyMap())) },
        Scenario("Limit", "Your week, zoomed in for 5-minute steps") { WeekDemo(Demo.week, step = 5) },
        Scenario("Limit", "Your week, waiting for an answer") { WeekDemo(Demo.week, waiting = true) },
        Scenario("Limit", "The keypad for an amount") {
            Page {
                DurationKeypadDialog(
                    "Daily limit", Icons.Outlined.Today, 90, 24 * 60, "Up to 24h a day.", listOf(15, 30, 45, 60, 90, 120), onDismiss = {},
                    choices = listOf(KeypadChoice(Icons.Outlined.TimerOff, "No limit") {}),
                ) {}
            }
        },
        Scenario("Limit", "Fine-tune hours") { Page { FineTuneSheet(FineTune(listOf(1, 2), 600, 1080), DayOfWeek.MONDAY, 10, onDismiss = {}) {} } },
        Scenario("Limit", "Fine-tune hours to midnight") { Page { FineTuneSheet(FineTune(listOf(5), 1320, 1440), DayOfWeek.MONDAY, 10, onDismiss = {}) {} } },
        Scenario("Limit", "Fine-tune hours that end before they start") { Page { FineTuneSheet(FineTune(listOf(1), 960, 600), DayOfWeek.MONDAY, 10, onDismiss = {}) {} } },
        Scenario("Limit", "Fine-tune with no day chosen") { Page { FineTuneSheet(FineTune(emptyList(), 600, 1080), DayOfWeek.MONDAY, 10, onDismiss = {}) {} } },
        Scenario("Limit", "Fine-tune a cap") { Page { FineTuneSheet(FineTune(listOf(6, 7), 840, 1320, 30), DayOfWeek.MONDAY, 10, onDismiss = {}) {} } },
        Scenario("Limit", "Fine-tune a cap that ends before it starts") { Page { FineTuneSheet(FineTune(listOf(5), 1260, 60, 30), DayOfWeek.MONDAY, 10, onDismiss = {}) {} } },
        Scenario("Limit", "Fine-tune a cap that ends the next day") { Page { FineTuneSheet(FineTune(listOf(5), 1260, 1500, 30), DayOfWeek.MONDAY, 10, onDismiss = {}) {} } },
        Scenario("Limit", "Fine-tune a cap shorter than its amount") { Page { FineTuneSheet(FineTune(listOf(1), 840, 860, 30), DayOfWeek.MONDAY, 10, onDismiss = {}) {} } },
        Scenario("Limit", "Breaks, off and on") { BreaksDemo() },
        Scenario("Limit", "The keypad for a break, under 6m") {
            Page {
                DurationKeypadDialog(
                    "Rest for", Icons.Outlined.Bedtime, 5, Breaks.REST_RANGE.last, "Up to 8h.", listOf(15, 30, 60, 120, 180), {},
                    min = Breaks.REST_RANGE.first, tooShort = "At least 6m.",
                ) {}
            }
        },
        Scenario("Limit", "The guide to the week") { Page { WeekGuide("YouTube", DayOfWeek.MONDAY) {} } },
        Scenario("Limit", "The guide to the week: tap a day") { Page { WeekGuide("YouTube", DayOfWeek.MONDAY, firstStep = 2) {} } },
        Scenario("Limit", "Waiting on a question") { EditorDemo(Demo.editor(bumblebees = 2, pending = true)) },
        Scenario("Limit", "Waiting on a change, with what changes") {
            EditorDemo(Demo.editor(bumblebees = 2, existing = Demo.waitingChange.previous, waiting = Demo.waitingChange))
        },

        Scenario("Resting app", "Time's up today") { RestContent("demo.tiktok", d.rest) },
        Scenario("Resting app", "This week's time is used") { RestContent("demo.tiktok", Demo.restWeek) },
        Scenario("Resting app", "Time for a break") { RestContent("demo.tiktok", Demo.restBreak) },
        Scenario("Resting app", "Outside its hours") { RestContent("demo.tiktok", Demo.restHours) },
        Scenario("Resting app", "A cap is used") { RestContent("demo.tiktok", Demo.restCap) },
        Scenario("Resting app", "A cap is used, and the hours are closed after it") { RestContent("demo.tiktok", Demo.restCapThenClosed) },
        Scenario("Resting app", "On a break, and the hours are closed after it") { RestContent("demo.tiktok", Demo.restBreakThenClosed) },
        Scenario("Resting app", "Today is used, and the hours are closed tomorrow") { RestContent("demo.tiktok", Demo.restDayThenClosed) },
        Scenario("Resting app", "Today's and this week's time are used") { RestContent("demo.tiktok", Demo.restDayAndWeek) },
        Scenario("Resting app", "A Bumblebee approved more this week") { RestContent("demo.tiktok", Demo.restYesWeek) },
        Scenario("Resting app", "A Bumblebee approved it outside its hours") { RestContent("demo.tiktok", Demo.restYesHours) },
        Scenario("Resting app", "A Bumblebee approved more in a cap") { RestContent("demo.tiktok", Demo.restYesCap) },
        Scenario("Resting app", "A time approved ahead comes before the cap ends") { RestContent("demo.tiktok", Demo.restApprovedFirst(LocalNow.current())) },
        Scenario("Resting app", "A time approved ahead is to come") { RestContent("demo.tiktok", Demo.restOpensLater(LocalNow.current().toLocalDate())) },
        Scenario("Resting app", "A time approved ahead is on") { RestContent("demo.tiktok", Demo.restOpen) },
        Scenario("Resting app", "A time approved ahead is on, with a total") { RestContent("demo.tiktok", Demo.restOpenTotal) },
        Scenario("Resting app", "Asked, waiting") { RestContent("demo.tiktok", Demo.restAsked) },
        Scenario("Resting app", "No Bumblebees") { RestContent("demo.tiktok", d.rest.copy(hasBumblebees = false)) },
        Scenario("Resting app", "Signed out") { RestContent("demo.tiktok", d.rest.copy(signedIn = false)) },
        Scenario("Resting app", "A Bumblebee approved") { RestContent("demo.tiktok", Demo.restYes) },
        Scenario("Resting app", "Its hours opened") { RestContent("demo.tiktok", Demo.restOpenedByItself) },
        Scenario("Resting app", "Its limit was removed") { RestContent("demo.tiktok", Demo.restLimitGone) },
        Scenario("Resting app", "The account is still loading") { RestContent("demo.tiktok", d.rest.copy(askKnown = false)) },
        Scenario("Resting app", "Emergency unlock") { RestContent("demo.tiktok", Demo.restEmergency) },

        Scenario("Protections", "Nothing on yet") { Page { SetupScreen(onDone = {}, read = { Demo.protection(essentials = false, rest = false) }) } },
        Scenario("Protections", "Essentials on") { Page { SetupScreen(onDone = {}, read = { Demo.protection(essentials = true, rest = false) }) } },
        Scenario("Protections", "Everything on") { Page { SetupScreen(onDone = {}, read = { Demo.protection(essentials = true, rest = true) }) } },
        Scenario("Protections", "Troubleshoot, essentials off") { TroubleshootDemo(Demo.protection(essentials = false, rest = false)) },
        Scenario("Protections", "Troubleshoot") { TroubleshootDemo(Demo.protection(essentials = true, rest = false)) },
        Scenario("Protections", "Troubleshoot, saving a usage report") { TroubleshootDemo(Demo.protection(essentials = true, rest = false), report = ReportSave.Saving) },
        Scenario("Protections", "Troubleshoot, usage report saved") {
            TroubleshootDemo(Demo.protection(essentials = true, rest = false), report = ReportSave.Saved("meadow-usage-2026-12-21.txt"))
        },
        Scenario("Protections", "Troubleshoot, usage report not saved") { TroubleshootDemo(Demo.protection(essentials = true, rest = false), report = ReportSave.Failed) },
        Scenario("Protections", "Troubleshoot, no limited apps") { TroubleshootDemo(Demo.protection(essentials = true, rest = false), limited = false) },
        Scenario("Protections", "Strict mode needs two settings") { Page { StrictGateContent(Demo.protection(essentials = true, rest = false)) } },

        Scenario("Settings", "Settings") { Page { SettingsScreen(d.robin, onBack = {}, onOpenSetup = {}, onOpenProfile = {}, onOpenLegal = {}) } },
        Scenario("Settings", "Limit presets") { PresetsDemo(Demo.presets) },
        Scenario("Settings", "Limit presets, none yet") { PresetsDemo(emptyList()) },
        Scenario("Settings", "Limit presets, loading") { PresetsDemo(null) },
        Scenario("Settings", "What your Bumblebees see") { Page { PrivacyPreviewContent(d.robin, d.today, d.progress, d.myLimits, save = {}) } },
        Scenario("Settings", "Profile") { Page { ProfileScreen(d.robin, onBack = {}) } },

        Scenario("Update", "A release with a highlight") { UpdateDemo.Popup(UpdateDemo.highlight) },
        Scenario("Update", "A release with only fixes") { UpdateDemo.Popup(UpdateDemo.fixes) },
        Scenario("Update", "A release with no notable change") { UpdateDemo.Popup(UpdateDemo.stability) },
        Scenario("Update", "Three missed versions") { UpdateDemo.Popup(UpdateDemo.missed) },
        Scenario("Update", "The picture can't load") { UpdateDemo.Popup(UpdateDemo.highlight, pictures = false) },
        Scenario("Update", "Downloading") { UpdateDemo.Popup(UpdateDemo.highlight, UpdatePhase.Downloading(0.42f)) },
        Scenario("Update", "Android asks for permission") { UpdateDemo.Popup(UpdateDemo.highlight, UpdatePhase.NeedsPermission) },
        Scenario("Update", "The download failed") {
            UpdateDemo.Popup(UpdateDemo.highlight, UpdatePhase.Failed(stringResource(R.string.update_failed_checksum)))
        },
        Scenario("Update", "Waiting for Android") { UpdateDemo.Popup(UpdateDemo.highlight, UpdatePhase.Installing) },
    )
}

@Composable
private fun FriendDemo(page: SharedPage, waiting: Boolean = false) {
    Page {
        Column(Modifier.fillMaxSize()) {
            BackTopBar(page.profile.displayName, onBack = {})
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) { FriendPage(page, waiting) }
        }
    }
}

@Composable
private fun ChatDemo(error: String? = null, request: LimitRequest = DemoGarden.request, from: UserProfile = DemoGarden.robin) {
    ChatContent(DemoGarden.robin, DemoGarden.chat, DemoGarden.messages, error = error, requestCard = { _, _ ->
        RequestCard(request.copy(requesterId = from.uid, requesterName = from.displayName), DemoGarden.robin.uid, Modifier.padding(horizontal = 12.dp), compact = true)
    })
}

/** People, with one question waiting for Robin: [request]. */
@Composable
private fun ChangeDemo(request: LimitRequest) {
    WithTabs(Tab.PEOPLE) {
        PeopleContent(DemoGarden.robin, DemoGarden.people.copy(incomingRequests = listOf(request), incomingInvites = emptyList(), outgoingRequests = emptyList()))
    }
}

/** The ask's form for a time to come, on a card: like [like], [today] if it says so, and with that time already [open]. */
@Composable
private fun OpenLaterDemo(like: OpenTime? = null, today: Boolean = false, open: Boolean = false) {
    val now = LocalNow.current()
    val is24 = DateFormat.is24HourFormat(LocalContext.current)
    var draft by remember {
        mutableStateOf(LaterDraft.starting(now, is24, like).let { if (today) it.copy(day = now.toLocalDate()) else it })
    }
    val approved = if (open) listOf(OpenTime(Days.key(now.toLocalDate().plusDays(1)), 60, 60)) else emptyList()
    Page {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
            MeadowCard(Modifier.fillMaxWidth()) { OpenLaterForm(draft, "YouTube", approved) { draft = it } }
        }
    }
}

/** The Breaks card off, and on with its two amounts (#215). */
@Composable
private fun BreaksDemo() {
    var on by remember { mutableStateOf<Breaks?>(Breaks(30, 60)) }
    Page {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            MeadowCard(Modifier.fillMaxWidth()) { BreaksCard(null, enabled = true) {} }
            MeadowCard(Modifier.fillMaxWidth()) { BreaksCard(on, enabled = true) { on = it } }
        }
    }
}

/** The week card alone, on a page, as the editor shows it. */
@Composable
private fun WeekDemo(start: WeekLimit, picked: Picked? = null, step: Int = 15, waiting: Boolean = false) {
    var limit by remember { mutableStateOf(start) }
    Page {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
            MeadowCard(Modifier.fillMaxWidth()) {
                WeekCard(limit, DayOfWeek.MONDAY, step, enabled = !waiting, onChange = { limit = it }, onStep = {}, onHelp = {}, waiting = waiting, startPicked = picked)
                if (waiting) AsNowNote()
            }
        }
    }
}

@Composable
private fun EditorDemo(state: LimitEditorState) {
    Page {
        Column(Modifier.fillMaxSize()) {
            BackTopBar(state.appName, onBack = {}) { LimitEditorMenu(onSave = {}, onOpenPresets = {}) }
            LimitEditor(Demo.youtube.packageName, state, onDone = {})
        }
    }
}

/** Limit presets: [presets], or loading while null. */
@Composable
private fun PresetsDemo(presets: List<LimitPreset>?) {
    Page {
        Column(Modifier.fillMaxSize()) {
            BackTopBar(stringResource(R.string.presets_title), onBack = {})
            PresetsList(presets, onShare = {}, delete = {})
        }
    }
}

@Composable
private fun TroubleshootDemo(state: ProtectionState, report: ReportSave = ReportSave.Idle, limited: Boolean = true) {
    val context = LocalContext.current
    val steps = remember { PhoneMaker.steps(context) }
    Page { TroubleshootContent(state, steps, hasLimitedApps = limited, report = report) }
}
