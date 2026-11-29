package com.batteryleft.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneOffset

class EstimatorTest {
    private val h = 3_600_000L
    private val t0 = 1_700_000_000_000L

    /** Readings every 5 min draining at [rate] %/h from [start] for [hours], level floored to whole percent. */
    private fun drain(startMs: Long, start: Double, rate: Double, hours: Double): List<Sample> =
        (0..(hours * 12).toInt()).map { i ->
            val t = startMs + i * 5 * 60_000L
            Sample(t, (start - rate * i / 12.0).toInt(), false)
        }

    @Test fun noHistoryUsesDefault() {
        val e = Estimator.estimate(emptyList(), Sample(t0, 90, false))
        assertThat(e.basis).isEqualTo(Estimate.Basis.DEFAULT)
        assertThat(e.minutesLeft).isEqualTo((90 / Params.WATCH.defaultRate * 60).toLong())
    }

    @Test fun longSteadyDrainConvergesOnTrueRate() {
        val s = drain(t0, 100.0, 4.0, 10.0)
        val e = Estimator.estimate(s.dropLast(1), s.last(), p = Params.WATCH.copy(defaultRate = 4.0))
        assertThat(e.percentPerHour!!).isWithin(0.6).of(4.0)
        // 60% left at 4%/h = 15 h
        assertThat(e.minutesLeft!!.toDouble()).isWithin(150.0).of(15 * 60.0)
    }

    @Test fun historyDominatesJustAfterUnplug() {
        // Two past days at 3%/h, separated by charges.
        val day1 = drain(t0, 100.0, 3.0, 20.0)
        val charge1 = listOf(Sample(t0 + 21 * h, 50, true))
        val day2 = drain(t0 + 24 * h, 100.0, 3.0, 20.0)
        val charge2 = listOf(Sample(t0 + 45 * h, 60, true))
        // Unplugged 10 minutes ago, quick 1% blip.
        val now = t0 + 48 * h
        val cur = listOf(Sample(now - 10 * 60_000, 100, false))
        val e = Estimator.estimate(day1 + charge1 + day2 + charge2 + cur, Sample(now, 99, false))
        assertThat(e.basis).isEqualTo(Estimate.Basis.HISTORY)
        assertThat(e.percentPerHour!!).isWithin(0.3).of(3.0)
    }

    @Test fun recentHeavyUseRaisesRateGradually() {
        val day1 = drain(t0, 100.0, 3.0, 20.0)
        val charge = listOf(Sample(t0 + 21 * h, 40, true))
        val now = t0 + 24 * h
        val heavy = drain(now - 3 * h, 100.0, 12.0, 3.0)
        val e = Estimator.estimate(day1 + charge + heavy.dropLast(1), heavy.last())
        assertThat(e.basis).isEqualTo(Estimate.Basis.BLENDED)
        assertThat(e.percentPerHour!!).isGreaterThan(6.0)
        assertThat(e.percentPerHour!!).isLessThan(12.5)
    }

    /** Days of readings every 15 min draining [night] %/h from 00-08h UTC and [day] %/h otherwise, charged at 23h. */
    private fun dayNightHistory(days: Int, night: Double, day: Double): List<Sample> {
        val midnight = t0 - Math.floorMod(t0, 24 * h) // a UTC midnight
        val out = mutableListOf<Sample>()
        for (d in 0 until days) {
            val start = midnight + d * 24 * h
            var level = 100.0
            for (q in 0 until 23 * 4) {
                out += Sample(start + q * 15 * 60_000L, level.toInt(), false)
                level -= (if (q < 8 * 4) night else day) / 4
            }
            out += Sample(start + 23 * h + 30 * 60_000L, 90, true)
        }
        return out
    }

    @Test fun profileLearnsSlowNights() {
        val hist = dayNightHistory(5, night = 1.0, day = 6.0)
        val stretches = Estimator.dischargeStretches(hist, hist.last().epochMs + h)
        val flat = Estimator.averageRate(stretches)!!
        val prof = Estimator.hourlyProfile(stretches, ZoneOffset.UTC, flat, 1.0)
        // 5 h of data per hour plus 1 pseudo-hour at the all-day average (~4.6 %/h).
        assertThat(prof[3]).isWithin(0.1).of((5 * 1.0 + flat) / 6)
        assertThat(prof[14]).isWithin(0.3).of((5 * 6.0 + flat) / 6)
        // Hour 23 has no data (charging): falls back towards the all-day average via the smoothing and prior.
        assertThat(prof[23]).isGreaterThan(1.0)
    }

    @Test fun eveningForecastExpectsTheCheapNight() {
        // Five past days of slow nights, now 22:00 UTC on day 6 at 40%, unplugged since midnight.
        val hist = dayNightHistory(5, night = 1.0, day = 6.0)
        val midnight6 = t0 - Math.floorMod(t0, 24 * h) + 5 * 24 * h
        val now = Sample(midnight6 + 22 * h, 40, false)
        val profiled = Estimator.estimate(hist, now, p = Params.PHONE, zone = ZoneOffset.UTC)
        val flat = Estimator.estimate(hist, now, p = Params.PHONE.copy(useProfile = false), zone = ZoneOffset.UTC)
        assertThat(profiled.basis).isEqualTo(Estimate.Basis.HISTORY)
        // 2 h of day (12 pts) then 8 h of night (8 pts) then day: 40 pts last about 13 h, not 40 / ~4.4 = 9 h.
        assertThat(profiled.minutesLeft!!.toDouble()).isWithin(90.0).of(13 * 60.0)
        assertThat(profiled.minutesLeft!!).isGreaterThan(flat.minutesLeft!! + 120)
    }

    @Test fun projectionWalksHourlyRates() {
        val rates = List(24) { if (it < 8) 1.0 else 6.0 }
        // Start at 06:30 UTC: 1.5 h at 1 %/h, then 6 %/h.
        val start = t0 - Math.floorMod(t0, 24 * h) + 6 * h + 30 * 60_000L
        val pr = Projection(start, 0, rates)
        assertThat(pr.hoursToDrop(1.0)).isWithin(1e-9).of(1.0)
        assertThat(pr.hoursToDrop(7.5)).isWithin(1e-9).of(2.5)
        assertThat(pr.rateNow()).isWithin(1e-9).of(1.0)
        // Recent weight fades with lead time.
        val faded = Projection(start, 0, List(24) { 2.0 }, recentRate = 10.0, recentWeight = 1.0, recentHorizonH = 4.0)
        assertThat(faded.rateNow()).isWithin(1e-9).of(10.0)
        assertThat(faded.rateAt(4.0, 0)).isWithin(1e-9).of(2.0 + 8.0 / Math.E)
    }

    @Test fun chargingUsesSystemEstimate() {
        val e = Estimator.estimate(emptyList(), Sample(t0, 40, true), systemChargeMinutes = 55)
        assertThat(e.charging).isTrue()
        assertThat(e.minutesLeft).isEqualTo(55)
        assertThat(Format.headline(e)).isEqualTo("full in 55m")
    }

    @Test fun chargingTrendWhenNoSystemEstimate() {
        val s = (0..12).map { Sample(t0 + it * 5 * 60_000L, 40 + it, true) } // 12%/h... 1% per 5 min
        val e = Estimator.estimate(s.dropLast(1), s.last())
        assertThat(e.basis).isEqualTo(Estimate.Basis.CHARGING_TREND)
        // 48 left at 12%/h = 4h
        assertThat(e.minutesLeft!!.toDouble()).isWithin(20.0).of(240.0)
    }

    @Test fun longGapSplitsStretch() {
        val a = listOf(Sample(t0, 80, false), Sample(t0 + h, 77, false))
        val b = listOf(Sample(t0 + 10 * h, 70, false))
        assertThat(Estimator.dischargeStretches(a + b, t0 + 10 * h)).hasSize(2)
    }

    @Test fun flatStretchDoesNotDivideByZero() {
        val s = (0..24).map { Sample(t0 + it * 5 * 60_000L, 80, false) }
        val e = Estimator.estimate(s.dropLast(1), s.last())
        assertThat(e.minutesLeft).isNotNull()
        assertThat(e.percentPerHour!!).isAtLeast(Estimator.MIN_RATE)
    }
}

class FormatTest {
    @Test fun compact() {
        assertThat(Format.compact(18 * 60 + 40)).isEqualTo("18h")
        assertThat(Format.compact(10 * 60)).isEqualTo("10h")
        assertThat(Format.compact(4 * 60 + 33)).isEqualTo("4.5h")
        assertThat(Format.compact(3 * 60)).isEqualTo("3h")
        assertThat(Format.compact(60)).isEqualTo("1h")
        assertThat(Format.compact(59)).isEqualTo("59m")
        assertThat(Format.compact(0)).isEqualTo("0m")
        assertThat(Format.compact(null)).isEqualTo("--")
    }

    @Test fun long() {
        assertThat(Format.long(18 * 60 + 5)).isEqualTo("18h 5m")
        assertThat(Format.long(45)).isEqualTo("45m")
    }
}
