package com.example.warehouseapp

import android.content.Context

/**
 * Список підсорту у SharedPreferences. Формат рядка: article|size|qty|cell|comment|done(0/1).
 * Раніше цей код був скопійований у SizeGridFragment і SubsortActivity.
 */
object SubsortStore {

    private const val PREFS_NAME = "WarehouseAppPrefs"
    private const val KEY = "subsort_data_v3"

    data class Item(
        val article: String,
        val size: String,
        val quantity: Int,
        val cell: String,
        val comment: String = "",
        val isDone: Boolean = false
    )

    fun load(context: Context): MutableList<Item> {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        val items = ArrayList<Item>()
        for (line in saved.split('\n')) {
            if (line.isEmpty()) continue
            val p = line.split('|')
            if (p.size < 3) continue
            items.add(
                Item(
                    article = p[0],
                    size = p[1],
                    quantity = p[2].toIntOrNull() ?: 1,
                    cell = p.getOrElse(3) { "" },
                    comment = p.getOrElse(4) { "" },
                    isDone = p.getOrElse(5) { "0" } == "1"
                )
            )
        }
        return items
    }

    fun save(context: Context, items: List<Item>) {
        val sb = StringBuilder()
        for (item in items) {
            val comment = item.comment.replace("|", "").replace("\n", " ")
            sb.append(item.article).append('|').append(item.size).append('|').append(item.quantity).append('|')
                .append(item.cell).append('|').append(comment).append('|')
                .append(if (item.isDone) '1' else '0').append('\n')
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY, sb.toString()).apply()
    }

    /** Додає одну одиницю позиції (або збільшує кількість існуючої). Повертає нову кількість. */
    fun add(context: Context, article: String, size: String, cell: String): Int {
        val items = load(context)
        val index = items.indexOfFirst { it.article == article && it.size == size }
        val quantity: Int
        if (index >= 0) {
            val old = items[index]
            quantity = old.quantity + 1
            items[index] = old.copy(quantity = quantity, cell = old.cell.ifEmpty { cell })
        } else {
            quantity = 1
            items.add(Item(article, size, 1, cell))
        }
        save(context, items)
        return quantity
    }
}
