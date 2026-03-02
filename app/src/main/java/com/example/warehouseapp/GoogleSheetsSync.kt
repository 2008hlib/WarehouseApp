package com.example.warehouseapp

import android.os.Handler
import android.os.Looper
import java.net.URL
import kotlin.concurrent.thread

object GoogleSheetsSync {

    private const val CSV_URL =
        "https://docs.google.com/spreadsheets/d/1MdsRHk2sGKtSHkpNOwGxkuNBoSntvO666brkXHS5gFo/export?format=csv"
    private const val POLL_INTERVAL_MS = 30_000L

    private val mainHandler = Handler(Looper.getMainLooper())

    private val _articleToCell = mutableMapOf<String, String>()
    val articleToCell: Map<String, String> get() = _articleToCell

    private val updateListeners = mutableListOf<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        if (!updateListeners.contains(listener)) updateListeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        updateListeners.remove(listener)
    }

    fun getCellForArticle(article: String): String? = _articleToCell[article]

    // Разовая загрузка без планировщика
    fun fetchOnce(onComplete: (() -> Unit)? = null) {
        thread {
            val newMap = fetchAndParse()
            mainHandler.post {
                if (newMap != null) {
                    _articleToCell.clear()
                    _articleToCell.putAll(newMap)
                    updateListeners.forEach { it() }
                }
                onComplete?.invoke()
            }
        }
    }

    // Запустить периодическое обновление
    fun startPolling() {
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.post(pollRunnable)
    }

    fun stopPolling() {
        mainHandler.removeCallbacks(pollRunnable)
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            thread {
                val newMap = fetchAndParse()
                mainHandler.post {
                    if (newMap != null) {
                        _articleToCell.clear()
                        _articleToCell.putAll(newMap)
                        updateListeners.forEach { it() }
                    }
                    mainHandler.postDelayed(this, POLL_INTERVAL_MS)
                }
            }
        }
    }

    private fun fetchAndParse(): Map<String, String>? {
        return try {
            val csv = URL(CSV_URL).readText()
            val map = mutableMapOf<String, String>()
            for (line in csv.lines()) {
                val cols = line.split(",")
                val cell = cols.getOrNull(0)?.trim() ?: continue
                val article = cols.getOrNull(1)?.trim() ?: continue
                if (cell.isNotEmpty() && article.isNotEmpty()) {
                    map[article] = cell
                }
            }
            map
        } catch (_: Exception) {
            null
        }
    }
}
