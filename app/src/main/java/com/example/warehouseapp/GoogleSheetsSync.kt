package com.example.warehouseapp

// Google Sheets більше не використовується.
// Всі дані читаються з Firebase.
// Цей об'єкт залишений як заглушка щоб не ламати виклики в інших файлах.

object GoogleSheetsSync {

    fun addListener(listener: () -> Unit) {}
    fun removeListener(listener: () -> Unit) {}
    fun getCellForArticle(article: String): String? = null
    fun startPolling() {}
    fun stopPolling() {}
    fun fetchOnce(onComplete: (() -> Unit)? = null) { onComplete?.invoke() }
}