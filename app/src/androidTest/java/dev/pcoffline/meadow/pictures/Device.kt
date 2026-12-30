package dev.pcoffline.meadow.pictures

import android.app.Activity
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.WindowInsets
import android.view.inspector.WindowInspector
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.emoji2.text.EmojiCompat
import androidx.test.platform.app.InstrumentationRegistry
import coil3.EventListener
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assume.assumeTrue

/**
 * The phone side of the pull request pictures (the Pictures workflow): a tidy screen to draw on,
 * and files the workflow pulls from [DIR].
 */
internal object Device {
    /** Where the pictures go. It's shared storage, so clearing the app's data between tests keeps them. */
    const val DIR = "/sdcard/Pictures/meadow-pictures"

    /** The longest Meadow's emoji font takes to load. */
    private const val EMOJI_MS = 10_000L

    /** The longest a test's window takes to show. The first one on a cold emulator is slow. */
    private const val WINDOW_MS = 30_000L

    /** The longest the images on a screen take to load. */
    private const val IMAGES_MS = 10_000L

    /** The longest a new frame takes to reach the screen. */
    private const val FRAME_MS = 5_000L

    /** How many images are loading now. */
    private val loading = AtomicInteger()

    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation

    /**
     * The time that the screens count from in a picture: the status bar's 9:41, on a Monday. A time
     * that a screen names, such as when a resting app opens, is then the same on every run.
     */
    val now: ZonedDateTime = ZonedDateTime.of(2026, 1, 5, 9, 41, 0, 0, ZoneId.systemDefault())

    /** Skips the test unless the Pictures workflow runs it (`pictures=true`). */
    fun requirePictures() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("pictures") == "true")
    }

    /** Whether the Pictures workflow asks for the story [name]: its `stories` argument has names, `all` or `none`. */
    fun wantsStory(name: String): Boolean {
        val asked = InstrumentationRegistry.getArguments().getString("stories") ?: "all"
        return asked == "all" || name in asked.split(',')
    }

    /**
     * A screen that looks the same on every run: a fixed time, full signal and battery, no
     * notification icons and no "isn't responding" dialogs. [animations] off freezes the ambient
     * motion too, so two runs draw the same pixels.
     */
    fun prepare(animations: Boolean) {
        countImages()
        shell("mkdir -p $DIR")
        shell("settings put global hide_error_dialogs 1")
        shell("am force-stop com.google.android.apps.nexuslauncher")
        shell("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
        val scale = if (animations) "1" else "0"
        listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
            .forEach { shell("settings put global $it $scale") }
        tidyStatusBar()
        waitForEmoji()
    }

    /** Shows the fixed time, signal and battery in the status bar, with no notification icons. */
    fun tidyStatusBar() {
        shell("settings put global sysui_demo_allowed 1")
        listOf(
            "enter",
            "clock -e hhmm 0941",
            "battery -e level 100 -e plugged false",
            "network -e wifi show -e level 4",
            "network -e mobile show -e datatype none -e level 4",
            "notifications -e visible false",
        ).forEach { shell("am broadcast -a com.android.systemui.demo -e command $it") }
    }

    /**
     * Waits, up to [EMOJI_MS], until Meadow's own emoji font has loaded. MeadowApp loads it in the
     * background as the app starts. An emoji drawn before it has loaded takes the phone's glyph,
     * which is a little wider, so the text after it moves from run to run.
     */
    private fun waitForEmoji() {
        if (!EmojiCompat.isConfigured()) return
        val end = SystemClock.uptimeMillis() + EMOJI_MS
        while (SystemClock.uptimeMillis() < end) {
            val state = EmojiCompat.get().loadState
            if (state == EmojiCompat.LOAD_STATE_SUCCEEDED || state == EmojiCompat.LOAD_STATE_FAILED) return
            Thread.sleep(50)
        }
    }

    /** Counts the images that the app's own loader is loading, for [waitForImages]. */
    @OptIn(DelicateCoilApi::class)
    private fun countImages() {
        SingletonImageLoader.setUnsafe { context ->
            (context.applicationContext as SingletonImageLoader.Factory).newImageLoader(context).newBuilder()
                .eventListener(object : EventListener() {
                    override fun onStart(request: ImageRequest) { loading.incrementAndGet() }
                    override fun onSuccess(request: ImageRequest, result: SuccessResult) { loading.decrementAndGet() }
                    override fun onError(request: ImageRequest, result: ErrorResult) { loading.decrementAndGet() }
                    override fun onCancel(request: ImageRequest) { loading.decrementAndGet() }
                })
                .build()
        }
    }

    /** Waits until no image is loading. A picture taken before that lacks the image. */
    fun waitForImages() = waitUntil(IMAGES_MS) { loading.get() <= 0 }

    /**
     * Waits until [activity]'s window is on screen. Android covers a new window with a blank one,
     * and on a slow emulator that one can stay after the activity is ready.
     */
    fun waitForWindow(activity: Activity) = waitUntil(WINDOW_MS) { onMain { activity.hasWindowFocus() } && !blank() }

    /** Whether the screen between the system bars has one colour only. */
    private fun blank(): Boolean {
        val screen = automation.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false) ?: return true
        val colours = (1..30).flatMap { y -> (1..15).map { x -> screen.getPixel(screen.width * x / 16, screen.height * (y + 5) / 40) } }
        return colours.distinct().size == 1
    }

    /**
     * Waits until what each window shows now has gone to the screen. Twice: the first frame can
     * give a window, such as a pop-up, a new size, and the second one fills it.
     */
    fun waitForFrames() = repeat(2) {
        val drawn = onMain {
            val windows = WindowInspector.getGlobalWindowViews().filter { it.isAttachedToWindow && it.isShown }
            CountDownLatch(windows.size).also { latch ->
                windows.forEach { window ->
                    window.viewTreeObserver.registerFrameCommitCallback(latch::countDown)
                    window.invalidate()
                }
            }
        }
        drawn.await(FRAME_MS, TimeUnit.MILLISECONDS)
        Thread.sleep(50)
    }

    /** Asks each window, a pop-up's too, to hide the keyboard. Text fields keep their focus and text. */
    fun hideKeyboard() = onMain {
        WindowInspector.getGlobalWindowViews().forEach { it.windowInsetsController?.hide(WindowInsets.Type.ime()) }
    }

    /** Whether a window has the keyboard open. */
    fun keyboardShown() = onMain {
        WindowInspector.getGlobalWindowViews().any { it.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true }
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(block) }
        return checkNotNull(result).getOrThrow()
    }

    /** Waits, up to [timeoutMs], until [done]. */
    private fun waitUntil(timeoutMs: Long, done: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (!done() && SystemClock.uptimeMillis() < end) Thread.sleep(50)
    }

    /** Saves the whole screen as [path], under [DIR]. */
    fun screenshot(path: String) {
        shell("mkdir -p ${"$DIR/$path".substringBeforeLast('/')}")
        shell("screencap -p $DIR/$path")
    }

    /**
     * Writes the heights of [activity]'s status bar and navigation bar in pixels to
     * `system-bars.txt` in [dir]. The first is at least the camera's cutout, as an emulator can
     * start with a shorter status bar. The workflow leaves the bars out when it compares a picture
     * with the base's: they are Android's, and their icons and colours change from run to run.
     */
    fun writeSystemBars(dir: String, activity: Activity) {
        var bars = "0 0"
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val insets = ViewCompat.getRootWindowInsets(activity.window.decorView)
                ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            bars = "${insets?.top ?: 0} ${insets?.bottom ?: 0}"
        }
        write("$dir/system-bars.txt", bars)
    }

    /** Writes [text] to [path], under [DIR]. */
    fun write(path: String, text: String) {
        shell("mkdir -p ${"$DIR/$path".substringBeforeLast('/')}")
        // The shell command runs without a shell, so tee takes the text from its input.
        val (output, input) = automation.executeShellCommandRw("tee $DIR/$path")
        ParcelFileDescriptor.AutoCloseOutputStream(input).use { it.write(text.toByteArray()) }
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    }

    /** Starts a screen recording to [path], under [DIR], for at most [seconds]. [stopRecording] ends it. */
    fun startRecording(path: String, seconds: Int): ParcelFileDescriptor {
        shell("mkdir -p ${"$DIR/$path".substringBeforeLast('/')}")
        // Half the screen's size: the description shows the video 300 pixels wide, and a smaller
        // recording asks less of the emulator's software graphics, which crash under load.
        return automation.executeShellCommand("screenrecord --time-limit $seconds --size 540x1200 --bit-rate 2000000 $DIR/$path")
    }

    /** Ends a recording from [startRecording] and waits until the file is complete. */
    fun stopRecording(recording: ParcelFileDescriptor) {
        shell("pkill -INT screenrecord")
        ParcelFileDescriptor.AutoCloseInputStream(recording).use { it.readBytes() }
    }

    fun shell(command: String): String =
        // Reading to the end waits for the command to finish.
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    /**
     * What an earlier emulator already drew in this run, by path under [DIR] (draw-pictures.sh
     * writes drawn.txt). A fresh emulator skips it and draws only the rest.
     */
    val drawn: Set<String> by lazy { shell("cat $DIR/drawn.txt").lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet() }
}
