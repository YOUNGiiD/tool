package com.youngiid.quizlens.data.excel

import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * RFC-4180 streaming CSV parser handling UTF-8 BOM, quoted fields, escaped quotes,
 * and embedded newlines.
 */
object CsvParser {

    fun preview(file: File, maxRows: Int = 8): SheetPreview {
        val rows = mutableListOf<List<String>>()
        var maxCols = 0
        stream(file, maxRows = maxRows) { _, cells ->
            val rowMax = (cells.keys.maxOrNull() ?: -1) + 1
            if (rowMax > maxCols) maxCols = rowMax
            rows.add(List(rowMax) { cells[it].orEmpty() })
        }
        val padded = rows.map { row ->
            if (row.size == maxCols) row else row + List(maxCols - row.size) { "" }
        }
        return SheetPreview(
            sheet = SheetInfo(0, file.nameWithoutExtension, file.name),
            rows = padded,
            maxColumns = maxCols
        )
    }

    fun stream(
        file: File,
        maxRows: Int = Int.MAX_VALUE,
        onRow: (rowIndex1Based: Int, cells: Map<Int, String>) -> Unit
    ) {
        BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { reader ->
            val field = StringBuilder()
            val row = mutableListOf<String>()
            var inQuotes = false
            var rowIndex = 0
            var firstChar = true

            fun emitRow() {
                if (row.any { it.isNotBlank() }) {
                    rowIndex++
                    val map = HashMap<Int, String>(row.size)
                    for (i in row.indices) {
                        val v = row[i].trim()
                        if (v.isNotEmpty()) map[i] = v
                    }
                    onRow(rowIndex, map)
                }
                row.clear()
            }

            while (rowIndex < maxRows) {
                val chInt = reader.read()
                if (chInt == -1) {
                    if (field.isNotEmpty() || row.isNotEmpty()) {
                        row.add(field.toString())
                        field.setLength(0)
                        emitRow()
                    }
                    break
                }
                val ch = chInt.toChar()
                if (firstChar) {
                    firstChar = false
                    if (ch == '\uFEFF') continue
                }

                if (inQuotes) {
                    if (ch == '"') {
                        reader.mark(1)
                        val next = reader.read()
                        if (next == '"'.code) {
                            field.append('"')
                        } else {
                            inQuotes = false
                            if (next != -1) reader.reset()
                        }
                    } else {
                        field.append(ch)
                    }
                } else {
                    when (ch) {
                        '"' -> inQuotes = true
                        ',' -> {
                            row.add(field.toString())
                            field.setLength(0)
                        }
                        '\r' -> {
                            reader.mark(1)
                            val next = reader.read()
                            if (next != '\n'.code && next != -1) reader.reset()
                            row.add(field.toString())
                            field.setLength(0)
                            emitRow()
                        }
                        '\n' -> {
                            row.add(field.toString())
                            field.setLength(0)
                            emitRow()
                        }
                        else -> field.append(ch)
                    }
                }
            }
        }
    }
}
