package com.batteryleft.core

import java.io.File
import java.time.ZoneId
import kotlin.math.abs

/**
 * Replays [Estimator] over a real samples.csv to measure how good its time-left numbers were.
 *
 * At every unplugged reading it asks the estimator for time-left using only the readings before it, then
 * compares that with what actually happened over the rest of that unplugged stretch:
 *  - **time left**: the forecast's hours for the drop that really happened over the rest of this unplugged
 *    stretch, against the hours it took (for a flat rate: actual / predicted average drain). Only scored
 *    when at least [MIN_REST_H] hours and [MIN_REST_DROP] points of the stretch follow, so 1% steps don't
 *    dominate. This stands in for the number the surfaces show.
 *  - **next 10 points**: predicted vs actual time until the level is 10 points lower, when that happens
 *    before the next charge.
 *
 * Run: `./gradlew :core:replay -Pcsv=data/phone-samples.csv[,more.csv] [-Ptune=phone|watch]`
 */
object Replay {
    const val MIN_REST_H = 1.0
    const val MIN_REST_DROP = 3
    const val HORIZON_DROP = 10

    data class Point(
        val epochMs: Long,
        val level: Int,
        val basis: Estimate.Basis,
        /** Predicted / actual time-left minus one (+0.2 = predicted 20% too long). Null when not scorable. */
        val timeLeftErr: Double?,
        val horizonErr: Double?,
    )

    data class Stats(val n: Int, val medianAbs: Double, val medianSigned: Double, val within20: Double) {
        fun row(label: String) = "| $label | $n | ${pct(medianAbs)} | ${signed(medianSigned)} | ${pct(within20)} |"
    }

    fun parseCsv(lines: List<String>): List<Sample> = lines.mapNotNull { line ->
        val p = line.trim().split(',')
        if (p.size != 3) null else runCatching { Sample(p[0].toLong(), p[1].toInt(), p[2] == "1") }.getOrNull()
    }.sortedBy { it.epochMs }

    fun replay(samples: List<Sample>, p: Params, zone: ZoneId = ZoneId.systemDefault()): List<Point> {
        val s = samples.sortedBy { it.epochMs }
        val out = mutableListOf<Point>()
        for (i in s.indices) {
            val cur = s[i]
            if (cur.charging || cur.level <= 0) continue
            val est = Estimator.estimate(s.subList(0, i), cur, null, p, zone)
            val proj = est.projection ?: continue
            val end = stretchEnd(s, i)
            out += Point(cur.epochMs, cur.level, est.basis, timeLeftErr(s, i, end, proj::hoursToDrop), horizonErr(s, i, end, proj::hoursToDrop))
        }
        return out
    }

    /** Index of the last reading of the unplugged stretch that starts at or before [i]. */
    private fun stretchEnd(s: List<Sample>, i: Int): Int {
        var j = i
        while (j + 1 < s.size) {
            val a = s[j]; val b = s[j + 1]
            if (b.charging || b.level > a.level || (b.epochMs - a.epochMs) / H > Estimator.MAX_GAP_H) break
            j++
        }
        return j
    }

    /** Predicted / actual hours for the drop that really happened over the rest of the stretch, minus one. */
    private fun timeLeftErr(s: List<Sample>, i: Int, end: Int, hoursToDrop: (Double) -> Double): Double? {
        val hours = (s[end].epochMs - s[i].epochMs) / H
        val drop = s[i].level - s[end].level
        if (hours < MIN_REST_H || drop < MIN_REST_DROP) return null
        return hoursToDrop(drop.toDouble()) / hours - 1
    }

    private fun horizonErr(s: List<Sample>, i: Int, end: Int, hoursToDrop: (Double) -> Double): Double? {
        val target = s[i].level - HORIZON_DROP
        val hit = (i + 1..end).firstOrNull { s[it].level <= target } ?: return null
        val actualH = (s[hit].epochMs - s[i].epochMs) / H
        return hoursToDrop(HORIZON_DROP.toDouble()) / actualH - 1
    }

    fun stats(errs: List<Double>): Stats? {
        if (errs.isEmpty()) return null
        return Stats(
            errs.size,
            median(errs.map { abs(it) }),
            median(errs),
            errs.count { abs(it) <= 0.2 }.toDouble() / errs.size,
        )
    }

    fun medianAbsTimeLeft(samples: List<Sample>, p: Params): Double =
        stats(replay(samples, p).mapNotNull { it.timeLeftErr })?.medianAbs ?: Double.NaN

    /** Error if every prediction used the same [rate]: a hindsight baseline. */
    fun medianAbsConstant(samples: List<Sample>, rate: Double): Double {
        val s = samples.sortedBy { it.epochMs }
        val errs = s.indices.filter { !s[it].charging && s[it].level > 0 }.mapNotNull { timeLeftErr(s, it, stretchEnd(s, it)) { d -> d / rate } }
        return stats(errs)?.medianAbs ?: Double.NaN
    }

    /** Overall unplugged drain over the whole log, percent per hour: a measured default rate. */
    fun overallRate(samples: List<Sample>): Double? {
        val s = samples.sortedBy { it.epochMs }
        return Estimator.averageRate(Estimator.dischargeStretches(s, s.last().epochMs + 1))
    }

    /** Median abs error of time left and of next-10-points for [p]. */
    fun medianAbsBoth(samples: List<Sample>, p: Params, zone: ZoneId = ZoneId.systemDefault()): Pair<Double, Double> {
        val pts = replay(samples, p, zone)
        fun m(xs: List<Double>) = stats(xs)?.medianAbs ?: Double.NaN
        return m(pts.mapNotNull { it.timeLeftErr }) to m(pts.mapNotNull { it.horizonErr })
    }

    /**
     * Coarse grid search. Ranked by the mean of the time-left and next-10-points median abs errors, so a
     * better time-left number doesn't come at the price of a worse near-term one. Returns all, best first.
     */
    fun tune(samples: List<Sample>, base: Params): List<Pair<Params, Pair<Double, Double>>> {
        val grid = mutableListOf<Params>()
        for (w in listOf(3.0, 6.0, 12.0, 24.0)) for (hl in listOf(1.0, 2.0, 4.0, 8.0)) for (b in listOf(0.5, 2.0, 4.0, 8.0, 16.0))
            grid += base.copy(recentWindowH = w, halfLifeH = hl, blendHalfH = b)
        if (base.useProfile) for (prior in listOf(1.0, 2.0, 4.0, 8.0, 16.0)) for (hz in listOf(1.0, 2.0, 4.0, 8.0, Double.POSITIVE_INFINITY))
            for (b in listOf(0.5, 2.0, 4.0, 8.0)) grid += base.copy(profilePriorH = prior, recentHorizonH = hz, blendHalfH = b)
        return grid.map { it to medianAbsBoth(samples, it) }.sortedBy { (it.second.first + it.second.second) / 2 }
    }

    fun report(label: String, samples: List<Sample>, p: Params): String {
        val pts = replay(samples, p)
        val sb = StringBuilder()
        sb.appendLine("| $label | n | median abs err | median signed | within ±20% |")
        sb.appendLine("|---|---|---|---|---|")
        stats(pts.mapNotNull { it.timeLeftErr })?.let { sb.appendLine(it.row("time left (all)")) }
        for (basis in Estimate.Basis.entries) {
            stats(pts.filter { it.basis == basis }.mapNotNull { it.timeLeftErr })?.let { sb.appendLine(it.row("time left, $basis")) }
        }
        stats(pts.mapNotNull { it.horizonErr })?.let { sb.appendLine(it.row("next $HORIZON_DROP points")) }
        return sb.toString()
    }

    private const val H = 3_600_000.0
    private fun median(xs: List<Double>): Double {
        val v = xs.sorted(); val n = v.size
        return if (n % 2 == 1) v[n / 2] else (v[n / 2 - 1] + v[n / 2]) / 2
    }
    private fun pct(x: Double) = "%.0f%%".format(x * 100)
    private fun signed(x: Double) = "%+.0f%%".format(x * 100)
}

fun main(args: Array<String>) {
    val tune = args.firstOrNull { it.startsWith("--tune=") }?.substringAfter('=')
    val files = args.filterNot { it.startsWith("--") }
    require(files.isNotEmpty()) { "usage: replay <samples.csv>... [--tune=phone|watch]" }
    val samples = files.flatMap { Replay.parseCsv(File(it).readLines()) }.distinctBy { it.epochMs }.sortedBy { it.epochMs }
    val base = if (tune == "phone") Params.PHONE else Params.WATCH
    val spanD = (samples.last().epochMs - samples.first().epochMs) / 86_400_000.0
    println("${samples.size} readings over %.1f days; overall unplugged drain %.2f %%/h".format(spanD, Replay.overallRate(samples) ?: Double.NaN))
    println()
    println(Replay.report("current $base", samples, base))
    if (tune != null) {
        val overall = Replay.overallRate(samples) ?: base.defaultRate
        println("Baselines (median abs time-left error):")
        println("  pre-profile model (flat all-day history): %.1f%%".format(100 * Replay.medianAbsTimeLeft(samples, base.copy(useProfile = false, recentHorizonH = Double.POSITIVE_INFINITY))))
        println("  pure history, default=overall: %.1f%%".format(100 * Replay.medianAbsTimeLeft(samples, base.copy(blendHalfH = 1e9, defaultRate = overall))))
        println("  current knobs, default=overall: %.1f%%".format(100 * Replay.medianAbsTimeLeft(samples, base.copy(defaultRate = overall))))
        println("  constant overall rate (hindsight): %.1f%%".format(100 * Replay.medianAbsConstant(samples, overall)))
        println()
        println("Best grid points (median abs error: time left / next ${Replay.HORIZON_DROP} points):")
        Replay.tune(samples, base).take(15).forEach { (p, e) -> println("  %.1f%% / %.1f%%  %s".format(e.first * 100, e.second * 100, p)) }
    }
}
