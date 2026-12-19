package com.example.warehouseapp

import android.content.Context

/**
 * Список продажів, відмітки та позиція в режимі карток.
 * Живе в пам'яті (переживає перемикання вкладок) і зберігається на диск (переживає перезапуск),
 * поки користувач не натисне «очистити».
 */
object SalesStore {

    private const val PREFS_NAME = "WarehouseAppPrefs"
    private const val KEY_DATA = "sales_data_v1"
    private const val KEY_STATE = "sales_state_v1"

    class Sale(val article: String, val size: String, val cellId: String, val count: Int) {
        var checked = false
    }

    val sales = mutableListOf<Sale>()

    /** Позиція в списку унікальних артикулів (режим карток). */
    var cardIndex = 0

    /** Напрямок «Знайдено»: +1 — від початку списку, -1 — від кінця. */
    var direction = 1

    var cardMode = false

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        for (line in (prefs.getString(KEY_DATA, "") ?: "").split('\n')) {
            val p = line.split('\t')
            if (p.size < 5) continue
            sales.add(Sale(p[0], p[1], p[2], p[3].toIntOrNull() ?: 1).also { it.checked = p[4] == "1" })
        }

        val state = (prefs.getString(KEY_STATE, "") ?: "").split('\t')
        if (state.size >= 3) {
            cardIndex = state[0].toIntOrNull() ?: 0
            direction = if (state[1] == "-1") -1 else 1
            cardMode = state[2] == "1" && sales.isNotEmpty()
        }
    }

    fun save(context: Context) {
        val sb = StringBuilder()
        for (s in sales) {
            sb.append(s.article).append('\t').append(s.size).append('\t').append(s.cellId).append('\t')
                .append(s.count).append('\t').append(if (s.checked) '1' else '0').append('\n')
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_DATA, sb.toString())
            .putString(KEY_STATE, "$cardIndex\t$direction\t${if (cardMode) 1 else 0}")
            .apply()
    }

    fun clear(context: Context) {
        sales.clear()
        cardIndex = 0
        direction = 1
        cardMode = false
        save(context)
    }
}
