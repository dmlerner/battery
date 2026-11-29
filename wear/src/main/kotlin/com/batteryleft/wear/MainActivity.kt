package com.batteryleft.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.batteryleft.core.Estimate
import com.batteryleft.core.Format
import com.batteryleft.core.Sample
import com.batteryleft.shared.Battery
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Screen() } }
    }

    @Composable
    private fun Screen() {
        var state by remember { mutableStateOf(Battery.sampleAndEstimate(this)) }
        LaunchedEffect(Unit) {
            BatteryLeftApp.refreshSurfaces(this@MainActivity)
            while (true) { delay(30_000); state = Battery.sampleAndEstimate(this@MainActivity) }
        }
        val (e, history) = state
        val now = System.currentTimeMillis()
        val at = Format.clockAt(now, e.minutesLeft, java.time.ZoneId.systemDefault(),
            android.text.format.DateFormat.is24HourFormat(this))
        ScalingLazyColumn(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item { Text(Format.percent(e.level), fontSize = 40.sp, fontWeight = FontWeight.Bold) }
            item { Text(Format.headline(e), fontSize = 20.sp, color = Color(Colors.forLevel(e.level, e.charging))) }
            item {
                Text(
                    when {
                        e.charging -> at?.let { "full at $it" } ?: "charging"
                        else -> "empty ${at ?: "--"} · ${Format.rate(e.percentPerHour)}"
                    },
                    fontSize = 13.sp, color = Color(Colors.MUTED), textAlign = TextAlign.Center,
                )
            }
            item { Graph(history, now) }
            item {
                Text("last 24 h · ${basisText(e)} · ${history.size} readings", fontSize = 11.sp,
                    color = Color(Colors.MUTED), textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }

    private fun basisText(e: Estimate) = when (e.basis) {
        Estimate.Basis.RECENT -> "learning (no history yet)"
        Estimate.Basis.BLENDED -> "recent + 7-day average"
        Estimate.Basis.HISTORY -> "7-day average"
        Estimate.Basis.DEFAULT -> "default guess"
        Estimate.Basis.CHARGING_SYSTEM -> "system charge estimate"
        Estimate.Basis.CHARGING_TREND -> "charge trend"
        Estimate.Basis.UNKNOWN -> "unknown"
    }
}

/** Level over the last 24 h: blue where charging, green otherwise. */
@Composable
fun Graph(history: List<Sample>, now: Long) {
    val from = now - 24 * 3_600_000L
    val pts = history.filter { it.epochMs >= from }
    Canvas(Modifier.fillMaxWidth(0.8f).height(60.dp)) {
        val grid = Color(0xFF333333)
        for (y in listOf(0f, 0.5f, 1f)) drawLine(grid, Offset(0f, size.height * y), Offset(size.width, size.height * y), 1f)
        fun x(t: Long) = (t - from).toFloat() / (now - from) * size.width
        fun y(l: Int) = size.height * (1f - l / 100f)
        for (i in 1 until pts.size) {
            val a = pts[i - 1]; val b = pts[i]
            if (b.epochMs - a.epochMs > 3 * 3_600_000L) continue
            drawLine(if (b.charging) Color(Colors.BLUE) else Color(Colors.GREEN),
                Offset(x(a.epochMs), y(a.level)), Offset(x(b.epochMs), y(b.level)), 3f)
        }
    }
}
