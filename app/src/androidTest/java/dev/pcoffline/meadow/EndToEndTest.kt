package dev.pcoffline.meadow

import androidx.compose.ui.semantics.Role
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Application
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.espresso.base.DefaultFailureHandler
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.google.firebase.auth.FirebaseAuth
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import java.net.HttpURLConnection
import java.net.URL

/**
 * What every end-to-end test needs: finding text on screen, waiting for it with a useful message
 * when it never comes, and reading the Firestore emulator directly to check the backend.
 *
 * Run with the emulators started (see README) and:
 * ./gradlew connectedDebugAndroidTest -Pmeadow.emulatorHost=10.0.2.2
 */
abstract class EndToEndTest {
    @get:Rule val compose = createEmptyComposeRule()
    protected val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun needsEmulators() {
        assumeTrue("Build with -Pmeadow.emulatorHost to run end-to-end tests", BuildConfig.EMULATOR_HOST.isNotEmpty())
    }

    /** The guide to the week card shows by itself once; journeys start past it. WeekGuideTest shows it. */
    @Before
    fun skipWeekGuide() {
        AppGraph.store.setWeekGuideSeen()
    }

    /** An Espresso failure also says which window had focus at that moment, before the activity closes. */
    @Before
    fun reportFocusOnFailure() {
        val default = DefaultFailureHandler(app)
        Espresso.setFailureHandler { error, matcher ->
            try {
                default.handle(error, matcher)
            } catch (e: Throwable) {
                throw AssertionError("${e.javaClass.simpleName}: ${e.message?.lineSequence()?.first()}${focus()}", e)
            }
        }
    }

    /**
     * Which window has focus, the windows on screen from the top, and whether the screen is awake.
     * A journey that loses focus with no activity started needs this to tell what took it.
     */
    protected fun focus(): String = runCatching {
        val windows = shell("dumpsys window windows").lines().map { it.trim() }
        val shown = windows.filter { it.startsWith("Window #") }.map { it.substringAfter("u0 ").substringBefore('}') }.take(8)
        val focused = windows.filter { it.startsWith("mCurrentFocus") || it.startsWith("mFocusedApp") }
        val awake = shell("dumpsys power").lines().map { it.trim() }.firstOrNull { it.startsWith("mWakefulness=") }
        " Focus: ${focused.joinToString("; ")}; windows: ${shown.joinToString(", ")}; $awake"
    }.getOrElse { " (couldn't read the focus: $it)" }

    protected fun text(@StringRes id: Int, vararg args: Any) = app.getString(id, *args)
    protected fun node(@StringRes id: Int): SemanticsNodeInteraction = compose.onNodeWithText(text(id))

    /** A tab in the bar at the bottom: a screen's title can read the same ("People"). */
    /** The tab named [id], once the tab bar shows it (saying what showed instead if it never does). */
    protected fun tab(@StringRes id: Int): SemanticsNodeInteraction {
        val matcher = hasText(text(id)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        eventually("the ${text(id)} tab") { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher)
    }
    protected fun inDialog(value: String, substring: Boolean = false): SemanticsNodeInteraction =
        compose.onNode(hasText(value, substring) and hasAnyAncestor(isDialog()))

    /** Whether [value] is on screen now. */
    protected fun showing(value: String, substring: Boolean = false) =
        compose.onAllNodesWithText(value, substring).fetchSemanticsNodes().isNotEmpty()

    /** Waits for [check], saying [what] never happened (and what was on screen) if it doesn't. */
    protected fun eventually(what: String, timeout: Long = 20_000, check: () -> Boolean) {
        try {
            compose.waitUntil(timeout) { runCatching(check).getOrDefault(false) }
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("Never saw $what. On screen: ${screenText()}${failedActions()}${focus()}", e)
        }
    }

    /** Like [eventually], but on the test thread, for checks Compose's wait can't run (Espresso's intents). */
    protected fun poll(what: String, timeout: Long = 20_000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (!runCatching(check).getOrDefault(false)) {
            if (System.currentTimeMillis() > end) throw AssertionError("Never saw $what. On screen: ${screenText()}${failedActions()}${focus()}")
            Thread.sleep(250)
        }
    }

    protected fun waitFor(@StringRes id: Int, substring: Boolean = false) = waitForText(text(id), substring)
    protected fun waitForText(value: String, substring: Boolean = false, timeout: Long = 60_000) {
        try {
            // No Compose screen in front yet (another app's, before Meadow's cover) is "not yet", not a failure.
            compose.waitUntil(timeout) { runCatching { showing(value, substring) }.getOrDefault(false) }
        } catch (e: ComposeTimeoutException) {
            // One line, so CI logs show where it stopped and what was on screen instead.
            throw AssertionError("Never saw \"$value\". On screen: ${screenText()}${failedActions()}${focus()}", e)
        }
    }

    protected fun screenText(): String = runCatching {
        compose.onAllNodes(isRoot()).fetchSemanticsNodes().flatMap { root ->
            fun walk(node: SemanticsNode): List<String> =
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                    listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text?.takeIf { it.isNotEmpty() }?.let { "[typed: $it]" }) +
                    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                    node.children.flatMap(::walk)
            walk(root)
        }.distinct().joinToString(" | ").replace('\n', ' ').take(1500)
    }.getOrElse { "(couldn't read the screen: $it)" }

    /**
     * The app's latest failed action with its cause, from the log. A screen that shows "Something
     * went wrong" hides the cause from people; a failed test needs it. All of Meadow's warnings
     * are read: a count of the latest lines counts every app's lines, and after a wait of a
     * minute the failure is no longer among them.
     */
    protected fun failedActions(): String = runCatching {
        val log = ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("logcat -d -v time -s Meadow:W"),
        ).use { it.readBytes().decodeToString() }
        val lines = log.lines()
        val last = lines.indexOfLast { "Action failed" in it }
        if (last < 0) "" else " Last failed action: " + lines.drop(last).take(8).joinToString(" ⏎ ") { it.trim() }.take(1200)
    }.getOrDefault("")

    /** Every node that takes a tap, with its words and where it is: for when a tap seems lost. */
    protected fun tappables(): String = runCatching {
        compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { root ->
            fun words(node: SemanticsNode): List<String> =
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.children.flatMap(::words)
            fun walk(node: SemanticsNode): List<String> =
                listOfNotNull(
                    node.takeIf { SemanticsActions.OnClick in it.config }?.let {
                        val off = if (SemanticsProperties.Disabled in it.config) " (off)" else ""
                        "${words(it).joinToString("/")}$off@${it.boundsInRoot}"
                    },
                ) + node.children.flatMap(::walk)
            walk(root)
        }.joinToString(" | ").take(3000)
    }.getOrElse { "(couldn't read the screen: $it)" }

    /** Types into [field], then closes the keyboard, which could otherwise cover what's tapped next. */
    protected fun typeInto(field: SemanticsMatcher, value: String) {
        compose.onNode(field).performTextInput(value)
        hideKeyboard()
    }

    /**
     * Types into a field in a dialog. The keyboard stays up: it belongs to the dialog's window,
     * which [hideKeyboard] doesn't watch, and test taps reach the dialog's buttons regardless.
     */
    protected fun typeIntoDialog(field: SemanticsMatcher, value: String) {
        val inDialog = field and hasAnyAncestor(isDialog())
        try {
            eventually("the dialog's field") { compose.onAllNodes(inDialog).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: AssertionError) {
            throw AssertionError("${e.message} Tappable: ${tappables()}", e)
        }
        compose.onNode(inDialog).performTextInput(value)
        compose.waitForIdle()
    }

    /**
     * Types into a field in a bottom sheet. As in [typeIntoDialog], the keyboard stays up: it
     * belongs to the sheet's window, which [hideKeyboard] doesn't watch. It closes with the sheet.
     * The keyboard lifts the sheet as it opens, so this returns once the sheet is at rest: a tap
     * on the sheet while it moves never reaches the button under it.
     */
    protected fun typeIntoSheet(field: SemanticsMatcher, value: String) {
        eventually("the sheet's field") { compose.onAllNodes(field).fetchSemanticsNodes().isNotEmpty() }
        // Found by its node, not by [field]: typing takes away the placeholder that it may match.
        val id = compose.onNode(field).fetchSemanticsNode().id
        compose.onNode(field).performTextInput(value)
        compose.waitForIdle()
        atRest(SemanticsMatcher("the sheet's field") { it.id == id }, "the sheet's field")
    }

    private fun hideKeyboard() {
        val ime = WindowInsetsCompat.Type.ime()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun onScreen(block: (Activity) -> Unit) = instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()?.let(block)
        }
        onScreen { WindowCompat.getInsetsController(it.window, it.window.decorView).hide(ime) }
        compose.waitUntil(5_000) {
            var open = false
            onScreen { open = ViewCompat.getRootWindowInsets(it.window.decorView)?.isVisible(ime) == true }
            !open
        }
        compose.waitForIdle()
    }

    /**
     * Snackbars sit over the bottom of the screen; taps there would land on them. A snackbar's
     * time on screen runs on the test's clock. Compose's own wait moves that clock one frame per
     * check, which is slower than real time on a busy emulator. So this moves it in step with
     * real time, and a 10 s snackbar goes within 15 s.
     */
    protected fun waitForSnackbarToGo(@StringRes id: Int, vararg args: Any) {
        val value = text(id, *args)
        val end = System.currentTimeMillis() + 15_000
        while (showing(value)) {
            if (System.currentTimeMillis() > end) throw AssertionError("\"$value\" never went. On screen: ${screenText()}")
            Thread.sleep(250)
            compose.mainClock.advanceTimeBy(250)
        }
    }

    /** Reads a document straight from the Firestore emulator, bypassing security rules. */
    protected fun backendDoc(path: String): JSONObject? {
        val url = URL("http://${BuildConfig.EMULATOR_HOST}:8080/v1/projects/demo-meadow/databases/(default)/documents/$path")
        val connection = (url.openConnection() as HttpURLConnection).apply { setRequestProperty("Authorization", "Bearer owner") }
        return try {
            if (connection.responseCode == 404) null else JSONObject(connection.inputStream.bufferedReader().readText()).getJSONObject("fields")
        } finally {
            connection.disconnect()
        }
    }

    /** The fields of each document in a collection, read straight from the Firestore emulator. */
    protected fun backendDocs(collection: String): List<JSONObject> {
        val documents = JSONObject(emulatorGet(8080, "v1/projects/demo-meadow/databases/(default)/documents/$collection?pageSize=300"))
            .optJSONArray("documents") ?: JSONArray()
        return (0 until documents.length()).map { documents.getJSONObject(it).getJSONObject("fields") }
    }

    protected fun waitForBackend(path: String, timeout: Long = 20_000, check: (JSONObject) -> Boolean) =
        waitUntilBackend(path, timeout, { backendDoc(path) }) { check(it!!) }

    protected fun waitForBackendDocs(collection: String, timeout: Long = 20_000, check: (List<JSONObject>) -> Boolean) =
        waitUntilBackend(collection, timeout, { backendDocs(collection) }, check)

    private fun <T> waitUntilBackend(path: String, timeout: Long, read: () -> T, check: (T) -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (!runCatching { check(read()) }.getOrDefault(false)) {
            if (System.currentTimeMillis() > end) {
                throw AssertionError("$path never changed. Now: ${runCatching(read).getOrNull()}. On screen: ${screenText()}${failedActions()}")
            }
            Thread.sleep(250)
            // Keeps the app's own clock in step, so a pause it takes before saving (the privacy
            // switches settle first) runs out while the test waits for what it saves.
            compose.mainClock.advanceTimeBy(250)
        }
    }

    /** A GET to one of the emulators (port [port]) with owner rights, returning the body. */
    protected fun emulatorGet(port: Int, path: String): String {
        val connection = (URL("http://${BuildConfig.EMULATOR_HOST}:$port/$path").openConnection() as HttpURLConnection)
            .apply { setRequestProperty("Authorization", "Bearer owner") }
        return try {
            connection.inputStream.bufferedReader().readText()
        } finally {
            connection.disconnect()
        }
    }

    protected fun JSONObject.string(field: String): String? = optJSONObject(field)?.optString("stringValue")

    /** A Firestore REST integer field, or null when it's missing or not a number. */
    protected fun JSONObject.int(field: String): Int? = optJSONObject(field)?.optString("integerValue")?.toIntOrNull()

    protected fun JSONObject.bool(field: String): Boolean? = optJSONObject(field)?.takeIf { it.has("booleanValue") }?.getBoolean("booleanValue")

    /** The package of Pebbles, a stand-in app in the test APK for the tests to limit: Meadow can't limit itself. */
    protected val pebbles: String get() = InstrumentationRegistry.getInstrumentation().context.packageName

    /** Opens Pebbles, as if from the launcher. */
    protected fun openPebbles() = app.startActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(pebbles, PebblesActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    /**
     * Runs [command] as the shell, the way adb would, and returns what it printed. Accessibility
     * services stay on: by default a test's UiAutomation silences them.
     */
    protected fun shell(command: String): String {
        val automation = InstrumentationRegistry.getInstrumentation().getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        return ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes().decodeToString() }
    }

    /** Signs this phone in as [friend], who already has an email and a profile, before Meadow opens. */
    protected fun signInAs(friend: EmulatorFriend) {
        EmulatorFriend.await(FirebaseAuth.getInstance().signInWithEmailAndPassword(friend.email, EmulatorFriend.PASSWORD))
    }

    /** From Meadow opening, signed in as [name], past the setup offer to the garden. */
    protected fun intoTheGarden(name: String) {
        waitFor(R.string.setup_later)
        compose.onAllNodesWithText(text(R.string.setup_later)).onFirst().performScrollTo().performClick()
        waitForText(name, substring = true)
    }

    /** The newest sign-in link the Auth emulator "emailed" to [email]. */
    protected fun emailedLink(email: String): String {
        val codes = JSONObject(emulatorGet(9099, "emulator/v1/projects/demo-meadow/oobCodes")).getJSONArray("oobCodes")
        return (codes.length() - 1 downTo 0).map(codes::getJSONObject)
            .first { it.optString("email") == email && it.optString("requestType") == "EMAIL_SIGNIN" }
            .getString("oobLink")
    }

    /** Opens an emailed sign-in link the way tapping it in a mail app does. */
    protected fun openEmailedLink(email: String) {
        val link = Uri.parse("https://${BuildConfig.AUTH_LINK_HOST}/__/auth/links?link=${Uri.encode(emailedLink(email))}")
        app.startActivity(
            Intent(Intent.ACTION_VIEW, link).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** The strings in a Firestore REST array field (empty when the array is). */
    protected fun JSONObject.strings(field: String): List<String> {
        val values = getJSONObject(field).getJSONObject("arrayValue").optJSONArray("values") ?: JSONArray()
        return (0 until values.length()).map { values.getJSONObject(it).getString("stringValue") }
    }

    /** From the first screen to the garden, as a guest called [name], skipping the permissions for now. */
    protected fun startAsGuest(name: String) {
        waitFor(R.string.intro_next)
        node(R.string.intro_next).performClick()
        node(R.string.intro_next).performClick()
        node(R.string.intro_begin).performClick()
        typeInto(hasSetTextAction() and hasText(text(R.string.onboarding_name_label)), name)
        node(R.string.legal_agree).performScrollTo().performClick()
        node(R.string.onboarding_plant).performScrollTo().performClick()
        intoTheGarden(name)
    }

    /**
     * Becomes [friend]'s Bumblebee by pasting their invite link into the friend code field
     * behind People's plus button (for links that opened in the browser) and saying yes. Returns the uid of the person on this phone.
     */
    protected fun acceptInviteFrom(friend: EmulatorFriend, friendName: String): String {
        val token = friend.call("createInviteLink")!!["token"] as String
        val me = FirebaseAuth.getInstance().currentUser!!.uid
        tab(R.string.tab_people).performClick()
        waitFor(R.string.people_title)
        val joinField = hasSetTextAction() and hasText(text(R.string.invite_code_placeholder))
        tapAtRest(hasContentDescription(text(R.string.people_invite_more)), "People's plus button")
        typeIntoSheet(joinField, "Be my Bumblebee? https://${BuildConfig.LINK_HOST}/i/$token")
        node(R.string.invite_code_button).performClick()
        waitForText(text(R.string.accept_invite_title, friendName))
        compose.onNode(hasText(text(R.string.accept_invite_yes)) and hasAnyAncestor(isDialog())).performClick()
        waitForBackend("users/${friend.uid}/private/account") { it.strings("approverIds") == listOf(me) }
        // The welcome snackbar covers the bottom of whatever screen comes next, until it goes.
        waitForText(text(R.string.accept_invite_done, friendName))
        waitForSnackbarToGo(R.string.accept_invite_done, friendName)
        return me
    }

    /** From the circle screen, opens the garden of the person called [name]. */
    /** Opens the chat with [name] from People, where everyone opens their chat. */
    protected fun openChatWith(name: String) {
        tab(R.string.tab_people).performClick()
        val person = hasText(name) and hasClickAction()
        eventually("$name in People") { runCatching { compose.onNode(hasScrollToNodeAction()).performScrollToNode(person) }.isSuccess }
        compose.onNode(person).performClick()
        waitForText(text(R.string.chat_placeholder))
    }

    /** Opens the garden of [name], whom this phone looks after: from People, through their chat. */
    protected fun openGardenOf(name: String) {
        openChatWith(name)
        described(text(R.string.chat_see_garden, name)).performClick()
    }

    /**
     * The node that a screen reader names [description], once it shows. A chat's own buttons wait
     * for the circle to load, a moment after the chat opens.
     */
    protected fun described(description: String): SemanticsNodeInteraction {
        eventually(description) { compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNodeWithContentDescription(description)
    }

    /** Taps the button [id] once it takes taps: asking, for one, waits to know no other question is open. */
    protected fun tapWhenEnabled(@StringRes id: Int) {
        eventually("${text(id)} enabled") { runCatching { node(id).assertIsEnabled() }.isSuccess }
        node(id).performScrollTo().performClick()
    }

    /**
     * [matcher]'s node once it stops moving on screen. A touch on something that still moves only
     * stops it, as a finger's would, and a tap aimed at where it was lands on whatever is there
     * now. Compose's idle doesn't wait for the keyboard, which lifts a sheet after it opens, or
     * for news from the backend, which can move a list at any time.
     */
    protected fun atRest(matcher: SemanticsMatcher, what: String = "$matcher"): SemanticsNode {
        fun where() = compose.onNode(matcher).fetchSemanticsNode().let { it.positionOnScreen to it.size }
        var last = where()
        var still = 0
        // Twice still in a row: the keyboard can start to rise a moment after a field takes focus.
        poll("$what at rest") {
            Thread.sleep(300)
            val now = where()
            still = if (now == last) still + 1 else 0
            last = now
            still >= 2
        }
        return compose.onNode(matcher).fetchSemanticsNode()
    }

    /** Taps [matcher] once it shows and has stopped moving ([atRest]). */
    protected fun tapAtRest(matcher: SemanticsMatcher, what: String = "$matcher") {
        eventually(what) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        atRest(matcher, what)
        compose.onNode(matcher).performClick()
    }

    /**
     * Taps [id] for the dialog it opens, the way a finger does: through Android's input, as from
     * adb. Compose's own tap on the editor's last button never arrived (not even at the window),
     * while a real tap there always worked.
     */
    protected fun tapForDialog(@StringRes id: Int) {
        eventually("${text(id)} enabled") { runCatching { node(id).assertIsEnabled() }.isSuccess }
        node(id).performScrollTo()
        val button = hasText(text(id)) and hasClickAction()
        // Scrolled just into view, the editor's last button sits on the screen's bottom edge, where
        // the system's navigation takes the touch: bring it up towards the middle of its page.
        val page = compose.onAllNodes(hasScrollAction() and hasAnyDescendant(button)).fetchSemanticsNodes()
            .minByOrNull { it.boundsInWindow.height }
        if (page != null) {
            val off = compose.onNode(button).fetchSemanticsNode().boundsInWindow.center.y - page.boundsInWindow.center.y
            compose.onNode(hasScrollAction() and SemanticsMatcher("page") { it.id == page.id })
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, off) }
        }
        // Scrolling there is animated: the tap waits until the button has come to rest.
        // Meadow's window fills the screen, so where it is in the window is where it is on screen.
        val center = atRest(button, text(id)).boundsInWindow.center
        shell("input tap ${center.x.toInt()} ${center.y.toInt()}")
        fun opens() = runCatching {
            compose.waitUntil(10_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() }
        }.isSuccess
        if (opens()) return
        val tappable = tappables()
        val windows = windowsOnScreen()
        node(id).performSemanticsAction(SemanticsActions.OnClick)
        throw AssertionError(
            if (opens()) "A tap on ${text(id)} never reached it, but its click opened the dialog. Tappable: $tappable Windows: $windows"
            else "${text(id)} opened no dialog, tapped or clicked. Tappable: $tappable Windows: $windows",
        )
    }

    /**
     * The windows on screen, top first: what each is, where, and which takes keys; then whether
     * the keyboard is up. For when a tap seems to land on something else.
     */
    protected fun windowsOnScreen(): String {
        val listed = runCatching {
            val automation = InstrumentationRegistry.getInstrumentation().getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            automation.serviceInfo = automation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
            automation.windows.sortedByDescending { it.layer }.joinToString(" | ") { window ->
                val kind = when (window.type) {
                    AccessibilityWindowInfo.TYPE_APPLICATION -> "app"
                    AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "keyboard"
                    AccessibilityWindowInfo.TYPE_SYSTEM -> "system"
                    AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "overlay"
                    else -> "type ${window.type}"
                }
                val bounds = Rect().also { window.getBoundsInScreen(it) }
                "$kind ${window.title}@${bounds.toShortString()}${if (window.isFocused) " (focused)" else ""}"
            }
        }.getOrElse { "(couldn't list them: $it)" }
        val keyboard = shell("dumpsys input_method").lines()
            .filter { "mInputShown" in it || "mImeWindowVis" in it }.joinToString(" ") { it.trim() }
        return "$listed. Keyboard: $keyboard"
    }

    /** From [name]'s garden, back to their chat (where the garden opened from) and into the garden again. */
    protected fun reopenGardenOf(name: String) {
        compose.onNodeWithContentDescription(text(R.string.action_back)).performClick()
        waitForText(text(R.string.chat_placeholder))
        described(text(R.string.chat_see_garden, name)).performClick()
    }
}
