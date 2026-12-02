package dev.pcoffline.meadow.data

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import com.google.firebase.firestore.snapshots

/** DIAGNOSIS ONLY: the same checks on the SDK's snapshots(), which are expected to fail. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SdkSnapshotsOrderDiagTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `quick changes to a document arrive in the order they were made`() {
        val ref = LocalDocs.newRef(app)
        assertInOrder(seen(ref.snapshots(), { it.getLong("n") }) { ref.set(mapOf("n" to it)) })
    }

    @Test
    fun `quick changes to a query arrive in the order they were made`() {
        val ref = LocalDocs.newRef(app)
        assertInOrder(seen(ref.parent.snapshots(), { it.documents.singleOrNull()?.getLong("n") }) { ref.set(mapOf("n" to it)) })
    }

    /** Each value of `n` that [snapshots] gives, as [n] reads it, while [write] writes 0 until [COUNT]. */
    private fun <T> seen(snapshots: Flow<T>, n: (T) -> Long?, write: (Long) -> Unit): List<Long> {
        val seen = mutableListOf<Long>()
        val job = CoroutineScope(Dispatchers.IO).launch {
            snapshots.collect { snapshot -> n(snapshot)?.let { synchronized(seen) { seen += it } } }
        }
        try {
            (0L until COUNT).forEach(write)
            val until = System.currentTimeMillis() + 10_000
            while (synchronized(seen) { seen.lastOrNull() } != COUNT - 1) {
                check(System.currentTimeMillis() < until) { "The local cache didn't answer" }
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
        } finally {
            job.cancel()
        }
        return synchronized(seen) { seen.toList() }
    }

    /** Each value is newer than the one before it: none came late. */
    private fun assertInOrder(seen: List<Long>) {
        assertEquals(seen.sorted().distinct(), seen)
    }

    private companion object {
        const val COUNT = 300L
    }
}
