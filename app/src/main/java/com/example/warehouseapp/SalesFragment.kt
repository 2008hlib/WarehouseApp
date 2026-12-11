package com.example.warehouseapp

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.json.JSONObject
import java.io.InputStream

class SalesFragment : Fragment() {

    private lateinit var menuButton: ImageButton
    private lateinit var loadExcelButton: ImageButton
    private lateinit var toggleViewButton: ImageButton
    private lateinit var statusTextView: TextView
    private lateinit var resultsListView: ListView
    private lateinit var loadingOverlay: LinearLayout
    private lateinit var loadingTextView: TextView
    private lateinit var selectAllCheckBox: CheckBox
    private lateinit var listModeContainer: LinearLayout

    private lateinit var cardModeContainer: LinearLayout
    private lateinit var cardCounterTextView: TextView
    private lateinit var cardArticleTextView: TextView
    private lateinit var cardCellTextView: TextView
    private lateinit var cardSalesSizeTextView: TextView
    private lateinit var cardSalesQtyTextView: TextView
    private lateinit var cardSizesLayout: LinearLayout
    private lateinit var doneButton: Button
    private lateinit var prevArticleButton: Button
    private lateinit var nextArticleButton: Button

    private val salesResults = mutableListOf<SaleResult>()
    private val checkedItems = mutableSetOf<Int>()
    private lateinit var salesAdapter: SalesAdapter
    private val PICK_EXCEL_FILE = 3

    private val cardArticles = mutableListOf<String>()
    private var cardCurrentIndex = 0
    private var isCardMode = false

    private data class SizeItem(val size: String, val quantity: Int)
    private val articleToSizes = mutableMapOf<String, MutableList<SizeItem>>()

    data class SaleResult(
        val article: String,
        val size: String,
        val cellId: String,
        val count: Int = 1
    )

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_sales, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        menuButton          = view.findViewById(R.id.menuButton)
        loadExcelButton     = view.findViewById(R.id.loadExcelButton)
        toggleViewButton    = view.findViewById(R.id.toggleViewButton)
        statusTextView      = view.findViewById(R.id.statusTextView)
        resultsListView     = view.findViewById(R.id.resultsListView)
        loadingOverlay      = view.findViewById(R.id.loadingOverlay)
        loadingTextView     = view.findViewById(R.id.loadingTextView)
        selectAllCheckBox   = view.findViewById(R.id.selectAllCheckBox)
        listModeContainer   = view.findViewById(R.id.listModeContainer)

        cardModeContainer   = view.findViewById(R.id.cardModeContainer)
        cardCounterTextView = view.findViewById(R.id.cardCounterTextView)
        cardArticleTextView = view.findViewById(R.id.cardArticleTextView)
        cardCellTextView    = view.findViewById(R.id.cardCellTextView)
        cardSalesSizeTextView = view.findViewById(R.id.cardSalesSizeTextView)
        cardSalesQtyTextView  = view.findViewById(R.id.cardSalesQtyTextView)
        cardSizesLayout     = view.findViewById(R.id.cardSizesLayout)
        doneButton          = view.findViewById(R.id.doneButton)
        prevArticleButton   = view.findViewById(R.id.prevArticleButton)
        nextArticleButton   = view.findViewById(R.id.nextArticleButton)

        salesAdapter = SalesAdapter(requireContext(), salesResults, checkedItems)
        resultsListView.adapter = salesAdapter

        menuButton.setOnClickListener { (activity as? MainActivity)?.openDrawer() }
        loadExcelButton.setOnClickListener { openFilePicker() }

        toggleViewButton.setOnClickListener {
            if (salesResults.isEmpty()) {
                Toast.makeText(requireContext(), "Спочатку завантажте файл", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (isCardMode) switchToListMode() else switchToCardMode()
        }

        selectAllCheckBox.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) salesResults.indices.forEach { checkedItems.add(it) }
            else checkedItems.clear()
            updateStatus()
            salesAdapter.notifyDataSetChanged()
        }

        resultsListView.setOnItemClickListener { _, _, position, _ -> showEditDialog(position) }
        resultsListView.setOnItemLongClickListener { _, _, position, _ ->
            showItemOptionsDialog(position); true
        }

        cardArticleTextView.setOnLongClickListener {
            val article = cardArticles.getOrNull(cardCurrentIndex) ?: return@setOnLongClickListener true
            val result = salesResults.firstOrNull { it.article == article }
            AlertDialog.Builder(requireContext())
                .setTitle(article)
                .setItems(arrayOf("📋 Скопіювати артикул", "📦 Знайти комірку", "📐 Розмірна сітка", "🌐 Знайти в інтернеті")) { _, which ->
                    when (which) {
                        0 -> copyToClipboard(article)
                        1 -> if (!result?.cellId.isNullOrEmpty()) openCell(result!!.cellId, article) else findCell(article)
                        2 -> openSizeGrid(article)
                        3 -> searchInInternet(article)
                    }
                }.show()
            true
        }

        prevArticleButton.setOnClickListener {
            if (cardCurrentIndex > 0) { cardCurrentIndex--; showCardAt(cardCurrentIndex) }
        }

        nextArticleButton.setOnClickListener {
            if (cardCurrentIndex < cardArticles.size - 1) { cardCurrentIndex++; showCardAt(cardCurrentIndex) }
        }

        cardArticleTextView.setOnLongClickListener {
            val article = cardArticles.getOrNull(cardCurrentIndex) ?: return@setOnLongClickListener true
            val result = salesResults.firstOrNull { it.article == article }
            AlertDialog.Builder(requireContext())
                .setTitle(article)
                .setItems(arrayOf("📋 Скопіювати артикул", "📦 Знайти комірку", "📐 Розмірна сітка", "🌐 Знайти в інтернеті")) { _, which ->
                    when (which) {
                        0 -> copyToClipboard(article)
                        1 -> if (!result?.cellId.isNullOrEmpty()) openCell(result!!.cellId, article) else findCell(article)
                        2 -> openSizeGrid(article)
                        3 -> searchInInternet(article)
                    }
                }.show()
            true
        }

        doneButton.setOnClickListener {
            val article = cardArticles.getOrNull(cardCurrentIndex) ?: return@setOnClickListener

            // Відмічаємо всі рядки поточного артикула
            salesResults.forEachIndexed { i, result ->
                if (result.article == article) checkedItems.add(i)
            }
            salesAdapter.notifyDataSetChanged()
            updateStatus()

            // Шукаємо наступний непомічений вперед
            val nextForward = (cardCurrentIndex + 1 until cardArticles.size).firstOrNull { idx ->
                val a = cardArticles[idx]
                salesResults.none { it.article == a && checkedItems.contains(salesResults.indexOf(it)) }
            }

            if (nextForward != null) {
                // Є непомічений вперед — переходимо туди
                cardCurrentIndex = nextForward
                showCardAt(cardCurrentIndex)
            } else {
                // Вперед нічого немає — шукаємо назад
                val nextBackward = (cardCurrentIndex - 1 downTo 0).firstOrNull { idx ->
                    val a = cardArticles[idx]
                    salesResults.none { it.article == a && checkedItems.contains(salesResults.indexOf(it)) }
                }

                if (nextBackward != null) {
                    cardCurrentIndex = nextBackward
                    showCardAt(cardCurrentIndex)
                } else {
                    // Всі відмічено
                    Toast.makeText(requireContext(), "✓ Всі артикули переглянуто!", Toast.LENGTH_LONG).show()
                    switchToListMode()
                }
            }
        }
    }

    private fun switchToCardMode() {
        isCardMode = true
        loadSizesFromPrefs()
        cardArticles.clear()
        cardArticles.addAll(salesResults.map { it.article }.distinct())

        val firstUnchecked = cardArticles.indexOfFirst { article ->
            salesResults.none { it.article == article && checkedItems.contains(salesResults.indexOf(it)) }
        }
        cardCurrentIndex = if (firstUnchecked >= 0) firstUnchecked else 0

        listModeContainer.visibility = View.GONE
        cardModeContainer.visibility = View.VISIBLE
        toggleViewButton.setImageResource(android.R.drawable.ic_menu_agenda)
        showCardAt(cardCurrentIndex)
    }

    private fun switchToListMode() {
        isCardMode = false
        listModeContainer.visibility = View.VISIBLE
        cardModeContainer.visibility = View.GONE
        toggleViewButton.setImageResource(android.R.drawable.ic_menu_slideshow)
        updateStatus()
        salesAdapter.notifyDataSetChanged()
    }

    private fun showCardAt(index: Int) {
        val article = cardArticles.getOrNull(index) ?: return

        cardCounterTextView.text = "${index + 1} / ${cardArticles.size}"
        cardArticleTextView.text = article

        val cachedCell = salesResults.firstOrNull { it.article == article }?.cellId ?: ""
        cardCellTextView.text = cachedCell.ifEmpty { "—" }

        if (cachedCell.isEmpty()) {
            FirebaseManager.findCellsWithArticle(article) { cells ->
                val cell = cells.keys.firstOrNull() ?: ""
                activity?.runOnUiThread { cardCellTextView.text = cell.ifEmpty { "—" } }
            }
        }

        val salesForArticle = salesResults.filter { it.article == article }
        val salesSizes = salesForArticle
            .filter { it.size.isNotEmpty() }
            .sortedWith(compareBy { getSizeOrder(it.size) })
            .joinToString(", ") { it.size }
        cardSalesSizeTextView.text = salesSizes.ifEmpty { "—" }
        val qty = salesForArticle.sumOf { it.count }
        cardSalesQtyTextView.text = "$qty шт"
        cardSalesQtyTextView.setTextColor(if (qty >= 2) Color.RED else Color.BLACK)

        cardSizesLayout.removeAllViews()
        getSizesForArticle(article)
            .sortedWith(compareBy { getSizeOrder(it.size) })
            .forEach { addCardSizeRow(it.size, it.quantity) }

        updateStatus()
    }

    private fun getSizesForArticle(article: String): List<SizeItem> {
        articleToSizes[article]?.let { if (it.isNotEmpty()) return it }
        val normalized = normalizeArticleForSearch(article)
        articleToSizes[normalized]?.let { if (it.isNotEmpty()) return it }
        articleToSizes.entries.firstOrNull { (key, _) ->
            normalizeArticleForSearch(key).contains(normalized, ignoreCase = true) ||
                    normalized.contains(normalizeArticleForSearch(key), ignoreCase = true)
        }?.value?.let { if (it.isNotEmpty()) return it }
        return salesResults
            .filter { it.article == article && it.size.isNotEmpty() }
            .groupBy { it.size }
            .map { (size, items) -> SizeItem(size, items.size) }
    }

    private fun loadSizesFromPrefs() {
        try {
            articleToSizes.clear()
            val prefs = requireContext().getSharedPreferences("SizeGridPrefs", Context.MODE_PRIVATE)
            val jsonString = prefs.getString("excel_data", null) ?: return
            val json = JSONObject(jsonString)
            val articleJson = json.optJSONObject("articleToSizes") ?: return
            articleJson.keys().forEach { key ->
                val sizesArray = articleJson.getJSONArray(key)
                val list = mutableListOf<SizeItem>()
                for (i in 0 until sizesArray.length()) {
                    val obj = sizesArray.getJSONObject(i)
                    list.add(SizeItem(obj.getString("size"), obj.getInt("quantity")))
                }
                articleToSizes[key] = list
            }
        } catch (_: Exception) {}
    }

    private fun addCardSizeRow(size: String, quantity: Int) {
        val rowLayout = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 8, 0, 8) }
            setPadding(16, 24, 16, 24)
        }
        val backgroundColor = when (size.uppercase()) {
            "S"  -> ContextCompat.getColor(requireContext(), R.color.size_s_yellow)
            "M"  -> ContextCompat.getColor(requireContext(), R.color.size_m_blue)
            "L"  -> ContextCompat.getColor(requireContext(), R.color.size_l_red)
            "XL" -> ContextCompat.getColor(requireContext(), R.color.size_xl_green)
            else -> ContextCompat.getColor(requireContext(), R.color.size_default)
        }
        rowLayout.background = GradientDrawable().apply {
            setColor(backgroundColor)
            setStroke(3, ContextCompat.getColor(requireContext(), android.R.color.darker_gray))
            cornerRadius = 8f
        }
        rowLayout.addView(TextView(requireContext()).apply {
            text = size; textSize = 24f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        rowLayout.addView(TextView(requireContext()).apply { text = "$quantity шт"; textSize = 24f })
        cardSizesLayout.addView(rowLayout)
    }

    private fun getSizeOrder(size: String): Double = when (size.uppercase()) {
        "XXS" -> 1.0; "XS" -> 2.0; "S" -> 3.0; "M" -> 4.0
        "L" -> 5.0; "XL" -> 6.0; "XXL" -> 7.0; "XXXL" -> 8.0
        else -> size.toDoubleOrNull()?.let { it + 1000.0 } ?: 9999.0
    }

    private fun openFilePicker() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        }, PICK_EXCEL_FILE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_EXCEL_FILE && resultCode == Activity.RESULT_OK) {
            data?.data?.let { uri -> loadExcelFile(uri) }
        }
    }

    private fun loadExcelFile(uri: Uri) {
        showLoading("Завантаження файлу...")
        checkedItems.clear()
        selectAllCheckBox.isChecked = false
        if (isCardMode) switchToListMode()

        Thread {
            try {
                val inputStream: InputStream? = requireContext().contentResolver.openInputStream(uri)
                val workbook = WorkbookFactory.create(inputStream)
                val sheet = workbook.getSheetAt(0)
                val articlesToFind = mutableListOf<Triple<String, String, Int>>()

                for (i in 1 until sheet.physicalNumberOfRows) {
                    val row = sheet.getRow(i) ?: continue
                    val article = row.getCell(0)?.toString()?.trim() ?: continue
                    val size = row.getCell(1)?.toString()?.trim() ?: ""
                    val qty = row.getCell(2)?.toString()?.trim()?.toDoubleOrNull() ?: 0.0
                    if (qty <= 0) continue
                    if (article.isNotEmpty()) articlesToFind.add(Triple(article, size, qty.toInt()))
                    if (i % 50 == 0) {
                        val progress = (i * 100) / sheet.physicalNumberOfRows
                        activity?.runOnUiThread { loadingTextView.text = "Читання файлу... $progress%" }
                    }
                }
                workbook.close(); inputStream?.close()

                activity?.runOnUiThread {
                    loadingTextView.text = "Пошук артикулів у Firebase..."
                    searchArticlesInFirebase(articlesToFind)
                }
            } catch (e: Exception) {
                activity?.runOnUiThread {
                    hideLoading()
                    Toast.makeText(requireContext(), "Помилка: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun searchArticlesInFirebase(articlesToFind: List<Triple<String, String, Int>>) {
        FirebaseManager.cellsRef.get().addOnSuccessListener { snapshot ->
            val articleToCell = mutableMapOf<String, String>()
            snapshot.children.forEach { cellSnapshot ->
                val cellId = cellSnapshot.key ?: return@forEach
                cellSnapshot.child("articles").children.forEach { articleSnapshot ->
                    val article = articleSnapshot.getValue(String::class.java) ?: return@forEach
                    if (!articleToCell.containsKey(article)) articleToCell[article] = cellId
                }
            }

            val grouped = mutableMapOf<Pair<String, String>, Int>()
            for ((article, size, qty) in articlesToFind) {
                val key = Pair(article, size)
                grouped[key] = (grouped[key] ?: 0) + qty
            }

            salesResults.clear()
            for ((key, count) in grouped) {
                val (article, size) = key
                val base = normalizeArticleForSearch(article)
                val foundCellId = articleToCell[article]
                    ?: articleToCell[base]
                    ?: articleToCell.entries.firstOrNull { (stored, _) ->
                        stored.contains(base, ignoreCase = true) ||
                                normalizeArticleForSearch(stored).contains(base, ignoreCase = true)
                    }?.value

                // Пропускаємо артикули без ячейки
                if (foundCellId.isNullOrEmpty()) continue

                salesResults.add(SaleResult(article, size, foundCellId, count))
            }

            salesResults.sortWith(compareBy(
                { extractLetters(it.cellId) },
                { extractNumbers(it.cellId) }
            ))

            activity?.runOnUiThread {
                hideLoading()
                updateStatus()
                salesAdapter.notifyDataSetChanged()
            }
        }.addOnFailureListener { e ->
            activity?.runOnUiThread {
                hideLoading()
                Toast.makeText(requireContext(), "Помилка Firebase: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showEditDialog(position: Int) {
        val result = salesResults[position]
        AlertDialog.Builder(requireContext())
            .setTitle(result.article)
            .setItems(arrayOf("✏️ Відкрити комірку", "🗑️ Видалити зі списку")) { _, which ->
                when (which) {
                    0 -> if (result.cellId.isNotEmpty()) openCell(result.cellId, result.article) else findCell(result.article)
                    1 -> {
                        salesResults.removeAt(position)
                        checkedItems.remove(position)
                        updateStatus()
                        salesAdapter.notifyDataSetChanged()
                        Toast.makeText(requireContext(), "✓ Видалено", Toast.LENGTH_SHORT).show()
                    }
                }
            }.show()
    }

    private fun showItemOptionsDialog(position: Int) {
        val result = salesResults[position]
        AlertDialog.Builder(requireContext())
            .setTitle(result.article)
            .setItems(arrayOf("📋 Скопіювати артикул", "📦 Знайти комірку", "📐 Розмірна сітка", "🌐 Знайти в інтернеті")) { _, which ->
                when (which) {
                    0 -> copyToClipboard(result.article)
                    1 -> if (result.cellId.isNotEmpty()) openCell(result.cellId, result.article) else findCell(result.article)
                    2 -> openSizeGrid(result.article)
                    3 -> searchInInternet(result.article)
                }
            }.show()
    }

    private fun updateStatus() {
        val checked = checkedItems.size
        val total = salesResults.size
        statusTextView.text = if (checked > 0) "Відмічено: $checked з $total" else "Всього: $total"
        if (isCardMode) cardCounterTextView.text = "${cardCurrentIndex + 1} / ${cardArticles.size}"
    }

    private fun copyToClipboard(text: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("article", text))
        Toast.makeText(requireContext(), "✓ Скопійовано: $text", Toast.LENGTH_SHORT).show()
    }

    private fun findCell(article: String) {
        FirebaseManager.findCellsWithArticle(article) { cells ->
            activity?.runOnUiThread {
                if (cells.isEmpty()) Toast.makeText(requireContext(), "Комірку не знайдено", Toast.LENGTH_SHORT).show()
                else openCell(cells.keys.first(), article)
            }
        }
    }

    private fun openSizeGrid(article: String) {
        val intent = Intent(requireContext(), MainActivity::class.java)
        intent.putExtra("OPEN_SIZE_GRID", true)
        intent.putExtra("SEARCH_ARTICLE", normalizeArticleForSearch(article))
        startActivity(intent)
    }

    private fun searchInInternet(article: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${normalizeArticleForSearch(article)}")))
    }

    private fun openCell(cellId: String, highlightArticle: String) {
        val intent = Intent(requireContext(), CellActivity::class.java)
        intent.putExtra("CELL_ID", cellId)
        intent.putExtra("HIGHLIGHT_ARTICLE", highlightArticle)
        startActivity(intent)
    }

    private fun normalizeArticleForSearch(article: String): String {
        val parts = article.split(".")
        return if (parts.size > 3 && parts.last().matches(Regex("^[A-Z]{1,3}$")))
            parts.dropLast(1).joinToString(".") else article
    }

    private fun extractLetters(cellId: String) = cellId.filter { it.isLetter() }.uppercase()
    private fun extractNumbers(cellId: String) = cellId.filter { it.isDigit() }.toIntOrNull() ?: 0

    private fun showLoading(message: String) { loadingTextView.text = message; loadingOverlay.visibility = View.VISIBLE }
    private fun hideLoading() { loadingOverlay.visibility = View.GONE }

    inner class SalesAdapter(
        private val context: Context,
        private val results: List<SaleResult>,
        private val checkedItems: MutableSet<Int>
    ) : ArrayAdapter<SaleResult>(context, R.layout.item_sale, results) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_sale, parent, false)
            val result = results[position]

            val checkBox: CheckBox? = view.findViewById(R.id.saleCheckBox)
            view.findViewById<TextView>(R.id.articleTextView)?.text = result.article
            view.findViewById<TextView>(R.id.sizeTextView)?.text = result.size
            view.findViewById<TextView>(R.id.quantityTextView)?.apply {
                text = "${result.count} шт"
                if (result.count > 1) {
                    setTextColor(Color.parseColor("#D32F2F"))
                    setTypeface(null, android.graphics.Typeface.BOLD)
                } else {
                    setTextColor(Color.BLACK)
                    setTypeface(null, android.graphics.Typeface.NORMAL)
                }
            }
            view.findViewById<TextView>(R.id.cellTextView)?.apply {
                text = if (result.cellId.isNotEmpty()) result.cellId else "—"
                setTextColor(if (result.cellId.isNotEmpty()) Color.parseColor("#388E3C") else Color.GRAY)
            }

            checkBox?.setOnCheckedChangeListener(null)
            checkBox?.isChecked = checkedItems.contains(position)
            checkBox?.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) checkedItems.add(position) else checkedItems.remove(position)
                updateStatus()
                selectAllCheckBox.setOnCheckedChangeListener(null)
                selectAllCheckBox.isChecked = checkedItems.size == results.size
                selectAllCheckBox.setOnCheckedChangeListener { _, checked ->
                    if (checked) results.indices.forEach { checkedItems.add(it) } else checkedItems.clear()
                    updateStatus(); notifyDataSetChanged()
                }
            }

            view.setBackgroundColor(
                if (checkedItems.contains(position)) Color.parseColor("#C8E6C9")
                else Color.parseColor("#E8F5E9")
            )
            return view
        }
    }
}