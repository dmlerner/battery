package com.batteryleft.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Text shown on the complication, tile, widget and app. */
object Format {
    /** "62%" */
    fun percent(level: Int): String = "$level%"

    /**
     * Compact time left, Alex's spec: hours, dropping to minutes under 1 hour.
     * >= 10 h: whole hours ("18h"). 1-10 h: one decimal ("4.5h"). < 1 h: minutes ("45m"). Always rounded down,
     * so the number never promises more than the estimate.
     */
    fun compact(minutes: Long?): String {
        if (minutes == null) return "--"
        val m = minutes.coerceAtLeast(0)
        return when {
            m >= 600 -> "${m / 60}h"
            m >= 60 -> {
                val tenths = m * 10 / 60
                if (tenths % 10 == 0L) "${tenths / 10}h" else "${tenths / 10}.${tenths % 10}h"
            }
            else -> "${m}m"
        }
    }

    /** Longer form for the tile and app: "18h 20m", "45m". */
    fun long(minutes: Long?): String {
        if (minutes == null) return "--"
        val m = minutes.coerceAtLeast(0)
        return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
    }

    /** "3:40 AM" / "03:40", the wall-clock time the estimate runs out (or charging finishes). */
    fun clockAt(nowMs: Long, minutes: Long?, zone: ZoneId, is24h: Boolean): String? {
        if (minutes == null) return null
        val t = Instant.ofEpochMilli(nowMs + minutes * 60_000).atZone(zone)
        val days = java.time.temporal.ChronoUnit.DAYS.between(Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate(), t.toLocalDate())
        val clock = t.format(DateTimeFormatter.ofPattern(if (is24h) "HH:mm" else "h:mm a"))
        return when (days) {
            0L -> clock
            1L -> "tmrw $clock"
            else -> t.format(DateTimeFormatter.ofPattern("EEE ")) + clock
        }
    }

    /** "3.4%/h" */
    fun rate(r: Double?): String = r?.let { String.format(java.util.Locale.US, "%.1f%%/h", it) } ?: "--"

    /** Main line for the surfaces: "18h left" / "full in 45m" / "Full". */
    fun headline(e: Estimate): String = when {
        e.charging && e.level >= 100 -> "Full"
        e.charging -> if (e.minutesLeft == null) "Charging" else "full in ${compact(e.minutesLeft)}"
        else -> "${compact(e.minutesLeft)} left"
    }
}
