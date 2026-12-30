package dev.pcoffline.meadow.usage

import android.app.AppOpsManager
import android.app.Application
import android.content.Context
import android.os.Process
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.data.Days
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Finished days are read from the system once and kept; today is always read afresh. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class UsageHistoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file = File(context.filesDir, UsageHistory.FILE)

    @Before
    fun clean() {
        file.delete()
        File(context.filesDir, UsageHistory.COUNTED_FILE).delete()
    }

    private fun history() = UsageHistory(context, UsageTracker(context), AppCatalog(context))

    private fun stored(): String = if (file.exists()) file.readText() else ""

    @Test
    fun `a finished day without usage is kept, so it isn't looked up again`() {
        val quiet = Days.today().minusDays(2)
        assertEquals(emptyMap<String, Long>(), history().day(quiet))
        assertTrue(stored().contains("\"${Days.key(quiet)}\":{}"))
    }

    @Test
    fun `a day the phone kept no record of is unknown, and asked again later`() {
        val old = Days.today().minusDays(30)
        assertNull(history().day(old))
        assertFalse(stored().contains(Days.key(old)))
    }

    @Test
    fun `history saved by the version that counted whole weeks as days is dropped`() {
        val legacy = File(context.filesDir, UsageHistory.LEGACY_FILE).apply { writeText("{\"2026-10-01\":{\"a\":144000000}}") }
        history()
        assertFalse(legacy.exists())
    }

    @Test
    fun `today is never kept`() {
        history().day(Days.today())
        assertFalse(stored().contains(Days.todayKey()))
    }

    @Test
    fun `without usage access an empty day is not kept`() {
        shadowOf(context.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, AppOpsManager.MODE_IGNORED)
        val unread = Days.today().minusDays(2)
        assertEquals(emptyMap<String, Long>(), history().day(unread))
        assertFalse(stored().contains(Days.key(unread)))
    }

    @Test
    fun `a day shows the larger time that limits counted for an app, also after Meadow starts again (#243)`() {
        val day = Days.today().minusDays(2)
        file.writeText("{\"${Days.key(day)}\":{\"com.example.game\":300000,\"com.example.feed\":600000}}")
        history().counted(day, mapOf("com.example.game" to 1_800_000L))
        // A smaller time noted later doesn't lower it.
        history().counted(day, mapOf("com.example.game" to 900_000L, "com.example.feed" to 60_000L))
        assertEquals(mapOf("com.example.game" to 1_800_000L, "com.example.feed" to 600_000L), history().day(day))
        // The log's own count is kept as it was.
        assertTrue(stored().contains("\"com.example.game\":300000"))
    }

    @Test
    fun `the time that limits counted is written once a minute at most, and shows at once`() {
        val today = Days.today()
        val history = history()
        history.counted(today, mapOf("com.example.game" to 60_000L))
        history.counted(today, mapOf("com.example.game" to 80_000L))
        assertEquals(80_000L, history.day(today)!!["com.example.game"])
        assertTrue(File(context.filesDir, UsageHistory.COUNTED_FILE).readText().contains("60000"))
    }

    @Test
    fun `a write that was cut short leaves what was there`() {
        val day = Days.today().minusDays(2)
        history().counted(day, mapOf("com.example.game" to 1_800_000L))
        AtomicFile(File(context.filesDir, UsageHistory.COUNTED_FILE)).startWrite().use { it.write("{\"cut".toByteArray()) }
        assertEquals(1_800_000L, history().day(day)!!["com.example.game"])
    }

    @Test
    fun `today shows the larger time that limits counted for an app (#243)`() {
        history().counted(Days.today(), mapOf("com.example.game" to 1_800_000L))
        assertEquals(1_800_000L, history().day(Days.today())!!["com.example.game"])
    }
}
