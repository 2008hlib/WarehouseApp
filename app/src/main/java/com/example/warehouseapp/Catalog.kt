package com.example.warehouseapp

import android.content.Context
import android.net.Uri
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Каталог товарів в оперативній пам'яті: штрихкод → артикул, розміри, ціни, назви.
 *
 * Джерела:
 *  - локальний Excel (зберігається у файлі catalog.tsv, читається один раз у фоні);
 *  - barcode_mapping з Firebase (завантажується один раз у фоні).
 *
 * Пошук штрихкоду — звичайний HashMap.get(), без мережі та без розбору JSON.
 * Стан змінюється лише в UI-потоці; будуються дані у фоновому потоці.
 */
object Catalog {

    private const val TAG = "Catalog"
    private const val FILE_NAME = "catalog.tsv"
    private const val LEGACY_PREFS = "SizeGridPrefs"

    data class SizeItem(val size: String, val quantity: Int)

    class Data(
        val barcodeToArticle: Map<String, String>,
        val articleToSizes: Map<String, List<SizeItem>>,
        val articleToPrices: Map<String, Pair<String, String>>,
        val articleToName: Map<String, String>,
        val barcodeToStock: Map<String, Int>,
        val fileName: String?
    ) {
        // Індекс для пошуку за частиною артикулу: рядки в нижньому регістрі рахуються один раз
        val articles: Array<String> = articleToSizes.keys.toTypedArray()
        val articlesLower: Array<String> = Array(articles.size) { articles[it].lowercase() }
        val articlesBaseLower: Array<String> = Array(articles.size) { Text.articleBase(articles[it]).lowercase() }

        companion object {
            val EMPTY = Data(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), null)
        }
    }

    @Volatile private var local: Data = Data.EMPTY
    @Volatile private var remote: Map<String, String> = emptyMap()

    private var localLoaded = false
    private var remoteLoaded = false
    private var localStarted = false
    private var remoteCode: String? = null
    private val waiters = mutableListOf<() -> Unit>()

    // Один потік: завантаження та імпорт виконуються строго по черзі
    private val worker = Executors.newSingleThreadExecutor()

    val fileName: String? get() = local.fileName

    // ── Запуск ─────────────────────────────────────────────────────────────

    fun init(context: Context) {
        val app = context.applicationContext
        if (!localStarted) {
            localStarted = true
            worker.execute {
                val data = try {
                    load(app)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to load catalog", e)
                    Data.EMPTY
                }
                Bg.ui {
                    local = data
                    localLoaded = true
                    flush()
                }
            }
        }
        val code = FirebaseManager.warehouseCode
        if (remoteCode != code) {
            remoteCode = code
            remote = emptyMap()
            remoteLoaded = false
            FirebaseManager.fetchBarcodeMapping(worker) { mapping ->
                Bg.ui {
                    if (remoteCode == code) {
                        remote = mapping ?: emptyMap()
                        remoteLoaded = true
                        flush()
                    }
                }
            }
        }
    }

    /** Викликає [callback] в UI-потоці, коли обидва джерела завантажено (або одразу, якщо вже так). */
    fun whenLoaded(callback: () -> Unit) {
        if (localLoaded && remoteLoaded) callback() else waiters.add(callback)
    }

    private fun flush() {
        if (!(localLoaded && remoteLoaded) || waiters.isEmpty()) return
        val pending = waiters.toList()
        waiters.clear()
        pending.forEach { it() }
    }

    // ── Пошук ──────────────────────────────────────────────────────────────

    /** Артикул за штрихкодом: локальний Excel, потім Firebase. Миттєво, без мережі. */
    fun article(rawBarcode: String): String? {
        val b = Text.barcode(rawBarcode)
        return find(local.barcodeToArticle, b) ?: find(remote, b)
    }

    /** Те саме, але якщо нічого не знайдено — чекає завершення завантаження і пробує ще раз. */
    fun resolveBarcode(rawBarcode: String, callback: (String?) -> Unit) {
        val hit = article(rawBarcode)
        if (hit != null || (localLoaded && remoteLoaded)) {
            callback(hit)
        } else {
            whenLoaded { callback(article(rawBarcode)) }
        }
    }

    private fun find(map: Map<String, String>, b: String): String? =
        map[b] ?: map["0$b"] ?: (if (b.startsWith("0")) map[b.substring(1)] else null)

    /** Точний артикул, артикул без суфікса кольору або перший, що містить запит. */
    fun findArticle(query: String): String? {
        val d = local
        if (d.articleToSizes.containsKey(query)) return query
        val base = Text.articleBase(query)
        if (base != query && d.articleToSizes.containsKey(base)) return base
        val q = base.lowercase()
        for (i in d.articles.indices) {
            if (d.articlesLower[i].contains(q) || d.articlesBaseLower[i].contains(q)) return d.articles[i]
        }
        return null
    }

    fun sizes(article: String): List<SizeItem> {
        val d = local
        val key = if (d.articleToSizes.containsKey(article)) article else findArticle(article)
        return key?.let { d.articleToSizes[it] } ?: emptyList()
    }

    fun price(article: String): Pair<String, String>? = local.articleToPrices[article]
    fun name(article: String): String? = local.articleToName[article]

    fun stock(rawBarcode: String): Int {
        val b = Text.barcode(rawBarcode)
        val m = local.barcodeToStock
        return m[b] ?: m["0$b"] ?: (if (b.startsWith("0")) m[b.substring(1)] else null) ?: 0
    }

    // ── Імпорт Excel ───────────────────────────────────────────────────────
    // Колонки: 0 штрихкод, 1 артикул, 2 розмір, 3 назва, 4 кількість, 5 повна ціна, 6 ціна зі знижкою

    /** [onDone] викликається в UI-потоці: (успіх, назва файлу або текст помилки). */
    fun importExcel(context: Context, uri: Uri, onDone: (Boolean, String) -> Unit) {
        val app = context.applicationContext
        worker.execute {
            try {
                val name = Excel.fileName(app, uri)
                val data = build(Excel.readRows(app, uri), name)
                save(app, data)
                Bg.ui {
                    local = data
                    localLoaded = true
                    flush()
                    onDone(true, name)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Import failed", e)
                Bg.ui { onDone(false, e.message ?: e.toString()) }
            }
        }
    }

    private fun build(rows: List<List<String>>, fileName: String): Data {
        val barcodes = HashMap<String, String>(rows.size * 2)
        val sizes = LinkedHashMap<String, LinkedHashMap<String, Int>>()
        val prices = HashMap<String, Pair<String, String>>()
        val names = HashMap<String, String>()

        for (r in rows) {
            val barcode = r.at(0)
            val article = r.at(1)
            if (barcode.isEmpty() || article.isEmpty()) continue
            val size = r.at(2)
            val full = r.at(5)
            val discount = r.at(6)

            barcodes[Text.barcode(barcode)] = article

            val bySize = sizes.getOrPut(article) { LinkedHashMap() }
            bySize[size] = (bySize[size] ?: 0) + r.at(4).toQuantity()

            if (article !in prices && (full.isNotEmpty() || discount.isNotEmpty())) {
                prices[article] = Pair(full, discount)
            }
            val name = r.at(3)
            if (article !in names && name.isNotEmpty()) {
                names[article] = name.substringBefore(' ')
            }
        }

        val sizeLists = LinkedHashMap<String, List<SizeItem>>(sizes.size * 2)
        for ((article, bySize) in sizes) {
            sizeLists[article] = bySize.map { SizeItem(it.key, it.value) }
        }
        return Data(barcodes, sizeLists, prices, names, emptyMap(), fileName)
    }

    // ── Збереження у файл ──────────────────────────────────────────────────
    // Формат: по рядку на запис, поля розділені табуляцією.
    //   F назва_файлу | B штрихкод артикул | S артикул розмір кількість
    //   P артикул повна_ціна ціна_зі_знижкою | N артикул назва | Q штрихкод залишок

    private fun save(context: Context, d: Data) {
        val target = File(context.filesDir, FILE_NAME)
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        tmp.bufferedWriter().use { w ->
            d.fileName?.let { w.write("F\t$it\n") }
            for ((barcode, article) in d.barcodeToArticle) w.write("B\t$barcode\t$article\n")
            for ((article, sizes) in d.articleToSizes) {
                for (s in sizes) w.write("S\t$article\t${s.size}\t${s.quantity}\n")
            }
            for ((article, p) in d.articleToPrices) w.write("P\t$article\t${p.first}\t${p.second}\n")
            for ((article, name) in d.articleToName) w.write("N\t$article\t$name\n")
            for ((barcode, qty) in d.barcodeToStock) w.write("Q\t$barcode\t$qty\n")
        }
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    private fun load(context: Context): Data {
        val file = File(context.filesDir, FILE_NAME)
        if (file.exists()) return parse(file)
        val migrated = migrateLegacy(context) ?: return Data.EMPTY
        save(context, migrated)
        // Старе сховище більше не потрібне: великий JSON у SharedPreferences гальмував кожне збереження
        context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE).edit()
            .remove("excel_data").remove("excel_data_barcode_size").remove("excel_file_name").apply()
        return migrated
    }

    private fun parse(file: File): Data {
        val barcodes = HashMap<String, String>()
        val sizes = LinkedHashMap<String, MutableList<SizeItem>>()
        val prices = HashMap<String, Pair<String, String>>()
        val names = HashMap<String, String>()
        val stock = HashMap<String, Int>()
        var fileName: String? = null

        file.bufferedReader().useLines { lines ->
            for (line in lines) {
                val p = line.split('\t')
                when (p[0]) {
                    "F" -> fileName = p.getOrNull(1)
                    "B" -> if (p.size >= 3) barcodes[p[1]] = p[2]
                    "S" -> if (p.size >= 4) {
                        sizes.getOrPut(p[1]) { ArrayList() }.add(SizeItem(p[2], p[3].toIntOrNull() ?: 0))
                    }
                    "P" -> if (p.size >= 4) prices[p[1]] = Pair(p[2], p[3])
                    "N" -> if (p.size >= 3) names[p[1]] = p[2]
                    "Q" -> if (p.size >= 3) stock[p[1]] = p[2].toIntOrNull() ?: 0
                }
            }
        }
        return Data(barcodes, sizes, prices, names, stock, fileName)
    }

    /** Перенос даних зі старого формату (JSON у SharedPreferences). Виконується один раз. */
    private fun migrateLegacy(context: Context): Data? {
        val prefs = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        val json = prefs.getString("excel_data", null) ?: return null
        return try {
            val root = JSONObject(json)

            val barcodes = HashMap<String, String>()
            root.optJSONObject("barcodeToArticle")?.let { o ->
                for (key in o.keys()) barcodes[key] = o.getString(key)
            }

            val sizes = LinkedHashMap<String, List<SizeItem>>()
            root.optJSONObject("articleToSizes")?.let { o ->
                for (key in o.keys()) {
                    val arr = o.getJSONArray(key)
                    sizes[key] = List(arr.length()) { i ->
                        val s = arr.getJSONObject(i)
                        SizeItem(s.getString("size"), s.getInt("quantity"))
                    }
                }
            }

            val prices = HashMap<String, Pair<String, String>>()
            root.optJSONObject("articleToPrices")?.let { o ->
                for (key in o.keys()) {
                    val p = o.getJSONObject(key)
                    prices[key] = Pair(p.optString("full", ""), p.optString("discount", ""))
                }
            }

            val names = HashMap<String, String>()
            root.optJSONObject("articleToName")?.let { o ->
                for (key in o.keys()) names[key] = o.getString(key)
            }

            val stock = HashMap<String, Int>()
            root.optJSONObject("barcodeToStock")?.let { o ->
                for (key in o.keys()) stock[key] = o.optInt(key, 0)
            }

            Data(barcodes, sizes, prices, names, stock, prefs.getString("excel_file_name", null))
        } catch (e: Exception) {
            Log.e(TAG, "Legacy migration failed", e)
            null
        }
    }
}
