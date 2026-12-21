package dev.pcoffline.meadow.pictures.stories

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.enforcement.PhoneMaker
import dev.pcoffline.meadow.enforcement.ProtectionState
import dev.pcoffline.meadow.ui.setup.ReportSave
import dev.pcoffline.meadow.ui.setup.TroubleshootContent
import org.junit.Test

/** Troubleshoot saves a usage report of today's limited apps (#243). Android's own file picker isn't drawn. */
class UsageReportStory : Story("Save a usage report when an app's time looks wrong") {
    private val ready = ProtectionState(true, true, true, true, true, batteryUnrestricted = true, notificationListener = true)
    private var report by mutableStateOf<ReportSave>(ReportSave.Idle)
    private var limited by mutableStateOf(true)

    private fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))

    @Test
    fun story() {
        val steps = PhoneMaker.steps(compose.activity, PhoneMaker.Brand.SAMSUNG)
        show(firstCaption = "Troubleshoot has a usage report, under the notifications.") {
            TroubleshootContent(ready, steps, hasLimitedApps = limited, report = report, onSaveReport = { report = ReportSave.Saving })
        }
        step("Save a usage report. Android's file picker opens, and Meadow writes the file there.") {
            text(R.string.trouble_report_save).performScrollTo().performClick()
        }
        step("The file's name shows when it's saved.") {
            compose.runOnUiThread { report = ReportSave.Saved("meadow-usage-2026-12-21.txt") }
        }
        step("A place that Meadow can't write to: it says so.") {
            compose.runOnUiThread { report = ReportSave.Failed }
        }
        step("With no limited app, the card says to limit one first, and has no button.") {
            compose.runOnUiThread {
                report = ReportSave.Idle
                limited = false
            }
        }
    }
}
