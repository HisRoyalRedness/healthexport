# HealthExport data

Written by the HealthExport app from Health Connect on Keith's phone. Each file is rewritten in place every day: the last 7 days are re-read and replaced, older rows are kept. Don't edit these files by hand; the next export may overwrite the change.

- Dates are local days (midnight to midnight). Timestamps are ISO 8601 with the UTC offset.
- `source` is the Android package of the app that wrote the data: `com.sec.android.app.shealth` is Samsung Health, `jp.co.omron.healthcare.omron_connect` is OMRON connect.

| File | One row per | Notes |
|---|---|---|
| `daily_summary.csv` | day | The day's figures for logging. Weight: the first weigh-in. BP: the first group of readings (the first reading plus any within 30 minutes of it), averaged and rounded to whole mmHg, with the count and times; a single reading has a count of 1. Steps: Samsung Health total. Sleep: the longest sleep ending that day (naps left out). Later readings are only in their own files. |
| `steps_daily.csv` | day | Samsung Health only (Google Fit counts ~30% higher and is excluded). |
| `heart_rate_daily.csv` | day | Samsung Health. `resting_bpm` is blank if Samsung Health didn't record a resting rate. |
| `heart_rate_hourly.csv` | clock hour with readings | Average, min and max bpm and the number of samples in that hour. |
| `weight.csv` | reading | Every weigh-in, kg. |
| `blood_pressure.csv` | reading | Every reading, mmHg. Not averaged here: a morning pair appears as two rows (see `daily_summary.csv` for the average). The same reading written by two apps is kept once (OMRON's copy). |
| `sleep.csv` | sleep session | Dated by the day it ended. Minutes asleep, awake, and in light, deep and REM sleep when recorded. Naps appear as extra rows. |
| `exercise.csv` | session | All apps. Distance, active calories and heart rate come from the session's own app. |
| `spo2_daily.csv` | day | Blood oxygen from the watch. **Trend use only**: wrist readings are typically within 2-4 points of a fingertip oximeter and are not for clinical decisions. Overnight figures use readings during the sleep that ended that day. |
| `export_log.csv` | export run | When each export ran, how it was started, and whether it worked. |
