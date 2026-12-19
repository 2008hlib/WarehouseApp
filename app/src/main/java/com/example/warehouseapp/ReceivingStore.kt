package com.example.warehouseapp

import android.content.Context

/**
 * Список прийому з лічильниками. Переживає перемикання вкладок і перезапуск додатка,
 * поки користувач не натисне «очистити».
 */
object ReceivingStore {

    private const val PREFS_NAME = "WarehouseAppPrefs"
    private const val KEY = "receiving_data_v1"

    class Item(val article: String, var expected: Int, var scanned: Int = 0)

    val items = mutableListOf<Item>()

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        for (line in saved.split('\n')) {
            val p = line.split('\t')
            if (p.size < 3) continue
            items.add(Item(p[0], p[1].toIntOrNull() ?: 0, p[2].toIntOrNull() ?: 0))
        }
    }

    fun save(context: Context) {
        val sb = StringBuilder()
        for (i in items) sb.append(i.article).append('\t').append(i.expected).append('\t').append(i.scanned).append('\n')
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY, sb.toString()).apply()
    }
}
