package com.batteryleft.wear

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.degrees
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.DimensionBuilders.wrap
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.Arc
import androidx.wear.protolayout.LayoutElementBuilders.ArcLine
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.FontStyle
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.batteryleft.core.Estimate
import com.batteryleft.core.Format
import com.batteryleft.shared.Battery
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** Tile: ring = battery level; centre = percent, time left, wall-clock time it runs out, drain rate. */
class BatteryTileService : TileService() {
    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val (e, _) = Battery.sampleAndEstimate(this)
        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(RES_VERSION)
            .setFreshnessIntervalMillis(5 * 60_000L)
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout(e)))
            .build()
        return Futures.immediateFuture(tile)
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(ResourceBuilders.Resources.Builder().setVersion(RES_VERSION).build())

    private fun layout(e: Estimate): LayoutElementBuilders.LayoutElement {
        val color = Colors.forLevel(e.level, e.charging)
        val is24 = android.text.format.DateFormat.is24HourFormat(this)
        val at = Format.clockAt(System.currentTimeMillis(), e.minutesLeft, java.time.ZoneId.systemDefault(), is24)
        val content = Column.Builder()
            .addContent(text(Format.percent(e.level), 40f, Colors.TEXT, bold = true))
            .addContent(
                text(
                    when {
                        e.charging && e.level >= 100 -> "Full"
                        e.charging -> if (e.minutesLeft == null) "Charging" else "Full in ${Format.long(e.minutesLeft)}"
                        else -> "${Format.long(e.minutesLeft)} left"
                    },
                    18f, color, bold = true,
                ),
            )
            .apply {
                if (at != null && !(e.charging && e.level >= 100)) addContent(text((if (e.charging) "at " else "empty ") + at, 13f, Colors.MUTED))
                if (!e.charging) addContent(text(Format.rate(e.percentPerHour), 12f, Colors.MUTED))
            }
            .build()

        val arc = Arc.Builder()
            .setAnchorType(LayoutElementBuilders.ARC_ANCHOR_START)
            .setAnchorAngle(degrees(0f))
            .addContent(arcLine(360f, Colors.TRACK))
            .build()
        val fill = Arc.Builder()
            .setAnchorType(LayoutElementBuilders.ARC_ANCHOR_START)
            .setAnchorAngle(degrees(0f))
            .addContent(arcLine((360f * e.level / 100f).coerceAtLeast(2f), color))
            .build()

        val open = ModifiersBuilders.Clickable.Builder()
            .setId("open")
            .setOnClick(
                ActionBuilders.LaunchAction.Builder().setAndroidActivity(
                    ActionBuilders.AndroidActivity.Builder()
                        .setPackageName(packageName).setClassName(MainActivity::class.java.name).build(),
                ).build(),
            ).build()

        return Box.Builder()
            .setWidth(expand()).setHeight(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(open).build())
            .addContent(arc)
            .addContent(fill)
            .addContent(Box.Builder().setWidth(dp(150f)).setHeight(wrap())
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                .addContent(content).build())
            .build()
    }

    private fun arcLine(length: Float, color: Int) = ArcLine.Builder()
        .setLength(degrees(length)).setThickness(dp(8f)).setColor(argb(color)).build()

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = Text.Builder()
        .setText(s).setMaxLines(1)
        .setFontStyle(
            FontStyle.Builder().setSize(sp(size)).setColor(argb(color))
                .apply { if (bold) setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD) }.build(),
        ).build()

    private companion object { const val RES_VERSION = "1" }
}

object Colors {
    const val TEXT = 0xFFFFFFFF.toInt()
    const val MUTED = 0xFFAAAAAA.toInt()
    const val TRACK = 0xFF2A2A2A.toInt()
    const val GREEN = 0xFF4CAF50.toInt()
    const val AMBER = 0xFFFFB300.toInt()
    const val RED = 0xFFF44336.toInt()
    const val BLUE = 0xFF42A5F5.toInt()
    fun forLevel(level: Int, charging: Boolean): Int = when {
        charging -> BLUE
        level <= 15 -> RED
        level <= 30 -> AMBER
        else -> GREEN
    }
}
