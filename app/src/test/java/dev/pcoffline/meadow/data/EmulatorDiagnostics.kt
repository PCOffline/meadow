package dev.pcoffline.meadow.data

import com.google.firebase.firestore.FirebaseFirestore
import org.junit.AssumptionViolatedException
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.shadows.ShadowLog
import java.io.OutputStream
import java.io.PrintStream
import java.time.Instant

/**
 * DIAGNOSIS ONLY. Records the Firestore client's log with a UTC time on each line. When the test
 * fails, it adds that log and a dump of the threads to the failure, so that the CI log shows them
 * next to the emulators' own lines.
 */
class EmulatorDiagnostics : TestRule {
    private val lines = ArrayDeque<String>()
    private val line = StringBuilder()

    private val sink = object : OutputStream() {
        override fun write(b: Int) {
            synchronized(lines) {
                if (b == '\n'.code) {
                    lines.addLast("${Instant.now()} $line")
                    if (lines.size > MAX_LINES) lines.removeFirst()
                    line.setLength(0)
                } else {
                    line.append(b.toChar())
                }
            }
        }
    }

    private var test = ""

    /**
     * Writes a wait for [what] that started at [startedAt] and took more than [SLOW_MS] to
     * `build/diag/slow-waits.txt`, with what it saw and the client log since it started.
     */
    fun slowWait(what: String, startedAt: Instant, seen: Collection<String>) {
        val tookMs = java.time.Duration.between(startedAt, Instant.now()).toMillis()
        if (tookMs < SLOW_MS) return
        val report = buildString {
            appendLine("=== SLOW $test: $what took $tookMs ms, from $startedAt")
            seen.forEach { appendLine("  seen $it") }
            synchronized(lines) { lines.filter { it.substringBefore(' ') >= startedAt.toString() }.forEach { appendLine("  $it") } }
        }
        val file = java.io.File("build/diag/slow-waits.txt")
        file.parentFile.mkdirs()
        synchronized(EmulatorDiagnostics::class.java) { file.appendText(report) }
    }

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            test = description.displayName
            FirebaseFirestore.setLoggingEnabled(true)
            ShadowLog.stream = PrintStream(sink, true)
            val started = Instant.now()
            try {
                base.evaluate()
            } catch (e: AssumptionViolatedException) {
                throw e
            } catch (e: Throwable) {
                val failed = Instant.now()
                val report = buildString {
                    appendLine("$e")
                    appendLine("=== DIAG ${description.displayName} started $started failed $failed")
                    appendLine("=== DIAG client log (last $MAX_LINES lines)")
                    synchronized(lines) { lines.forEach { appendLine(it) } }
                    appendLine("=== DIAG threads")
                    Thread.getAllStackTraces().forEach { (thread, frames) ->
                        appendLine("\"${thread.name}\" ${thread.state}")
                        frames.take(MAX_FRAMES).forEach { appendLine("    at $it") }
                    }
                    appendLine("=== DIAG end")
                }
                throw AssertionError(report, e)
            } finally {
                ShadowLog.stream = null
                FirebaseFirestore.setLoggingEnabled(false)
            }
        }
    }

    private companion object {
        const val MAX_LINES = 3_000
        const val MAX_FRAMES = 30
        const val SLOW_MS = 5_000L
    }
}
