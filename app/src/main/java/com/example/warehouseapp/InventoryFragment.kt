package com.example.warehouseapp

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader

class InventoryFragment : Fragment() {

    private lateinit var menuButton: ImageButton
    private lateinit var loadTxtButton: ImageButton
    private lateinit var statusTextView: TextView
    private lateinit var headerRow: LinearLayout
    private lateinit var inventoryListView: ListView
    private lateinit var loadingOverlay: LinearLayout
    private lateinit var loadingTextView: TextView
    private lateinit var searchEditText: EditText

    // Повний список (без сортування, порядок з TXT)
    private val items = mutableListOf<InventoryItem>()
    // Відфільтрований список для відображення
    private val filteredItems = mutableListOf<InventoryItem>()

    private lateinit var adapter: InventoryAdapter

    private val PICK_TXT_FILE = 10

    data class InventoryItem(
        val barcode: String,
        val article: String,
        val cellId: String,
        val isMatched: Boolean = false  // true = кількість у TXT == залишки (підсвітка червоним)
    )

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_inventory, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        menuButton = view.findViewById(R.id.menuButton)
        loadTxtButton = view.findViewById(R.id.loadTxtButton)
        statusTextView = view.findViewById(R.id.statusTextView)
        headerRow = view.findViewById(R.id.headerRow)
        inventoryListView = view.findViewById(R.id.inventoryListView)
        loadingOverlay = view.findViewById(R.id.loadingOverlay)
        loadingTextView = view.findViewById(R.id.loadingTextView)
        searchEditText = view.findViewById(R.id.searchEditText)

        adapter = InventoryAdapter(requireContext(), filteredItems)
        inventoryListView.adapter = adapter

        menuButton.setOnClickListener { (activity as? MainActivity)?.openDrawer() }
        loadTxtButton.setOnClickListener { openFilePicker() }

        // Пошук — фільтрує по штрих-коду, артикулу або ячейці
        searchEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                applyFilter(s?.toString() ?: "")
            }
        })

        inventoryListView.setOnItemClickListener { _, _, position, _ ->
            val item = filteredItems[position]
            if (item.cellId.isNotEmpty()) openCell(item.cellId, item.article)
        }

        inventoryListView.setOnItemLongClickListener { _, _, position, _ ->
            showArticleOptionsDialog(filteredItems[position])
            true
        }
    }

    private fun applyFilter(query: String) {
        filteredItems.clear()
        if (query.isBlank()) {
            filteredItems.addAll(items)
        } else {
            val q = query.trim().lowercase()
            filteredItems.addAll(items.filter { item ->
                item.barcode.lowercase().contains(q) ||
                        item.article.lowercase().contains(q) ||
                        item.cellId.lowercase().contains(q)
            })
        }
        adapter.notifyDataSetChanged()

        // Прокрутка до першого результату
        if (filteredItems.isNotEmpty()) {
            inventoryListView.smoothScrollToPosition(0)
        }
    }

    private fun openFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "application/octet-stream"))
        }
        startActivityForResult(intent, PICK_TXT_FILE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_TXT_FILE && resultCode == Activity.RESULT_OK) {
            data?.data?.let { uri -> loadTxtFile(uri) }
        }
    }

    private fun loadTxtFile(uri: Uri) {
        showLoading("Читання файлу...")

        Thread {
            try {
                // Читаємо всі штрих-коди з TXT (один на рядок), порядок зберігається
                val barcodes = mutableListOf<String>()
                val inputStream = requireContext().contentResolver.openInputStream(uri)
                BufferedReader(InputStreamReader(inputStream)).use { reader ->
                    reader.lines().forEach { line ->
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty()) barcodes.add(trimmed)
                    }
                }

                activity?.runOnUiThread { loadingTextView.text = "Пошук артикулів..." }

                // Локальна база з SharedPreferences (Excel): штрих-код → артикул
                val localDb = loadLocalDatabase()

                // Залишки з Excel: штрих-код → кількість
                val stockQuantities = loadStockQuantities()

                // Підраховуємо скільки разів кожен штрих-код зустрічається у TXT
                val txtBarcodeCounts = mutableMapOf<String, Int>()
                for (barcode in barcodes) {
                    val normalized = normalizeBarcode(barcode)
                    txtBarcodeCounts[normalized] = (txtBarcodeCounts[normalized] ?: 0) + 1
                }

                activity?.runOnUiThread { loadingTextView.text = "Завантаження ячейок..." }

                // Завантажуємо всі ячейки з Firebase одним запитом
                FirebaseManager.cellsRef.get().addOnSuccessListener { snapshot ->
                    val articleToCell = mutableMapOf<String, String>()

                    snapshot.children.forEach { cellSnapshot ->
                        val cellId = cellSnapshot.key ?: return@forEach
                        cellSnapshot.child("articles").children.forEach { articleSnapshot ->
                            val article = articleSnapshot.getValue(String::class.java) ?: return@forEach
                            if (!articleToCell.containsKey(article)) {
                                articleToCell[article] = cellId
                            }
                        }
                    }

                    // Будуємо список у тому самому порядку що й TXT (без сортування)
                    val result = mutableListOf<InventoryItem>()
                    for (barcode in barcodes) {
                        val normalized = normalizeBarcode(barcode)
                        val article: String = localDb[normalized]
                            ?: localDb["0$normalized"]
                            ?: (if (normalized.startsWith("0")) localDb[normalized.substring(1)] else null)
                            ?: ""
                        val cell = if (article.isNotEmpty()) articleToCell[article] ?: "" else ""

                        // Перевірка збігу: кількість у TXT == залишки в Excel
                        val txtCount = txtBarcodeCounts[normalized] ?: 0
                        val stockCount = stockQuantities[normalized]
                            ?: stockQuantities["0$normalized"]
                            ?: (if (normalized.startsWith("0")) stockQuantities[normalized.substring(1)] else null)
                            ?: 0
                        val isMatched = stockCount > 0 && txtCount == stockCount

                        result.add(InventoryItem(barcode, article, cell, isMatched))
                    }

                    activity?.runOnUiThread {
                        items.clear()
                        items.addAll(result)
                        // Застосовуємо поточний фільтр пошуку
                        applyFilter(searchEditText.text?.toString() ?: "")
                        headerRow.visibility = View.VISIBLE
                        val found = result.count { it.article.isNotEmpty() }
                        val matched = result.count { it.isMatched }
                        statusTextView.text = "Рядків: ${result.size} | Знайдено: $found | Збіг: $matched"
                        hideLoading()
                    }
                }.addOnFailureListener {
                    activity?.runOnUiThread {
                        hideLoading()
                        Toast.makeText(requireContext(), "Помилка Firebase: ${it.message}", Toast.LENGTH_LONG).show()
                    }
                }

            } catch (e: Exception) {
                activity?.runOnUiThread {
                    hideLoading()
                    Toast.makeText(requireContext(), "Помилка: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun normalizeBarcode(barcode: String): String {
        var b = barcode
        if (b.endsWith(".0")) b = b.dropLast(2)
        if (b.startsWith("0") && b.length > 1) b = b.substring(1)
        return b
    }

    // Штрих-код → артикул з локальної бази Excel
    private fun loadLocalDatabase(): Map<String, String> {
        return try {
            val prefs = requireContext().getSharedPreferences("SizeGridPrefs", Context.MODE_PRIVATE)
            val jsonString = prefs.getString("excel_data", null) ?: return emptyMap()
            val json = JSONObject(jsonString)
            val barcodeJson = json.optJSONObject("barcodeToArticle") ?: return emptyMap()
            val map = mutableMapOf<String, String>()
            barcodeJson.keys().forEach { key -> map[key] = barcodeJson.getString(key) }
            map
        } catch (e: Exception) { emptyMap() }
    }

    // Штрих-код → залишки (кількість) з Excel
    // Очікує що в excel_data є об'єкт "barcodeToStock": { "barcode": кількість }
    private fun loadStockQuantities(): Map<String, Int> {
        return try {
            val prefs = requireContext().getSharedPreferences("SizeGridPrefs", Context.MODE_PRIVATE)
            val jsonString = prefs.getString("excel_data", null) ?: return emptyMap()
            val json = JSONObject(jsonString)
            val stockJson = json.optJSONObject("barcodeToStock") ?: return emptyMap()
            val map = mutableMapOf<String, Int>()
            stockJson.keys().forEach { key ->
                map[key] = stockJson.optInt(key, 0)
            }
            map
        } catch (e: Exception) { emptyMap() }
    }

    private fun showArticleOptionsDialog(item: InventoryItem) {
        if (item.article.isEmpty()) {
            Toast.makeText(requireContext(), "Артикул не знайдено для цього штрих-коду", Toast.LENGTH_SHORT).show()
            return
        }
        val options = arrayOf(
            "📋 Скопіювати артикул",
            "📐 Розмірна сітка",
            "🌐 Знайти в інтернеті"
        )
        AlertDialog.Builder(requireContext())
            .setTitle(item.article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> copyToClipboard(item.article)
                    1 -> openSizeGrid(item.article)
                    2 -> searchInInternet(item.article)
                }
            }.show()
    }

    private fun copyToClipboard(text: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("article", text))
        Toast.makeText(requireContext(), "✓ Скопійовано: $text", Toast.LENGTH_SHORT).show()
    }

    private fun openSizeGrid(article: String) {
        val intent = Intent(requireContext(), MainActivity::class.java)
        intent.putExtra("OPEN_SIZE_GRID", true)
        intent.putExtra("SEARCH_ARTICLE", article)
        startActivity(intent)
    }

    private fun searchInInternet(article: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$article")))
    }

    private fun openCell(cellId: String, highlightArticle: String) {
        val intent = Intent(requireContext(), CellActivity::class.java)
        intent.putExtra("CELL_ID", cellId)
        intent.putExtra("HIGHLIGHT_ARTICLE", highlightArticle)
        startActivity(intent)
    }

    private fun showLoading(message: String) {
        loadingTextView.text = message
        loadingOverlay.visibility = View.VISIBLE
    }

    private fun hideLoading() {
        loadingOverlay.visibility = View.GONE
    }

    inner class InventoryAdapter(
        private val context: Context,
        private val data: List<InventoryItem>
    ) : ArrayAdapter<InventoryItem>(context, R.layout.item_inventory, data) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_inventory, parent, false)
            val item = data[position]

            view.findViewById<TextView>(R.id.barcodeTextView).text = item.barcode
            view.findViewById<TextView>(R.id.articleTextView).apply {
                text = if (item.article.isNotEmpty()) item.article else "—"
                setTextColor(if (item.article.isNotEmpty())
                    android.graphics.Color.parseColor("#1565C0")
                else
                    android.graphics.Color.parseColor("#E53935"))
            }
            view.findViewById<TextView>(R.id.cellTextView).apply {
                text = item.cellId.ifEmpty { "—" }
                setTextColor(if (item.cellId.isNotEmpty())
                    android.graphics.Color.parseColor("#388E3C")
                else
                    android.graphics.Color.GRAY)
            }

            // Підсвітка:
            // - червоний фон = збіг по кількості (txtCount == stockCount)
            // - рожевий фон  = артикул не знайдений
            // - білий        = норма
            view.setBackgroundColor(
                when {
                    item.isMatched -> android.graphics.Color.parseColor("#FFCDD2")  // червоний (збіг залишків)
                    item.article.isEmpty() -> android.graphics.Color.parseColor("#FFEBEE")  // рожевий (не знайдено)
                    else -> android.graphics.Color.WHITE
                }
            )

            return view
        }
    }
}