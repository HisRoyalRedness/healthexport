package nz.home.healthexport

import android.content.Context
import nz.home.healthexport.core.CsvTable
import nz.home.healthexport.core.ExportFiles
import nz.home.healthexport.core.RowBuilder
import nz.home.healthexport.core.appendLog
import nz.home.healthexport.core.mergeWindow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class Trigger(val label: String) { SCHEDULED("scheduled"), MANUAL("manual"), FULL("full") }

/** One export run: read Health Connect, merge into the Drive files, log the result. */
class Exporter(private val context: Context) {

    companion object {
        const val FOLDER_NAME = "HealthExport data"
        const val WINDOW_DAYS = 7L
        val FULL_START: LocalDate = LocalDate.of(2026, 11, 1)
        private const val CSV = "text/csv"
    }

    private val prefs = Prefs(context)
    private val zone = ZoneId.systemDefault()

    suspend fun run(trigger: Trigger): String {
        val now = Instant.now()
        val today = LocalDate.now(zone)
        val windowStart = if (trigger == Trigger.FULL) FULL_START else today.minusDays(WINDOW_DAYS - 1)

        val reader = HealthReader(context, zone)
        val granted = reader.grantedPermissions()
        val missing = HealthReader.DATA_PERMISSIONS - granted
        if (missing.isNotEmpty()) {
            throw IllegalStateException("Health Connect permissions missing: open HealthExport and tap Grant.")
        }

        // Read everything first, so a Health Connect failure doesn't leave Drive half-updated.
        val from = windowStart.atStartOfDay(zone).toInstant()
        val sleepFrom = from.minusSeconds(24 * 3600) // nights that ended in the window started the day before
        val rb = RowBuilder(zone)
        val daily = reader.daily(windowStart, today.plusDays(1))
        val sleep = reader.sleep(sleepFrom, now)
        val weights = reader.weights(from, now)
        val bp = reader.bloodPressure(from, now)
        val tables = linkedMapOf(
            ExportFiles.SUMMARY to rb.summaryRows(daily, weights, bp, sleep),
            ExportFiles.STEPS to rb.stepsRows(daily),
            ExportFiles.HR_DAILY to rb.hrDailyRows(daily),
            ExportFiles.HR_HOURLY to rb.hrHourlyRows(reader.hourlyHeartRate(windowStart, now)),
            ExportFiles.WEIGHT to rb.weightRows(weights),
            ExportFiles.BP to rb.bpRows(bp),
            ExportFiles.SLEEP to rb.sleepRows(sleep),
            ExportFiles.EXERCISE to rb.exerciseRows(reader.exercise(from, now)),
            ExportFiles.SPO2 to rb.spo2Rows(reader.spo2(sleepFrom, now), sleep),
        )

        val drive = DriveClient(Auth.tokenForBackground(context))
        val folder = ensureFolder(drive)
        var rowsWritten = 0
        for ((spec, fresh) in tables) {
            val (name, header) = spec
            val existingId = ensureFileId(drive, folder, name)
            val existing = existingId?.let { drive.download(it) }?.let { CsvTable.parse(it) }
            val merged = mergeWindow(
                existing = if (trigger == Trigger.FULL) null else existing,
                header = header,
                fresh = fresh,
                windowStart = windowStart,
            )
            rowsWritten += merged.rows.count { !java.time.LocalDate.parse(it[header.indexOf("date")]).isBefore(windowStart) }
            write(drive, folder, name, existingId, CSV, merged.format())
        }
        writeReadme(drive, folder)

        val message = "$rowsWritten rows from $windowStart"
        log(drive, folder, now, trigger, "ok", windowStart, rowsWritten, message)
        return message
    }

    /** Best effort: records a failed run in export_log.csv. */
    suspend fun logFailure(trigger: Trigger, error: Throwable) {
        runCatching {
            val drive = DriveClient(Auth.tokenForBackground(context))
            val folder = ensureFolder(drive)
            log(drive, folder, Instant.now(), trigger, "failed", null, 0, error.message ?: error.toString())
        }
    }

    private suspend fun log(
        drive: DriveClient, folder: String, at: Instant, trigger: Trigger,
        result: String, windowStart: LocalDate?, rows: Int, message: String,
    ) {
        val (name, header) = ExportFiles.LOG
        val id = ensureFileId(drive, folder, name)
        val existing = id?.let { drive.download(it) }?.let { CsvTable.parse(it) }
        val row = listOf(
            RowBuilder(zone).timestamp(at), trigger.label, result,
            windowStart?.toString() ?: "", rows.toString(), message.replace('\n', ' ').take(300),
        )
        write(drive, folder, name, id, CSV, appendLog(existing, header, row).format())
    }

    private suspend fun ensureFolder(drive: DriveClient): String {
        prefs.folderId?.let { if (drive.exists(it)) return it }
        val id = drive.find(FOLDER_NAME, parentId = null, folder = true) ?: drive.createFolder(FOLDER_NAME)
        prefs.folderId = id
        return id
    }

    /** The file's Drive ID: the stored one if still valid, else found by name in the folder, else null. */
    private suspend fun ensureFileId(drive: DriveClient, folder: String, name: String): String? {
        prefs.fileId(name)?.let { if (drive.exists(it)) return it }
        val found = drive.find(name, folder)
        prefs.setFileId(name, found)
        return found
    }

    private suspend fun write(drive: DriveClient, folder: String, name: String, id: String?, mime: String, content: String) {
        if (id != null) {
            drive.update(id, mime, content)
        } else {
            prefs.setFileId(name, drive.create(name, folder, mime, content))
        }
    }

    private suspend fun writeReadme(drive: DriveClient, folder: String) {
        val name = "README.md"
        val id = ensureFileId(drive, folder, name)
        val text = context.assets.open("export-readme.md").bufferedReader().use { it.readText() }
        write(drive, folder, name, id, "text/markdown", text)
    }
}
