package nz.home.healthexport.core

/** A CSV file: a header row and data rows, all as strings. */
data class CsvTable(val header: List<String>, val rows: List<List<String>>) {

    fun format(): String = buildString {
        appendLine(header.joinToString(",") { quote(it) })
        for (row in rows) appendLine(row.joinToString(",") { quote(it) })
    }

    companion object {
        fun quote(field: String): String =
            if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
                "\"" + field.replace("\"", "\"\"") + "\""
            } else {
                field
            }

        /** Parses RFC 4180-style CSV. Returns null for empty text. */
        fun parse(text: String): CsvTable? {
            val records = mutableListOf<List<String>>()
            var field = StringBuilder()
            var record = mutableListOf<String>()
            var inQuotes = false
            var i = 0
            val t = text.removePrefix("﻿")
            while (i < t.length) {
                val c = t[i]
                if (inQuotes) {
                    if (c == '"') {
                        if (i + 1 < t.length && t[i + 1] == '"') {
                            field.append('"'); i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        field.append(c)
                    }
                } else when (c) {
                    '"' -> inQuotes = true
                    ',' -> { record.add(field.toString()); field = StringBuilder() }
                    '\r' -> {}
                    '\n' -> {
                        record.add(field.toString()); field = StringBuilder()
                        records.add(record); record = mutableListOf()
                    }
                    else -> field.append(c)
                }
                i++
            }
            if (field.isNotEmpty() || record.isNotEmpty()) {
                record.add(field.toString())
                records.add(record)
            }
            val nonEmpty = records.filterNot { it.size == 1 && it[0].isEmpty() }
            if (nonEmpty.isEmpty()) return null
            return CsvTable(nonEmpty.first(), nonEmpty.drop(1))
        }
    }
}
