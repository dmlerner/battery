# Watch drain re-check: Live Mandelbrot 2.3 foreground service (2026-12-21)

**Change measured:** Live Mandelbrot 2.3 (`com.denseface.mandel`, `devtools/wear/dense-face` commit `90a3620`) installed on the watch **2026-12-14 11:32 PT**. Added `KeepRunningService` (silent foreground service) + device-idle allowlist so Android no longer freezes the process, restoring the sit-still step counter and live Mandelbrot rendering.

**Method:** Same Influx-only method as [drain-remeasure-2026-11-23.md](drain-remeasure-2026-11-23.md). Pulled 6,581 per-minute watch rows (`battery`, `charging`, `offbody`, `seconds`, `mode`) from bucket `noise` (`device=="watch"`) for **2026-12-07 00:00 PT to 2026-12-21 00:05 PT** (3,700 rows before, 2,881 after). Split into unplugged stretches (gap <= 30 min, no battery jump >= 2%) and clock-hour buckets (>= 30 min unplugged).

## Verdict

**No fix needed.** Unplugged battery drain did not increase after installing Live Mandelbrot 2.3.

- **Raw unplugged drain** fell from **3.68 %/h** to **2.70 %/h** (**-0.98 %/h**), and **hour-of-day matched** drain fell by **-1.09 %/h** (unweighted mean across all 24 matched hours; median **-0.44 %/h**).
- The raw drop is mostly because the baseline week had 16 high-drain outlier/storm hours (> 10 %/h, several while off-body on 12/7 to 12/12), whereas the after week had only 1 (12/16 10:00 at 14.2 %/h).
- **Trimmed (0 to 10 %/h, storm hours dropped):** drain is effectively flat at **2.53 %/h** before vs **2.60 %/h** after (**+0.07 %/h**; medians identical at **2.03 %/h**). After-week mic share was slightly higher (0.076 vs 0.058), which alone explains ~0.2 %/h.
- Every slice is well below the **+0.5 %/h** threshold for filing a fix.

## Comparison

| Slice | Before (12/7 to 12/14 11:32) | After (12/14 11:32 to 12/21) | Delta (After - Before) |
|---|---|---|---|
| All unplugged (weighted %/h) | 3.68 (150.9 h, n=164) | **2.70** (105.8 h, n=112) | **-0.98 %/h** |
| All unplugged (stretch totals) | 3.79 (162.9 h) | **2.70** (114.2 h) | **-1.09 %/h** |
| Hour-of-day matched (24/24 h) | — | — | **-1.09 %/h** mean (-0.44 med) |
| All unplugged, trimmed (0–10 %/h) | 2.53 (137.0 h, med 2.03) | **2.60** (104.9 h, med 2.03) | **+0.07 %/h** |
| On-wrist daytime (07:00–23:00) | 4.88 (68.4 h, med 3.27) | **3.38** (54.2 h, med 3.05) | **-1.51 %/h** |
| On-wrist daytime, trimmed | 3.46 (60.9 h, med 3.05) | **3.19** (53.3 h, med 3.05) | **-0.27 %/h** |
| On-wrist night (23:00–07:00) | 1.65 (59.4 h, med 1.09) | **1.80** (30.0 h, med 2.03) | **+0.15 %/h** |
| Off-body (>= 80% off) | 6.07 (11.4 h, med 2.11) | **1.90** (16.8 h, med 2.14) | **-4.17 %/h** |
| Mic share (all unplugged) | 0.059 | 0.076 | +0.017 |

## Daily breakdown

| Date | Rows | Unplugged h | Drain % | %/h | Mic share | Off-body % | Charging % |
|---|---:|---:|---:|---:|---:|---:|---:|
| 2026-12-07 | 403 | 18.0 | 115 | 6.38 | 0.041 | 22.8% | 11.7% |
| 2026-12-08 | 464 | 19.2 | 87 | 4.53 | 0.050 | 21.1% | 7.8% |
| 2026-12-09 | 563 | 20.3 | 69 | 3.40 | 0.083 | 5.5% | 4.6% |
| 2026-12-10 | 503 | 20.8 | 78 | 3.75 | 0.053 | 18.9% | 1.4% |
| 2026-12-11 | 523 | 21.6 | 60 | 2.77 | 0.054 | 16.3% | 2.3% |
| 2026-12-12 | 541 | 19.6 | 87 | 4.44 | 0.094 | 9.1% | 4.8% |
| 2026-12-13 | 488 | 21.3 | 41 | 1.93 | 0.045 | 8.2% | 3.1% |
| 2026-12-14 | 424 | 18.2 | 56 | 3.07 | 0.053 | 12.3% | 6.6% |
| 2026-12-15 | 521 | 19.9 | 58 | 2.92 | 0.072 | 6.5% | 6.0% |
| 2026-12-16 | 566 | 21.9 | 54 | 2.47 | 0.066 | 9.5% | 2.8% |
| 2026-12-17 | 474 | 20.5 | 46 | 2.24 | 0.045 | 27.6% | 6.3% |
| 2026-12-18 | 343 | 14.0 | 30 | 2.14 | 0.034 | 88.0% | 0.0% |
| 2026-12-19 | 510 | 11.7 | 39 | 3.34 | 0.234 | 2.4% | 1.2% |
| 2026-12-20 | 258 | 9.7 | 22 | 2.27 | 0.050 | 1.2% | 1.2% |

Notes:
- 2026-12-18 was 88% off-body; 12/19–12/20 had fewer unplugged hours due to gaps/charging, but all 24 clock hours still had 3–6 samples in the after period.
- Because `KeepRunningService` + live Mandelbrot rendering added negligible drain (~0.07 %/h trimmed overall, +0.15 %/h at night), no follow-up fix is filed.
