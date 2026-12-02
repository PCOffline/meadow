package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performClick
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.LimitCardMode
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.chat.ChatContent
import org.junit.Test

/** A limit card in a chat has a small week. A tap on it shows the week bigger, in a sheet. */
class SharedLimitWeekStory : Story("See a shared limit's week bigger") {
    private val bigger = SemanticsMatcher("shows the week bigger") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == compose.activity.getString(R.string.limit_week_bigger)
    }

    @Test
    fun story() {
        val youtube = AppLimit(
            "demo.youtube", "YouTube", 60, 300,
            schedule = Schedule((1..5).associateWith { listOf(TimeWindow(480, 600), TimeWindow(1080, 1320)) }),
            caps = listOf(TimeCap(listOf(6, 7), 840, 1080, 30)),
        )
        val now = System.currentTimeMillis()
        val messages = listOf(
            ChatMessage("t1", DemoGarden.maya.uid, "This is what works for me. Want to try it?", MessageKind.TEXT, null, now - 60_000, pending = false),
            ChatMessage("l1", DemoGarden.maya.uid, "", MessageKind.LIMIT, null, now, pending = false, limit = youtube, limitMode = LimitCardMode.SHARED),
        )
        show(firstCaption = "Maya's shared limit has a small week above its text. Copy this limit stays on the card.") {
            Box(Modifier.statusBarsPadding()) { ChatContent(DemoGarden.robin, DemoGarden.chat, messages) }
        }
        step("A tap on the small week shows it bigger, with \"Shared by Maya\", the rows and Copy this limit.") {
            compose.onNode(bigger).performClick()
        }
    }
}
