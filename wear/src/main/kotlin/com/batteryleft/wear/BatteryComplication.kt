package com.batteryleft.wear

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.batteryleft.core.Estimate
import com.batteryleft.core.Format
import com.batteryleft.shared.Battery

/**
 * Battery complication. RANGED_VALUE is the bar (value = percent); its text and title carry the percent and
 * the time left ("18h", "4.5h", "45m"; "+45m" while charging = time to full). Which of the two the face draws
 * where is up to the face, so [layout] decides which goes in text and which in title.
 */
abstract class BatteryComplication(private val layout: Layout) : SuspendingComplicationDataSourceService() {
    enum class Layout { PERCENT_FIRST, TIME_FIRST, ONE_LINE }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        build(type, Estimate(62, false, 18 * 60 + 20, 3.4, Estimate.Basis.BLENDED))

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val (e, _) = Battery.sampleAndEstimate(this)
        return build(request.complicationType, e)
    }

    private fun build(type: ComplicationType, e: Estimate): ComplicationData {
        val pct = Format.percent(e.level)
        val time = timeText(e)
        val (text, title) = when (layout) {
            Layout.PERCENT_FIRST -> pct to time
            Layout.TIME_FIRST -> time to pct
            Layout.ONE_LINE -> "$pct $time" to null
        }
        val desc = plain(
            if (e.charging) "Battery $pct, charging, ${Format.headline(e)}"
            else "Battery $pct, about ${Format.long(e.minutesLeft)} left",
        )
        val tap = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return when (type) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(
                value = e.level.toFloat(), min = 0f, max = 100f, contentDescription = desc,
            ).setText(plain(text)).apply { title?.let { setTitle(plain(it)) } }.setTapAction(tap).build()

            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(plain(text), desc)
                .apply { title?.let { setTitle(plain(it)) } }.setTapAction(tap).build()

            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
                plain("$pct · ${Format.headline(e)}"), desc,
            ).setTapAction(tap).build()

            else -> NoDataComplicationData()
        }
    }

    private fun timeText(e: Estimate): String = when {
        e.charging && e.level >= 100 -> "full"
        e.charging -> "+" + Format.compact(e.minutesLeft)
        else -> Format.compact(e.minutesLeft)
    }

    private fun plain(s: String) = PlainComplicationText.Builder(s).build()
}

class PercentFirstComplication : BatteryComplication(Layout.PERCENT_FIRST)
class TimeFirstComplication : BatteryComplication(Layout.TIME_FIRST)
class OneLineComplication : BatteryComplication(Layout.ONE_LINE)
