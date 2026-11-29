package com.batteryleft.core

import java.time.Instant
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** One battery reading. [level] is percent 0..100. */
data class Sample(val epochMs: Long, val level: Int, val charging: Boolean)

/** What the surfaces show. */
data class Estimate(
    val level: Int,
    val charging: Boolean,
    /** Discharging: minutes until 0%. Charging: minutes until full. Null when unknown. */
    val minutesLeft: Long?,
    /**
     * Forecast discharge rate right now, percent per hour (null while charging or unknown). [minutesLeft] walks
     * [projection] forward, so with a time-of-day profile it is not simply level / this rate.
     */
    val percentPerHour: Double?,
    /** How the rate was obtained, for the app screen. */
    val basis: Basis,
    /** The drain forecast behind [minutesLeft] (discharging only); Replay scores it. */
    val projection: Projection? = null,
) {
    enum class Basis { RECENT, BLENDED, HISTORY, DEFAULT, CHARGING_SYSTEM, CHARGING_TREND, UNKNOWN }
}

/**
 * Time-left estimator.
 *
 * The rate is a blend of two things:
 *  - recent: a weighted least-squares slope over the current unplugged stretch (last [Params.recentWindowH]
 *    hours, newer readings count more, half-weight age [Params.halfLifeH] h). Reacts to what you are doing now.
 *  - history: a time-of-day drain profile from the unplugged stretches of the last [HISTORY_DAYS] days: the
 *    drain in each hour of the day (local time), smoothed with its neighbours and pulled towards the
 *    all-day average where that hour has little data ([Params.profilePriorH]). Nights drain much slower
 *    than days, so the profile knows that at 10 pm the hours ahead are cheap.
 *
 * Right after unplugging the recent slope is noise (1% steps), so history dominates; the longer the current
 * stretch, the more the recent slope counts (weight = span / (span + [Params.blendHalfH])). That weight
 * applies to the next few hours and fades with lead time (e-folding [Params.recentHorizonH] h): what you are
 * doing now says little about 3 am. Time left walks this rate forward hour by hour from now until the level
 * reaches 0.
 */
/** Tunable knobs of [Estimator]; see docs/accuracy.md for how they were chosen. */
data class Params(
    val recentWindowH: Double = 6.0,
    val halfLifeH: Double = 2.0,
    val blendHalfH: Double = 2.0,
    /** Used until there is any history, in percent per hour. */
    val defaultRate: Double = 100.0 / 36.0,
    /** Hour-of-day profile for the history part; false = one all-day average (the pre-BATT-ejcvjo model). */
    val useProfile: Boolean = true,
    /** Pseudo-hours of the all-day average mixed into each hour of the profile; more = flatter profile. */
    val profilePriorH: Double = 1.0,
    /** The recent slope's weight fades with how far ahead the forecast is, e-folding over this many hours. */
    val recentHorizonH: Double = 4.0,
) {
    companion object {
        /** Pixel Watch 5: measured 7.08 %/h unplugged over Nov 13-18 2026 (~14 h per charge); docs/accuracy.md. */
        val WATCH = Params(defaultRate = 7.1)
        /** Pixel 8: measured 3.98 %/h unplugged over Nov 13-18 2026 (~25 h per charge); docs/accuracy.md. */
        val PHONE = Params(defaultRate = 4.0)
    }
}

object Estimator {
    const val HISTORY_DAYS = 7
    const val MIN_RATE = 0.2
    const val MAX_RATE = 60.0
    /** A gap longer than this between readings splits a stretch (watch off, app killed). */
    const val MAX_GAP_H = 3.0

    private const val H = 3_600_000.0

    /**
     * @param history readings in any order (current reading may or may not be included).
     * @param current the reading taken now.
     * @param systemChargeMinutes BatteryManager.computeChargeTimeRemaining in minutes, if known.
     */
    fun estimate(
        history: List<Sample>,
        current: Sample,
        systemChargeMinutes: Long? = null,
        p: Params = Params.WATCH,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Estimate {
        val all = (history.filter { it.epochMs < current.epochMs } + current).sortedBy { it.epochMs }
        if (current.charging) return chargingEstimate(all, current, systemChargeMinutes, p)
        if (current.level <= 0) return Estimate(0, false, 0, null, Estimate.Basis.UNKNOWN)

        val stretches = dischargeStretches(all, current.epochMs)
        val currentStretch = stretches.lastOrNull()?.takeIf { it.last() == current } ?: listOf(current)
        val past = stretches.filter { it !== currentStretch }

        val historyRate = averageRate(past)
        val profile = historyRate?.let { if (p.useProfile) hourlyProfile(past, zone, it, p.profilePriorH) else null }
            ?: historyRate?.let { r -> List(24) { r } }
        val recent = recentSlope(currentStretch, current.epochMs, p)

        val base = profile ?: List(24) { p.defaultRate }
        val off = offsetMs(zone, current.epochMs)
        // The recent slope says what is happening now; its weight w fades with lead time, handing the hours
        // further ahead to the profile (or the default).
        val w = recent?.let { it.spanH / (it.spanH + p.blendHalfH) } ?: 0.0
        val basis = when {
            recent != null && profile != null -> Estimate.Basis.BLENDED
            recent != null -> Estimate.Basis.RECENT // no history yet: lean on the default meanwhile
            profile != null -> Estimate.Basis.HISTORY
            else -> Estimate.Basis.DEFAULT
        }
        // With no history the default is only a guess, so the recent slope keeps its weight all the way out.
        val horizon = if (profile != null) p.recentHorizonH else Double.POSITIVE_INFINITY
        val proj = Projection(current.epochMs, off, base, recent?.rate ?: 0.0, w, horizon)
        val hours = proj.hoursToDrop(current.level.toDouble())
        return Estimate(current.level, false, (hours * 60).toLong(), proj.rateNow(), basis, proj)
    }

    /** Hour of the day (0..23) of [localH] local hours since the epoch. */
    internal fun hourOf(localH: Double): Int = Math.floorMod(floor(localH).toLong(), 24L).toInt()

    private fun offsetMs(zone: ZoneId, ms: Long): Long =
        zone.rules.getOffset(Instant.ofEpochMilli(ms)).totalSeconds * 1000L

    /**
     * Drain in percent per hour for each local hour of the day (index 0 = midnight-1 am) over [stretches]:
     * every drop between two readings is spread over the clock hours it spans, the hourly sums are smoothed
     * 1-2-1 with the neighbouring hours, and each hour gets [priorH] pseudo-hours at [flatRate] so hours with
     * little data fall back to the all-day average.
     */
    fun hourlyProfile(stretches: List<List<Sample>>, zone: ZoneId, flatRate: Double, priorH: Double): List<Double> {
        val drop = DoubleArray(24)
        val hours = DoubleArray(24)
        for (st in stretches) {
            if ((st.last().epochMs - st.first().epochMs) / H < 0.5) continue
            for ((a, b) in st.zipWithNext()) {
                val off = offsetMs(zone, a.epochMs)
                val dt = (b.epochMs - a.epochMs) / H
                if (dt <= 0) continue
                val d = (a.level - b.level).toDouble()
                var t = (a.epochMs + off) / H
                val end = (b.epochMs + off) / H
                while (t < end) {
                    val next = minOf(floor(t) + 1, end)
                    val hour = hourOf(t)
                    val seg = next - t
                    hours[hour] += seg
                    drop[hour] += d * seg / dt
                    t = next
                }
            }
        }
        fun smooth(x: DoubleArray) = List(24) { (x[(it + 23) % 24] + 2 * x[it] + x[(it + 1) % 24]) / 4 }
        val sd = smooth(drop)
        val sh = smooth(hours)
        return List(24) { (sd[it] + priorH * flatRate) / (sh[it] + priorH) }
    }

    private fun chargingEstimate(all: List<Sample>, current: Sample, systemMinutes: Long?, p: Params): Estimate {
        if (current.level >= 100) return Estimate(100, true, 0, null, Estimate.Basis.CHARGING_SYSTEM)
        if (systemMinutes != null && systemMinutes > 0) {
            return Estimate(current.level, true, systemMinutes, null, Estimate.Basis.CHARGING_SYSTEM)
        }
        // Charging trend: slope over the trailing charging readings.
        val tail = all.takeLastWhile { it.charging }
        val slope = recentSlope(tail, current.epochMs, p, rising = true)
        if (slope == null || slope.rate <= 0.0) return Estimate(current.level, true, null, null, Estimate.Basis.UNKNOWN)
        val minutes = ((100 - current.level) / slope.rate * 60).toLong()
        return Estimate(current.level, true, minutes, null, Estimate.Basis.CHARGING_TREND)
    }

    /** Unplugged stretches within the history window, split by charging, rising level or long gaps. */
    fun dischargeStretches(sorted: List<Sample>, nowMs: Long): List<List<Sample>> {
        val cutoff = nowMs - HISTORY_DAYS * 24 * H.toLong()
        val out = mutableListOf<List<Sample>>()
        var cur = mutableListOf<Sample>()
        fun flush() { if (cur.isNotEmpty()) out += cur; cur = mutableListOf() }
        for (s in sorted) {
            if (s.epochMs < cutoff) continue
            if (s.charging) { flush(); continue }
            val prev = cur.lastOrNull()
            if (prev != null && (s.level > prev.level || (s.epochMs - prev.epochMs) / H > MAX_GAP_H)) flush()
            cur += s
        }
        flush()
        return out
    }

    /** Total drop / total time over past stretches, ignoring stretches under 30 minutes. */
    fun averageRate(stretches: List<List<Sample>>): Double? {
        var drop = 0.0
        var hours = 0.0
        for (st in stretches) {
            val span = (st.last().epochMs - st.first().epochMs) / H
            if (span < 0.5) continue
            drop += st.first().level - st.last().level
            hours += span
        }
        if (hours < 3.0 || drop <= 0) return null
        return drop / hours
    }

    data class Slope(val rate: Double, val spanH: Double)

    /**
     * Exponentially weighted least-squares slope, as a positive rate (percent/hour dropped, or gained when
     * [rising]). Null when the stretch is too short to say anything (< 20 min or < 2 readings).
     */
    fun recentSlope(stretch: List<Sample>, nowMs: Long, p: Params = Params.WATCH, rising: Boolean = false): Slope? {
        val pts = stretch.filter { (nowMs - it.epochMs) / H <= p.recentWindowH }
        if (pts.size < 2) return null
        val span = (pts.last().epochMs - pts.first().epochMs) / H
        if (span < 1.0 / 3.0) return null
        var sw = 0.0; var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
        for (pt in pts) {
            val x = (pt.epochMs - nowMs) / H
            val w = exp(-(-x) * LN2 / p.halfLifeH)
            val y = pt.level.toDouble()
            sw += w; sx += w * x; sy += w * y; sxx += w * x * x; sxy += w * x * y
        }
        val den = sw * sxx - sx * sx
        if (den <= 1e-12) return null
        val slope = (sw * sxy - sx * sy) / den
        val rate = if (rising) slope else -slope
        // A flat or (for discharge) rising slope inside the stretch means "barely draining".
        return Slope(max(rate, if (rising) 0.0 else MIN_RATE), min(span, p.recentWindowH))
    }

    private const val LN2 = 0.6931471805599453
}

/**
 * Discharge forecast from [startMs]. The rate at lead time t hours is
 * `w(t) * recentRate + (1 - w(t)) * historyByHour[local hour]` with `w(t) = recentWeight * exp(-t / recentHorizonH)`,
 * clamped to [Estimator.MIN_RATE]..[Estimator.MAX_RATE]. [offsetMs] is the local UTC offset at the start.
 * With a flat history and an infinite horizon this is the old `w * recent + (1 - w) * average`.
 */
class Projection(
    val startMs: Long,
    private val offsetMs: Long,
    val historyByHour: List<Double>,
    val recentRate: Double = 0.0,
    val recentWeight: Double = 0.0,
    val recentHorizonH: Double = Double.POSITIVE_INFINITY,
) {
    /** Forecast rate, percent per hour, at [leadH] hours ahead and local hour of day [hour]. */
    fun rateAt(leadH: Double, hour: Int): Double {
        val w = recentWeight * exp(-leadH / recentHorizonH)
        return (w * recentRate + (1 - w) * historyByHour[hour]).coerceIn(Estimator.MIN_RATE, Estimator.MAX_RATE)
    }

    /** Forecast rate at the start. */
    fun rateNow(): Double = rateAt(0.0, Estimator.hourOf((startMs + offsetMs) / H))

    /** Hours until the level has dropped by [points], walking the hourly rates forward from the start. */
    fun hoursToDrop(points: Double): Double {
        if (points <= 0) return 0.0
        var left = points
        val t0 = (startMs + offsetMs) / H // local hours since epoch
        var t = t0
        while (t - t0 < MAX_H) {
            val next = floor(t) + 1
            val seg = next - t
            val r = rateAt(t - t0 + seg / 2, Estimator.hourOf(t))
            if (r * seg >= left) return t - t0 + left / r
            left -= r * seg
            t = next
        }
        return MAX_H
    }

    private companion object {
        const val H = 3_600_000.0
        const val MAX_H = 24.0 * 60
    }
}
