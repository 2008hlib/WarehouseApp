package com.example.warehouseapp

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.WorkbookFactory
import java.math.BigDecimal

/** Читання Excel-файлів. Усі методи блокуючі — викликати лише з фонового потоку. */
object Excel {

    val MIME_TYPES = arrayOf(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-excel"
    )

    /**
     * Повертає рядки першого аркуша без заголовка (рядок 0).
     * Кожна комірка — обрізаний текст; табуляції й переноси замінено пробілами.
     */
    fun readRows(context: Context, uri: Uri): List<List<String>> {
        val rows = ArrayList<List<String>>()
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Не вдалося відкрити файл")
        input.use { stream ->
            WorkbookFactory.create(stream).use { workbook ->
                val sheet = workbook.getSheetAt(0)
                // lastRowNum, а не physicalNumberOfRows: порожні рядки всередині не обрізають таблицю
                for (i in 1..sheet.lastRowNum) {
                    val row = sheet.getRow(i) ?: continue
                    val cellCount = row.lastCellNum.toInt()
                    val cells = ArrayList<String>(if (cellCount > 0) cellCount else 0)
                    for (c in 0 until cellCount) {
                        val text = cellText(row.getCell(c))
                        cells.add(text.trim().replace('\t', ' ').replace('\n', ' ').replace('\r', ' '))
                    }
                    rows.add(cells)
                }
            }
        }
        return rows
    }

    /**
     * Текст комірки. На відміну від Cell.toString(), коректно читає формули (береться останнє
     * обчислене значення) і не перетворює довгі числа, як-от штрихкоди, на "4.82E12".
     */
    private fun cellText(cell: Cell?): String {
        if (cell == null) return ""
        var type = cell.cellType
        if (type == CellType.FORMULA) type = cell.cachedFormulaResultType
        return when (type) {
            CellType.NUMERIC -> {
                val v = cell.numericCellValue
                if (v == Math.floor(v) && Math.abs(v) >= 1e7 && Math.abs(v) < 1e15) {
                    BigDecimal(v).toPlainString() + ".0"
                } else if (cell.cellType == CellType.FORMULA) {
                    if (v == Math.floor(v)) v.toLong().toString() + ".0" else v.toString()
                } else cell.toString()
            }
            CellType.STRING -> cell.stringCellValue
            CellType.BOOLEAN -> cell.booleanCellValue.toString()
            else -> if (cell.cellType == CellType.FORMULA) "" else cell.toString()
        }
    }

    fun fileName(context: Context, uri: Uri): String {
        var name = "невідомий файл"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) name = cursor.getString(index)
            }
        }
        return name
    }
}

fun List<String>.at(index: Int): String = getOrElse(index) { "" }

private val LEADING_NUMBER = Regex("^\\d+(\\.\\d+)?")

/** "5", "5.0", "5,0", "5 шт" → 5; все інше → 0. */
fun String.toQuantity(): Int {
    val t = trim().replace(',', '.').replace(" ", "").replace("\u00A0", "")
    t.toDoubleOrNull()?.let { return it.toInt() }
    return LEADING_NUMBER.find(t)?.value?.toDoubleOrNull()?.toInt() ?: 0
}
