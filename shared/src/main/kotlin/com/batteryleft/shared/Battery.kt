package com.batteryleft.shared

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.batteryleft.core.Estimate
import com.batteryleft.core.Estimator
import com.batteryleft.core.Params
import com.batteryleft.core.Sample
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Entry point for every surface: read the battery now, append it to the sample log, and estimate.
 * Every complication/tile/widget request also records a reading, so the log fills in as fast as the
 * surfaces are refreshed (5 min for the complication); the WorkManager job is the 15-minute backstop.
 */
object Battery {
    /** Set by each app's Application: pushes a refresh to its complication/tile/widget after a sample. */
    @Volatile var onSampled: ((Context) -> Unit)? = null

    fun read(context: Context): Sample {
        val i: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else
            context.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = plugged || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return Sample(System.currentTimeMillis(), pct.coerceIn(0, 100), charging)
    }

    /** Read now, log, estimate. Safe to call from any surface; cheap (one small file). */
    fun sampleAndEstimate(context: Context): Pair<Estimate, List<Sample>> {
        val now = read(context)
        val history = SampleStore.appendAndLoad(context, now)
        val chargeMin = if (now.charging) {
            val ms = context.getSystemService(BatteryManager::class.java).computeChargeTimeRemaining()
            if (ms > 0) ms / 60_000 else null
        } else null
        return Estimator.estimate(history, now, chargeMin, params(context)) to history
    }

    /** Estimator knobs for this device: the watch and phone drain very differently. */
    fun params(context: Context): Params =
        if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH)) Params.WATCH else Params.PHONE

    fun schedule(context: Context) {
        val req = PeriodicWorkRequestBuilder<SampleWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork("battery-sample", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

class SampleWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        Battery.sampleAndEstimate(applicationContext)
        runCatching { Battery.onSampled?.invoke(applicationContext) }
        return Result.success()
    }
}

/**
 * Append-only CSV log "epochMs,level,charging" in filesDir, keeping [KEEP_DAYS] days. A reading is skipped
 * when the last one is under [MIN_GAP_MS] old and identical (level and charging), so frequent surface
 * refreshes don't bloat it. Rewritten (pruned) when it grows past [MAX_LINES].
 */
object SampleStore {
    private const val FILE = "samples.csv"
    private const val KEEP_DAYS = 8L
    private const val MIN_GAP_MS = 4 * 60_000L
    private const val MAX_LINES = 6000

    @Synchronized
    fun appendAndLoad(context: Context, s: Sample): List<Sample> {
        val f = File(context.filesDir, FILE)
        val all = load(f)
        val last = all.lastOrNull()
        val skip = last != null && s.epochMs - last.epochMs < MIN_GAP_MS &&
            last.level == s.level && last.charging == s.charging
        // Also always record charging state flips and level changes, even inside the gap.
        if (!skip) f.appendText("${s.epochMs},${s.level},${if (s.charging) 1 else 0}\n")
        val result = if (skip) all else all + s
        val cutoff = s.epochMs - KEEP_DAYS * 24 * 3_600_000L
        val stale = result.first().epochMs < cutoff - 24 * 3_600_000L // prune about once a day
        if (result.size > MAX_LINES || stale) {
            val kept = result.filter { it.epochMs >= cutoff }
            f.writeText(kept.joinToString("") { "${it.epochMs},${it.level},${if (it.charging) 1 else 0}\n" })
            return kept
        }
        return result
    }

    @Synchronized
    fun loadAll(context: Context): List<Sample> = load(File(context.filesDir, FILE))

    private fun load(f: File): List<Sample> {
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { line ->
            val p = line.split(',')
            if (p.size != 3) null else runCatching { Sample(p[0].toLong(), p[1].toInt(), p[2] == "1") }.getOrNull()
        }.sortedBy { it.epochMs }
    }
}

class StartReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Battery.schedule(context)
        Battery.sampleAndEstimate(context)
        runCatching { Battery.onSampled?.invoke(context) }
    }
}
