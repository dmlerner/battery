package com.batteryleft.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File
import java.time.ZoneId

class ReplayTest {
    private val h = 3_600_000L
    private val t0 = 1_700_000_000_000L

    private fun drain(startMs: Long, start: Double, rate: Double, hours: Double): List<Sample> =
        (0..(hours * 12).toInt()).map { i -> Sample(startMs + i * 5 * 60_000L, (start - rate * i / 12.0).toInt(), false) }

    @Test fun steadyDrainIsPredictedClosely() {
        val day1 = drain(t0, 100.0, 4.0, 20.0)
        val charge = listOf(Sample(t0 + 21 * h, 60, true), Sample(t0 + 23 * h, 100, true))
        val day2 = drain(t0 + 24 * h, 100.0, 4.0, 20.0)
        val pts = Replay.replay(day1 + charge + day2, Params.PHONE).filter { it.epochMs >= t0 + 24 * h }
        val stats = Replay.stats(pts.mapNotNull { it.timeLeftErr })!!
        assertThat(stats.medianAbs).isLessThan(0.1)
        assertThat(Replay.stats(pts.mapNotNull { it.horizonErr })!!.medianAbs).isLessThan(0.1)
    }

    @Test fun tooLittleRestOfStretchIsNotScored() {
        val s = drain(t0, 50.0, 4.0, 0.5) // 30 min, 2 points: nothing to compare against
        assertThat(Replay.replay(s, Params.WATCH).mapNotNull { it.timeLeftErr }).isEmpty()
    }

    @Test fun parsesCsvAndSkipsJunk() {
        val s = Replay.parseCsv(listOf("2,50,0", "garbage", "1,51,1", ""))
        assertThat(s).containsExactly(Sample(1, 51, true), Sample(2, 50, false)).inOrder()
    }

    @Test fun phoneDefaultIsItsMeasuredDrain() {
        assertThat(Params.PHONE.defaultRate).isWithin(0.5).of(4.0)
        assertThat(Params.WATCH.defaultRate).isWithin(0.01).of(7.1)
    }

    /** Regression guard on Alex's real Pixel 8 readings (docs/accuracy.md): 27% flat, 24.5% with the profile. */
    @Test fun realPhoneHistoryStaysAsGoodAsMeasured() {
        val f = File("../data/phone-samples-2026-11-18.csv")
        if (!f.exists()) return
        val samples = Replay.parseCsv(f.readLines())
        val (timeLeft, next10) = Replay.medianAbsBoth(samples, Params.PHONE, ZoneId.of("America/Los_Angeles"))
        assertThat(timeLeft).isLessThan(0.26)
        assertThat(next10).isLessThan(0.25)
    }

    /** Regression guard on Alex's real Pixel Watch 5 readings (docs/accuracy.md): 38% time left, 34% next 10 points. */
    @Test fun realWatchHistoryStaysAsGoodAsMeasured() {
        val f = File("../data/watch-samples-2026-11-18.csv")
        if (!f.exists()) return
        val samples = Replay.parseCsv(f.readLines())
        val (timeLeft, next10) = Replay.medianAbsBoth(samples, Params.WATCH, ZoneId.of("America/Los_Angeles"))
        assertThat(timeLeft).isLessThan(0.42)
        assertThat(next10).isLessThan(0.38)
    }
}
