package com.batteryleft.mobile

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider as FixedColor
import com.batteryleft.core.Format
import com.batteryleft.shared.Battery

/** Home-screen widget: "62%   18h left" over a level bar, and when it runs out. */
class BatteryWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val (e, _) = Battery.sampleAndEstimate(context)
        val at = Format.clockAt(System.currentTimeMillis(), e.minutesLeft, java.time.ZoneId.systemDefault(),
            android.text.format.DateFormat.is24HourFormat(context))
        val accent = Color(UiColors.forLevel(e.level, e.charging))
        provideContent {
            Column(
                modifier = GlanceModifier.fillMaxSize().background(Color(0xE0101418)).cornerRadius(16.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clickable(actionStartActivity<MainActivity>()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(Format.percent(e.level), style = TextStyle(color = FixedColor(Color.White), fontSize = 22.sp, fontWeight = FontWeight.Bold))
                    Spacer(GlanceModifier.defaultWeight())
                    Text(Format.headline(e), style = TextStyle(color = FixedColor(accent), fontSize = 18.sp, fontWeight = FontWeight.Bold))
                }
                Spacer(GlanceModifier.height(4.dp))
                LinearProgressIndicator(
                    progress = e.level / 100f,
                    modifier = GlanceModifier.fillMaxWidth().height(6.dp),
                    color = ColorProvider(accent, accent),
                    backgroundColor = ColorProvider(Color(0xFF333333), Color(0xFF333333)),
                )
                if (at != null && !(e.charging && e.level >= 100)) {
                    Spacer(GlanceModifier.height(2.dp))
                    Text((if (e.charging) "full at " else "empty ") + at, style = TextStyle(color = FixedColor(Color(0xFFAAAAAA)), fontSize = 12.sp))
                }
            }
        }
    }
}

class BatteryWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BatteryWidget()
}

object UiColors {
    fun forLevel(level: Int, charging: Boolean): Long = when {
        charging -> 0xFF42A5F5
        level <= 15 -> 0xFFF44336
        level <= 30 -> 0xFFFFB300
        else -> 0xFF4CAF50
    }
}
