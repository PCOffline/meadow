package dev.pcoffline.meadow.enforcement

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.Emergency
import dev.pcoffline.meadow.data.Grant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Why the rest screen's app is open again: a Bumblebee's yes, or its rest or its limit ended. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RestOpensTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val limit = AppLimit("demo.tiktok", "TikTok", 30, 0)
    private val resting = AppBudget(limit, 30 * MINUTE, 30 * MINUTE, 0, 0)
    private val open = AppBudget(limit, 0, 0, 0, 0)
    private val yesterdaysYes = Grant("old", "demo.tiktok", 15, "2026-12-01", 1L)

    @Volatile private var budget: AppBudget? = resting

    @Before
    fun setUp() {
        AppGraph.init(app)
        AppGraph.store.clearAll()
        AppGraph.store.setLimits(listOf(limit))
        AppGraph.store.setGrants(listOf(yesterdaysYes))
    }

    @After
    fun tearDown() {
        scope.cancel()
        AppGraph.store.clearAll()
    }

    private fun model() = RestViewModel("demo.tiktok") { _, _ -> budget }.also { scope.launch { it.state.collect { } } }

    private fun RestViewModel.waitFor(what: String, check: (RestState) -> Boolean): RestState {
        val until = System.currentTimeMillis() + 5_000
        while (!check(state.value) && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue("$what: ${state.value}", check(state.value))
        return state.value
    }

    /** Something changes, so the screen reads the budget again without waiting for its tick. */
    private fun change() = AppGraph.store.setEmergency(Emergency(System.currentTimeMillis() - 1, "other.app"))

    @Test
    fun `the first frame has the app's name, and nothing of who to ask`() {
        val first = RestViewModel("demo.tiktok") { _, _ -> budget }.state.value
        assertEquals("TikTok", first.appName)
        assertFalse(first.askKnown)
        assertFalse(first.unlocked)
    }

    @Test
    fun `a rest that ends opens the app by itself, whatever was approved before`() {
        val model = model()
        model.waitFor("rests") { it.budget == resting }
        budget = open
        change()
        val state = model.waitFor("opens") { it.unlocked }
        assertTrue(state.openedByItself)
        assertFalse(state.approved)
    }

    @Test
    fun `a yes that comes while the app rests opens it as approved`() {
        val model = model()
        model.waitFor("rests") { it.budget == resting }
        budget = resting.copy(bonusTodayMinutes = 15, bonusWeekMinutes = 15)
        AppGraph.store.setGrants(listOf(yesterdaysYes, Grant("new", "demo.tiktok", 15, Days.todayKey(), System.currentTimeMillis())))
        val state = model.waitFor("approved") { it.approved }
        assertEquals("new", state.grant?.id)
        assertFalse(state.openedByItself)
    }

    @Test
    fun `a time approved ahead opens the app as approved`() {
        val model = model()
        model.waitFor("rests") { it.budget == resting }
        budget = resting.copy(open = OpenNow(endsInMs = 60 * MINUTE))
        change()
        model.waitFor("approved") { it.approved }
    }

    @Test
    fun `a limit that is removed opens the app`() {
        val model = model()
        model.waitFor("rests") { it.budget == resting }
        budget = null
        AppGraph.store.setLimits(emptyList())
        change()
        val state = model.waitFor("opens") { it.unlocked }
        assertTrue(state.limitGone)
        assertFalse(state.approved)
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
