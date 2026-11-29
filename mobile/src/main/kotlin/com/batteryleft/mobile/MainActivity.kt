package com.batteryleft.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.batteryleft.core.Estimate
import com.batteryleft.core.Format
import com.batteryleft.core.Sample
import com.batteryleft.shared.Battery
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Screen() } }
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
        Column(
            Modifier.fillMaxSize().background(Color(0xFF101418)).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            Text(Format.percent(e.level), fontSize = 64.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(if (e.charging) Format.headline(e) else "${Format.long(e.minutesLeft)} left", fontSize = 28.sp,
                color = Color(UiColors.forLevel(e.level, e.charging)))
            Text(
                if (e.charging) (at?.let { "full at $it" } ?: "charging")
                else "empty ${at ?: "--"} · ${Format.rate(e.percentPerHour)}",
                fontSize = 16.sp, color = Color(0xFFAAAAAA),
            )
            Graph(history, now)
            Text("last 24 h · ${basisText(e)} · ${history.size} readings", fontSize = 12.sp, color = Color(0xFFAAAAAA))
            Text("Add the \"Battery left\" widget from the home screen's widget picker.", fontSize = 12.sp, color = Color(0xFF777777))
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

@Composable
fun Graph(history: List<Sample>, now: Long) {
    val from = now - 24 * 3_600_000L
    val pts = history.filter { it.epochMs >= from }
    Canvas(Modifier.fillMaxWidth().height(140.dp)) {
        val grid = Color(0xFF333333)
        for (y in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) drawLine(grid, Offset(0f, size.height * y), Offset(size.width, size.height * y), 1f)
        fun x(t: Long) = (t - from).toFloat() / (now - from) * size.width
        fun y(l: Int) = size.height * (1f - l / 100f)
        for (i in 1 until pts.size) {
            val a = pts[i - 1]; val b = pts[i]
            if (b.epochMs - a.epochMs > 3 * 3_600_000L) continue
            drawLine(if (b.charging) Color(0xFF42A5F5) else Color(0xFF4CAF50),
                Offset(x(a.epochMs), y(a.level)), Offset(x(b.epochMs), y(b.level)), 4f)
        }
    }
}
