@file:OptIn(ExperimentalCoroutinesApi::class)

package dev.pcoffline.meadow.enforcement

import dev.pcoffline.meadow.ui.components.rememberIconColour
import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.data.Sites
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.ui.components.asHeading
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.Grant
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.data.LimitRequest
import dev.pcoffline.meadow.data.ProfileState
import dev.pcoffline.meadow.data.RequestStatus
import dev.pcoffline.meadow.data.RequestType
import dev.pcoffline.meadow.ui.LocalSnackbar
import dev.pcoffline.meadow.ui.components.AppIcon
import dev.pcoffline.meadow.ui.components.BloomFlower
import dev.pcoffline.meadow.ui.components.FallingPetals
import dev.pcoffline.meadow.ui.components.MeadowCard
import dev.pcoffline.meadow.ui.components.PetalBurst
import dev.pcoffline.meadow.ui.components.SkyMood
import dev.pcoffline.meadow.ui.components.SkyScene
import dev.pcoffline.meadow.ui.components.SleepyZs
import dev.pcoffline.meadow.ui.durationText
import dev.pcoffline.meadow.ui.emergency.EmergencyDialog
import dev.pcoffline.meadow.ui.minutesText
import dev.pcoffline.meadow.ui.closesAtText
import dev.pcoffline.meadow.ui.openTimeText
import dev.pcoffline.meadow.ui.opensAtText
import dev.pcoffline.meadow.ui.requests.AskForTimeDialog
import dev.pcoffline.meadow.ui.stateWhileVisible
import dev.pcoffline.meadow.ui.theme.Garden
import dev.pcoffline.meadow.ui.theme.MeadowAppTheme
import dev.pcoffline.meadow.ui.ticker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import java.util.concurrent.atomic.AtomicBoolean
import dev.pcoffline.meadow.ui.components.flora.plantFor

/** The calm screen shown in place of an app whose time is up. */
class BlockActivity : ComponentActivity() {
    private val packageState = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        packageState.value = intent.getStringExtra(EXTRA_PACKAGE)
        // Not tied to the lifecycle: one that comes and goes left back to the system at times, which
        // shrank the screen away into the app it covers.
        onBackPressedDispatcher.addCallback(object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })
        setContent {
            MeadowAppTheme {
                val pkg by packageState.collectAsStateWithLifecycle()
                pkg?.let { RestScreen(it, onHome = ::goHome, onOpen = ::openApp) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Kept as the screen's own, so Open reads the browser it now names.
        setIntent(intent)
        packageState.value = intent.getStringExtra(EXTRA_PACKAGE)
    }

    override fun onResume() {
        super.onResume()
        packageState.value?.let {
            markShown(it)
            showing = it
        }
    }

    override fun onPause() {
        showing = null
        super.onPause()
    }

    /** Home, fading out the same way however it's asked for, instead of the launcher's zoom. */
    private fun goHome() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(home, ActivityOptions.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out).toBundle())
        finish()
        fadeOut()
    }

    @Suppress("DEPRECATION")
    private fun fadeOut() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, android.R.anim.fade_in, android.R.anim.fade_out)
        } else {
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    /** Opens the app again, or a website in the browser it was open in (or any, if that's gone). */
    private fun openApp(pkg: String) {
        val browser = intent.getStringExtra(EXTRA_BROWSER)
        val opened = openIntents(pkg, browser).any { runCatching { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
        if (!opened) Log.w(TAG, "Nothing could open what was resting")
        finish()
    }

    companion object {
        const val EXTRA_PACKAGE = "package"
        /** For a website: the browser it was open in, to open it there again. */
        const val EXTRA_BROWSER = "browser"
        private const val TAG = "BlockActivity"

        /** What opens [pkg] again, best first: a website in [browser], then in any browser; an app itself. */
        internal fun Context.openIntents(pkg: String, browser: String?): List<Intent> {
            val domain = Sites.domainOf(pkg) ?: return listOfNotNull(packageManager.getLaunchIntentForPackage(pkg))
            val site = Intent(Intent.ACTION_VIEW, "https://$domain".toUri())
            return listOfNotNull(browser?.let { Intent(site).setPackage(it) }, site)
        }

        /** The app the screen last showed for, and when (elapsed realtime). */
        @Volatile private var lastShown: Pair<String, Long>? = null

        /** The app the screen is on screen for right now, if it is. */
        @Volatile internal var showing: String? = null

        /** Whether the screen is on screen for [packageName] right now. */
        fun isShowingFor(packageName: String): Boolean = showing == packageName

        internal fun markShown(packageName: String) {
            lastShown = packageName to SystemClock.elapsedRealtime()
        }

        /** Whether the screen has shown for [packageName] since [since] (elapsed realtime). */
        fun shownSince(packageName: String, since: Long): Boolean =
            lastShown?.let { (pkg, at) -> pkg == packageName && at >= since } == true

        fun launch(context: Context, packageName: String, browser: String? = null) {
            val intent = Intent(context, BlockActivity::class.java)
                .putExtra(EXTRA_PACKAGE, packageName)
                .putExtra(EXTRA_BROWSER, browser)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            try {
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                // Can't happen for our own activity; guarded so enforcement never crashes the service.
            }
        }
    }
}

data class RestState(
    val appName: String = "",
    val budget: AppBudget? = null,
    val signedIn: Boolean = false,
    val hasBumblebees: Boolean = false,
    val pendingRequest: LimitRequest? = null,
    /** The latest extra time granted for the app: after a yes, the screen says what it gives (#254). */
    val grant: Grant? = null,
    /** The app's limit was removed, so nothing rests it. */
    val limitGone: Boolean = false,
    /** Open with no yes from a Bumblebee: its rest ended, or its limit changed or was removed. */
    val openedByItself: Boolean = false,
    /** Whether the account and its waiting request are read. Until then, the screen says nothing of who to ask. */
    val askKnown: Boolean = true,
) {
    val unlocked: Boolean get() = limitGone || (budget != null && !budget.exhausted)

    /** Open after a Bumblebee's yes. */
    val approved: Boolean get() = unlocked && !openedByItself && budget?.emergency != true
}

/**
 * What the rest screen shows. [budgetOf] gives an app's budget, reading the usage log afresh when
 * asked to (the engine's own, outside tests).
 */
class RestViewModel(
    private val packageName: String,
    private val budgetOf: (packageName: String, forceRefresh: Boolean) -> AppBudget? = AppGraph.engine::budget,
) : ViewModel() {
    /**
     * Each time the screen starts showing, its first budget reads the day's usage log afresh. Later
     * budgets, on each change and tick, use the engine's last reading. Grants and unlocks are read
     * live, so they show at once. The app behind the screen is not in use, so its usage stays the same.
     */
    private val firstRead = AtomicBoolean(true)

    /** The screen is showing again (it can come back for the same app): its next budget reads afresh. */
    fun shownAgain() {
        firstRead.set(true)
    }

    /** The request that waits for an answer, and whether it has been read: offline, that takes a while. */
    private class Waiting(val read: Boolean, val request: LimitRequest?)

    private val waiting = AppGraph.sync.profile.map { (it as? ProfileState.Ready)?.profile?.uid }.distinctUntilChanged().flatMapLatest { uid ->
        if (uid == null) return@flatMapLatest flowOf(Waiting(read = true, request = null))
        AppGraph.requests.outgoing(uid).map { requests ->
            Waiting(
                read = true,
                request = requests.firstOrNull {
                    it.type == RequestType.EXTRA_TIME && it.packageName == packageName &&
                        it.status == RequestStatus.PENDING && it.dayKey == Days.todayKey()
                },
            )
        }.onStart { emit(Waiting(read = false, request = null)) }
    }

    /**
     * The app's grants when it last rested here; null before that. A yes is a grant that came
     * since: without one, the app opened by itself.
     */
    private var grantsAtRest: Set<String>? = null

    val state: StateFlow<RestState> = combine(
        AppGraph.store.grants,
        AppGraph.store.emergency,
        AppGraph.sync.profile,
        waiting,
        ticker(15_000L),
    ) { grants, _, profileState, waiting, _ ->
        val profile = (profileState as? ProfileState.Ready)?.profile
        val budget = budgetOf(packageName, firstRead.getAndSet(false))
        // These grants are never newer than the budget. A yes that comes as the budget is read shows
        // with the next state, and never counts as one from before the rest.
        val given = grants.filter { it.packageName == packageName && it.open == null }
        if (budget?.exhausted == true) grantsAtRest = given.mapTo(mutableSetOf()) { it.id }
        val approved = budget?.open != null || grantsAtRest?.let { before -> given.any { it.id !in before } } == true
        RestState(
            appName = AppGraph.engine.limitFor(packageName)?.appName ?: AppGraph.catalog.label(packageName),
            budget = budget,
            signedIn = profile != null,
            hasBumblebees = profile?.approverIds?.isNotEmpty() == true,
            // Unanswered requests expire; the ticker notices before the backend settles it.
            pendingRequest = waiting.request?.takeIf { RequestStatus.effective(it.status, it.createdAtMillis) == RequestStatus.PENDING },
            grant = given.maxByOrNull { it.atMillis },
            limitGone = budget == null,
            openedByItself = budget == null || (!budget.exhausted && !budget.emergency && !approved),
            askKnown = waiting.read && profileState !is ProfileState.Loading && profileState !is ProfileState.Unavailable,
        )
    }.flowOn(Dispatchers.IO).stateWhileVisible(this, RestState(appName = nameNow(), askKnown = false))

    /** The app's name without a wait, for the first frame. */
    private fun nameNow(): String =
        AppGraph.store.limits.value.firstOrNull { it.packageName == packageName }?.appName ?: AppGraph.catalog.label(packageName)
}

/**
 * A resting app's calm sky, whatever the hour: a dusk sky with the moon out on a dark page, and a
 * soft evening sky on a light one. It follows the chosen look, as every other sky does (#74).
 */
internal fun restingSky(dark: Boolean): SkyMood = if (dark) {
    SkyMood(
        top = Color(0xFF3B3F63),
        bottom = Color(0xFFB8A9C9),
        night = true,
        onSky = Color(0xFFF3EEE2),
        greeting = R.string.greeting_night,
    )
} else {
    SkyMood(
        top = Color(0xFFE6D3EC),
        bottom = Color(0xFFF9E4D6),
        night = false,
        onSky = Color(0xFF3E3A32),
        greeting = R.string.greeting_evening,
    )
}

@Composable
private fun RestScreen(pkg: String, onHome: () -> Unit, onOpen: (String) -> Unit) {
    val viewModel = viewModel(key = "rest-$pkg") { RestViewModel(pkg) }
    LifecycleStartEffect(viewModel) {
        viewModel.shownAgain()
        onStopOrDispose { }
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    RestContent(pkg, state, onHome, onOpen)
}

/** The resting screen, drawn from plain state (also used for previews and screenshots). */
@Composable
internal fun RestContent(pkg: String, state: RestState, onHome: () -> Unit = {}, onOpen: (String) -> Unit = {}) {
    val snackbar = remember { SnackbarHostState() }
    // Keyed by the app: this screen is reused when another app's time runs out (onNewIntent), and
    // an open dialog or what the last app's budget was must not carry over to the next one.
    var asking by rememberSaveable(pkg) { mutableStateOf(false) }
    var emergency by rememberSaveable(pkg) { mutableStateOf(false) }

    // Petals when a Bumblebee's yes arrives while this screen is open.
    var burst by remember(pkg) { mutableIntStateOf(0) }
    var wasApproved by remember(pkg) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(pkg, state.approved, state.budget != null) {
        if (state.budget == null) return@LaunchedEffect
        if (wasApproved == false && state.approved) burst++
        wasApproved = state.approved
    }

    CompositionLocalProvider(LocalSnackbar provides snackbar) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            SkyScene(restingSky(dev.pcoffline.meadow.ui.theme.LocalDarkTheme.current), Modifier.fillMaxSize())
            FallingPetals(Modifier.fillMaxSize(), count = 8)
            // Centred when it fits; scrolls in landscape or with large text, so every button stays reachable.
            BoxWithConstraints(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                        .statusBarsPadding().navigationBarsPadding().padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                ) {
                    AppIcon(pkg, size = 56.dp)
                    Box {
                        BloomFlower(
                            // The app's own plant, as in the garden: in bloom when it is open again.
                            if (state.unlocked) 0.9f else 0f, plantFor(pkg, Garden.theme, state.budget?.limit?.plant, rememberIconColour(pkg)), Modifier.size(110.dp, 150.dp),
                            asleep = !state.unlocked && state.budget?.sleeping == true,
                        )
                        if (!state.unlocked) SleepyZs(Modifier.align(Alignment.TopEnd))
                    }
                    MeadowCard(Modifier.fillMaxWidth()) {
                        RestCard(state, onAsk = { asking = true }, onEmergency = { emergency = true }, onOpen = { onOpen(pkg) }, onHome = onHome)
                    }
                }
            }
            PetalBurst(burst, Modifier.fillMaxSize())
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
        // Inside the provider, so what the dialogs say when they're done shows on this screen.
        // The ask is for the reason the button names: the budget this screen shows (#254).
        if (asking) AskForTimeDialog(packageName = pkg, onDismiss = { asking = false }, budget = state.budget)
        if (emergency) EmergencyDialog(packageName = pkg, appName = state.appName, onDismiss = { emergency = false })
    }
}

@Composable
private fun RestCard(state: RestState, onAsk: () -> Unit, onEmergency: () -> Unit, onOpen: () -> Unit, onHome: () -> Unit) {
    val budget = state.budget
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Why it rests: of two or more limits, the one that ends last (#254).
        val reason = budget?.askReasons?.firstOrNull()
        Text(
            when {
                state.unlocked && budget?.emergency == true -> stringResource(R.string.rest_title_emergency)
                state.approved -> stringResource(R.string.rest_title_yes)
                state.unlocked -> stringResource(R.string.rest_title_open, state.appName)
                reason == RestReason.BREAK -> stringResource(R.string.rest_title_break)
                else -> stringResource(R.string.rest_title, state.appName)
            },
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.asHeading(),
            textAlign = TextAlign.Center,
        )
        val body = when {
            // Without a limit there is nothing to say, and until the budget is read, why the app rests isn't known.
            budget == null -> null
            state.unlocked && budget.emergency ->
                stringResource(R.string.rest_body_emergency, state.appName, durationText(budget.emergencyUntilMillis - System.currentTimeMillis()))
            // With no end in sight, there is no time to name.
            state.unlocked && budget.open == null && budget.remainingMs >= Long.MAX_VALUE / 4 -> null
            state.approved -> yesText(budget, state.grant, state.appName)
            state.unlocked -> stringResource(R.string.rest_body_open, state.appName, durationText(budget.remainingMs))
            reason == RestReason.BREAK && budget.wakesInMs != null -> stringResource(
                R.string.rest_body_break, state.appName, minutesText(budget.breaksNow?.afterMinutes ?: 0),
                opensAtText(budget.wakesInMs ?: 0L),
            )
            reason == RestReason.HOURS || reason == RestReason.CAP || reason == RestReason.BREAK ->
                budget.wakesInMs
                    ?.let { stringResource(R.string.rest_body_hours, state.appName, opensAtText(it)) }
                    ?: stringResource(R.string.rest_body_hours_closed, state.appName)
            reason == RestReason.WEEK && budget.approvedFirst ->
                stringResource(R.string.rest_body_week_until, minutesText(budget.limit.weeklyMinutes), state.appName, opensAtText(budget.wakesInMs ?: 0L))
            reason == RestReason.WEEK -> stringResource(R.string.rest_body_week, minutesText(budget.limit.weeklyMinutes), state.appName)
            reason == RestReason.DAY && (budget.opensAfterTomorrow || budget.approvedFirst) && budget.wakesInMs != null ->
                stringResource(R.string.rest_body_today_until, minutesText(budget.dailyMinutesToday), state.appName, opensAtText(budget.wakesInMs ?: 0L))
            reason == RestReason.DAY -> stringResource(R.string.rest_body_today, minutesText(budget.dailyMinutesToday), state.appName)
            else -> stringResource(R.string.rest_body_generic)
        }
        if (body != null) {
            Text(
                body,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // A Bumblebee already approved a time to come.
        budget?.opensLater?.takeIf { !state.unlocked }?.let { Note(stringResource(R.string.rest_opens_later, state.appName, openTimeText(it))) }
        Spacer(Modifier.height(8.dp))
        if (state.unlocked) {
            Button(onClick = onOpen, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.rest_open, state.appName)) }
            OutlinedButton(onClick = onHome, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.rest_home)) }
        } else {
            // Putting the phone down is the way forward here; asking for more is the other choice.
            Button(onClick = onHome, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.rest_home)) }
            when {
                !state.askKnown -> Unit
                state.pendingRequest != null -> Note(stringResource(R.string.rest_pending, minutesText(state.pendingRequest.minutes)))
                !state.signedIn -> Note(stringResource(R.string.rest_signed_out))
                !state.hasBumblebees -> Note(stringResource(R.string.rest_no_bees))
                else -> OutlinedButton(onClick = onAsk, modifier = Modifier.fillMaxWidth()) { Text(stringResource(askButton(reason))) }
            }
            TextButton(onClick = onEmergency) { Text(stringResource(R.string.rest_emergency), color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** What the rest screen's ask is for, by why the app rests (#254). */
internal fun askButton(reason: RestReason?): Int = when (reason) {
    RestReason.DAY -> R.string.rest_ask_day
    RestReason.WEEK -> R.string.rest_ask_week
    RestReason.HOURS -> R.string.rest_ask_hours
    RestReason.CAP -> R.string.rest_ask_cap
    RestReason.BREAK -> R.string.rest_ask_break
    null -> R.string.rest_ask
}

/** After a yes, what it gives: by the reason of the latest grant, with the time left (#254). */
@Composable
private fun yesText(budget: AppBudget, grant: Grant?, appName: String): String {
    val left = durationText(budget.remainingMs)
    budget.open?.let { open ->
        val until = closesAtText(open.endsInMs)
        return if (open.totalLeftMs != null) stringResource(R.string.rest_body_yes_total, durationText(open.totalLeftMs), until)
        else stringResource(R.string.rest_body_yes_until, appName, until)
    }
    return when (grant?.reasons?.firstOrNull()) {
        RestReason.DAY -> stringResource(R.string.rest_body_yes_day, left)
        RestReason.WEEK -> stringResource(R.string.rest_body_yes_week, left)
        RestReason.HOURS, RestReason.BREAK -> stringResource(R.string.rest_body_yes_open, appName, left)
        RestReason.CAP -> budget.untilCapEndsMs?.let { stringResource(R.string.rest_body_yes_cap, left, opensAtText(it)) }
            ?: stringResource(R.string.rest_body_yes, left)
        null -> stringResource(R.string.rest_body_yes, left)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
}
