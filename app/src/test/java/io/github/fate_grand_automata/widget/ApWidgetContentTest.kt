package io.github.fate_grand_automata.widget

import android.app.Application
import android.appwidget.AppWidgetHostView
import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Date
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "ko")
class ApWidgetContentTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val now = 1_800_000_000L
    private fun model(id: String = "7001", fullAt: Long? = now + 3600) = ApWidgetModel(
        accountId = id,
        name = "계정 $id",
        ap = 57,
        apMax = 142,
        fullAt = fullAt,
        dataTime = now - 600,
    )
    private fun clock(t: Long) = android.text.format.DateFormat.getTimeFormat(context).format(Date(t * 1000))

    @Test fun textsShowApFullTimeAndThisAccountsCollectionAge() {
        val texts = apWidgetTexts(context, model(), now)
        assertEquals("57 / 142", texts.ap)
        assertEquals("완충 ${clock(now + 3600)}", texts.fullLine)
        assertEquals("10분 전", texts.age)
        assertEquals("계정 7001", texts.name)
        assertTrue(!texts.fullLine.contains("("))
    }

    @Test fun fullApSaysSoWithoutATime() {
        assertEquals("AP 가득 참", apWidgetTexts(context, model(fullAt = null), now).fullLine)
    }

    @Test fun ageTextCoversEveryUnit() {
        assertEquals("방금", dataAgeText(context, DataAge.Now))
        assertEquals("5분 전", dataAgeText(context, DataAge.Minutes(5)))
        assertEquals("2시간 전", dataAgeText(context, DataAge.Hours(2)))
        assertEquals("3일 전", dataAgeText(context, DataAge.Days(3)))
    }

    @Test fun timeFormatFollowsDevice12And24HourSetting() {
        val resolver = context.contentResolver
        android.provider.Settings.System.putString(resolver, android.provider.Settings.System.TIME_12_24, "24")
        val h24 = apWidgetTexts(context, model(), now).fullLine
        assertTrue(Regex("""\d{2}:\d{2}$""").containsMatchIn(h24), h24)
        android.provider.Settings.System.putString(resolver, android.provider.Settings.System.TIME_12_24, "12")
        val h12 = apWidgetTexts(context, model(), now).fullLine
        assertTrue(h12.contains("오전") || h12.contains("오후"), h12)
    }

    @Test fun serviceWidgetShowsOffAndStartsWhileStopped() {
        val root = buildServiceWidgetViews(context, started = false).apply(context, AppWidgetHostView(context))
        assertEquals("OFF", root.findViewById<TextView>(R.id.service_tile_label).text.toString())
        root.findViewById<View>(R.id.service_tile).performClick()
        val intent = shadowOf(context as Application).nextStartedActivity
        assertEquals(WidgetIntents.startService(context).action, intent.action)
    }

    @Test fun serviceWidgetShowsOnAndStopsWhileRunning() {
        val root = buildServiceWidgetViews(context, started = true).apply(context, AppWidgetHostView(context))
        assertEquals("ON", root.findViewById<TextView>(R.id.service_tile_label).text.toString())
        root.findViewById<View>(R.id.service_tile).performClick()
        val intent = shadowOf(context as Application).broadcastIntents.last()
        assertEquals(StopServiceReceiver::class.java.name, intent.component!!.className)
    }
}
