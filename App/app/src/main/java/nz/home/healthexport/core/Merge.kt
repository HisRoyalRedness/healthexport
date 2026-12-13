package nz.home.healthexport.core

import java.time.LocalDate

/**
 * Rolling-window merge: keeps the existing rows dated before [windowStart], replaces everything
 * from [windowStart] on with [fresh], and sorts by date. Existing rows are re-mapped by column
 * name, so adding a column later doesn't lose history.
 */
fun mergeWindow(
    existing: CsvTable?,
    header: List<String>,
    fresh: List<List<String>>,
    windowStart: LocalDate,
): CsvTable {
    val dateCol = header.indexOf("date")
    require(dateCol >= 0) { "header has no date column" }

    val kept = existing?.let { old ->
        val oldDate = old.header.indexOf("date")
        old.rows
            .filter { row ->
                val d = row.getOrNull(oldDate)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                d != null && d.isBefore(windowStart)
            }
            .map { row -> header.map { col -> old.header.indexOf(col).let { i -> if (i >= 0) row.getOrElse(i) { "" } else "" } } }
    } ?: emptyList()

    val freshInWindow = fresh.filter { !LocalDate.parse(it[dateCol]).isBefore(windowStart) }
    val rows = (kept + freshInWindow).sortedWith(compareBy({ it[dateCol] }, { it.joinToString(",") }))
    return CsvTable(header, rows)
}

/** Appends a row to the log, keeping the newest [maxRows]. */
fun appendLog(existing: CsvTable?, header: List<String>, row: List<String>, maxRows: Int = 1000): CsvTable {
    val old = existing?.takeIf { it.header == header }?.rows ?: emptyList()
    return CsvTable(header, (old + listOf(row)).takeLast(maxRows))
}
