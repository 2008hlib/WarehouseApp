package com.example.warehouseapp

import android.content.Context

/**
 * Список прийому: позиції з лічильниками та таблиця «штрихкод → артикул» із завантаженого файлу.
 * Переживає перемикання вкладок і перезапуск додатка, поки користувач не натисне «очистити».
 */
object ReceivingStore {

    private const val PREFS_NAME = "WarehouseAppPrefs"
    private const val KEY = "receiving_data_v2"

    class Item(val article: String, var expected: Int, var scanned: Int = 0, var comment: String = "")

    val items = mutableListOf<Item>()

    /** Штрихкод (нормалізований) → артикул позиції зі списку. Будується з файлу прийому. */
    val barcodes = HashMap<String, String>()

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        for (line in saved.split('\n')) {
            val p = line.split('\t')
            when (p[0]) {
                "I" -> if (p.size >= 4) items.add(Item(p[1], p[2].toIntOrNull() ?: 0, p[3].toIntOrNull() ?: 0, p.getOrElse(4) { "" }))
                "B" -> if (p.size >= 3) barcodes[p[1]] = p[2]
            }
        }
    }

    fun save(context: Context) {
        val sb = StringBuilder()
        for (i in items) sb.append("I\t").append(i.article).append('\t').append(i.expected).append('\t').append(i.scanned).append('\t')
            .append(i.comment.replace('\t', ' ').replace('\n', ' ')).append('\n')
        for ((barcode, article) in barcodes) sb.append("B\t").append(barcode).append('\t').append(article).append('\n')
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY, sb.toString()).apply()
    }

    fun clear(context: Context) {
        items.clear()
        barcodes.clear()
        save(context)
    }

    /** Артикул за штрихкодом з файлу прийому (з урахуванням ведучого нуля). */
    fun articleForBarcode(normalized: String): String? =
        barcodes[normalized] ?: barcodes["0$normalized"]
            ?: (if (normalized.startsWith("0")) barcodes[normalized.substring(1)] else null)
}
