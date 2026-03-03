package com.example.warehouseapp

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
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
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.json.JSONObject
import java.io.InputStream
import java.net.URL
import kotlin.concurrent.thread

class SalesFragment : Fragment() {

    // ── Список ──────────────────────────────────────────────────────
    private lateinit var menuButton: ImageButton
    private lateinit var loadExcelButton: ImageButton
    private lateinit var toggleViewButton: ImageButton
    private lateinit var statusTextView: TextView
    private lateinit var resultsListView: ListView
    private lateinit var loadingOverlay: LinearLayout
    private lateinit var loadingTextView: TextView
    private lateinit var selectAllCheckBox: CheckBox
    private lateinit var listModeContainer: LinearLayout

    // ── Картка ──────────────────────────────────────────────────────
    private lateinit var cardModeContainer: LinearLayout
    private lateinit var cardCounterTextView: TextView
    private lateinit var cardArticleTextView: TextView
    private lateinit var cardCellTextView: TextView
    private lateinit var cardSalesSizeTextView: TextView
    private lateinit var cardSalesQtyTextView: TextView
    private lateinit var cardImageContainer: FrameLayout
    private lateinit var cardImageView: ImageView
    private lateinit var cardImageProgress: ProgressBar
    private lateinit var cardSizesLayout: LinearLayout
    private lateinit var doneButton: Button
    private lateinit var prevArticleButton: Button
    private lateinit var nextArticleButton: Button

    // ── Дані ────────────────────────────────────────────────────────
    private val salesResults = mutableListOf<SaleResult>()
    private val checkedItems = mutableSetOf<Int>()
    private lateinit var salesAdapter: SalesAdapter
    private val PICK_EXCEL_FILE = 3

    // Унікальні артикули для режиму картки
    private val cardArticles = mutableListOf<String>()
    private var cardCurrentIndex = 0
    private var isCardMode = false

    // Дані розмірної сітки
    private data class SizeItem(val size: String, val quantity: Int)
    private val articleToSizes = mutableMapOf<String, MutableList<SizeItem>>()

    // Картинки
    private var imageUrls: List<String> = emptyList()
    private var currentImageIndex = 0
    private val imageUrlCache = object : LinkedHashMap<String, List<String>>(20, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, List<String>>) = size > 20
    }

    private val sheetsUpdateListener = {
        if (salesResults.isNotEmpty()) {
            updateCellsFromSheets()
            if (isCardMode) showCardAt(cardCurrentIndex)
        }
    }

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

        menuButton = view.findViewById(R.id.menuButton)
        loadExcelButton = view.findViewById(R.id.loadExcelButton)
        toggleViewButton = view.findViewById(R.id.toggleViewButton)
        statusTextView = view.findViewById(R.id.statusTextView)
        resultsListView = view.findViewById(R.id.resultsListView)
        loadingOverlay = view.findViewById(R.id.loadingOverlay)
        loadingTextView = view.findViewById(R.id.loadingTextView)
        selectAllCheckBox = view.findViewById(R.id.selectAllCheckBox)
        listModeContainer = view.findViewById(R.id.listModeContainer)

        cardModeContainer = view.findViewById(R.id.cardModeContainer)
        cardCounterTextView = view.findViewById(R.id.cardCounterTextView)
        cardArticleTextView = view.findViewById(R.id.cardArticleTextView)
        cardCellTextView = view.findViewById(R.id.cardCellTextView)
        cardSalesSizeTextView = view.findViewById(R.id.cardSalesSizeTextView)
        cardSalesQtyTextView = view.findViewById(R.id.cardSalesQtyTextView)
        cardImageContainer = view.findViewById(R.id.cardImageContainer)
        cardImageView = view.findViewById(R.id.cardImageView)
        cardImageProgress = view.findViewById(R.id.cardImageProgress)
        cardSizesLayout = view.findViewById(R.id.cardSizesLayout)
        doneButton = view.findViewById(R.id.doneButton)
        prevArticleButton = view.findViewById(R.id.prevArticleButton)
        nextArticleButton = view.findViewById(R.id.nextArticleButton)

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

        cardImageView.setOnClickListener {
            if (imageUrls.isNotEmpty()) loadCardImageAtIndex((currentImageIndex + 1) % imageUrls.size)
        }

        prevArticleButton.setOnClickListener {
            if (cardCurrentIndex > 0) {
                cardCurrentIndex--
                showCardAt(cardCurrentIndex)
            }
        }

        nextArticleButton.setOnClickListener {
            if (cardCurrentIndex < cardArticles.size - 1) {
                cardCurrentIndex++
                showCardAt(cardCurrentIndex)
            }
        }

        doneButton.setOnClickListener {
            val article = cardArticles.getOrNull(cardCurrentIndex) ?: return@setOnClickListener
            // Позначаємо всі позиції цього артикулу як знайдені
            salesResults.forEachIndexed { i, result ->
                if (result.article == article) checkedItems.add(i)
            }
            salesAdapter.notifyDataSetChanged()
            // Переходимо до наступного
            if (cardCurrentIndex + 1 < cardArticles.size) {
                cardCurrentIndex++
                showCardAt(cardCurrentIndex)
            } else {
                updateStatus()
                Toast.makeText(requireContext(), "✓ Всі артикули переглянуто!", Toast.LENGTH_LONG).show()
                switchToListMode()
            }
            updateStatus()
        }

        GoogleSheetsSync.addListener(sheetsUpdateListener)
    }

    override fun onResume() {
        super.onResume()
        if (salesResults.isNotEmpty()) updateCellsFromSheets()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        GoogleSheetsSync.removeListener(sheetsUpdateListener)
    }

    // ────────────────────────────────────────────────────────────────
    // Перемикання режимів
    // ────────────────────────────────────────────────────────────────

    private fun switchToCardMode() {
        isCardMode = true
        loadSizesFromPrefs()
        cardArticles.clear()
        cardArticles.addAll(salesResults.map { it.article }.distinct())

        // Починаємо з першого непозначеного артикулу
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
        cardImageContainer.visibility = View.GONE
        updateStatus()
        salesAdapter.notifyDataSetChanged()
    }

    private fun showCardAt(index: Int) {
        val article = cardArticles.getOrNull(index) ?: return

        // Лічильник
        cardCounterTextView.text = "${index + 1} / ${cardArticles.size}"

        // Артикул і комірка (з Google Sheets)
        cardArticleTextView.text = article
        val cell = GoogleSheetsSync.getCellForArticle(article)
            ?: salesResults.firstOrNull { it.article == article }?.cellId ?: ""
        cardCellTextView.text = cell.ifEmpty { "—" }

        // Розмір і кількість з файлу продажів
        val salesForArticle = salesResults.filter { it.article == article }
        val salesSizes = salesForArticle
            .filter { it.size.isNotEmpty() }
            .sortedWith(compareBy { getSizeOrder(it.size) })
            .joinToString(", ") { it.size }
        cardSalesSizeTextView.text = salesSizes.ifEmpty { "—" }
        val qty = salesForArticle.sumOf { it.count }
        cardSalesQtyTextView.text = "$qty шт"
        cardSalesQtyTextView.setTextColor(
            if (qty >= 2) Color.RED else Color.BLACK
        )

        // Розміри
        cardSizesLayout.removeAllViews()
        val sizes = getSizesForArticle(article)
        val sortedSizes = sizes.sortedWith(compareBy { getSizeOrder(it.size) })
        for (sizeItem in sortedSizes) addCardSizeRow(sizeItem.size, sizeItem.quantity)

        // Картинка
        loadCardImage(article)

        updateStatus()
    }

    // ────────────────────────────────────────────────────────────────
    // Розміри
    // ────────────────────────────────────────────────────────────────

    private fun getSizesForArticle(article: String): List<SizeItem> {
        // Точний збіг
        articleToSizes[article]?.let { if (it.isNotEmpty()) return it }

        // Нормалізований збіг (відкидаємо суфікс кольору)
        val normalized = normalizeArticleForSearch(article)
        articleToSizes[normalized]?.let { if (it.isNotEmpty()) return it }

        // Частковий збіг
        articleToSizes.entries.firstOrNull { (key, _) ->
            normalizeArticleForSearch(key).contains(normalized, ignoreCase = true) ||
            normalized.contains(normalizeArticleForSearch(key), ignoreCase = true)
        }?.value?.let { if (it.isNotEmpty()) return it }

        // Фолбек — агрегуємо розміри з файлу продажів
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
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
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
            text = size
            textSize = 24f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        rowLayout.addView(TextView(requireContext()).apply {
            text = "$quantity шт"
            textSize = 24f
        })

        cardSizesLayout.addView(rowLayout)
    }

    private fun getSizeOrder(size: String): Double {
        return when (size.uppercase()) {
            "XXS" -> 1.0; "XS" -> 2.0; "S" -> 3.0; "M" -> 4.0
            "L" -> 5.0; "XL" -> 6.0; "XXL" -> 7.0; "XXXL" -> 8.0
            else -> size.toDoubleOrNull()?.let { it + 1000.0 } ?: 9999.0
        }
    }

    // ────────────────────────────────────────────────────────────────
    // Картинки
    // ────────────────────────────────────────────────────────────────

    private fun loadCardImage(article: String) {
        cardImageContainer.visibility = View.GONE
        imageUrls = emptyList()
        currentImageIndex = 0

        imageUrlCache[article]?.let { cached ->
            showCardImageUrls(cached)
            return
        }

        thread {
            try {
                val query = Uri.encode(article)
                val connection = URL("https://www.bing.com/images/async?q=$query&first=1&count=10").openConnection()
                connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                connection.connectTimeout = 4000
                connection.readTimeout = 4000

                val inputStream = connection.getInputStream()
                val buffer = ByteArray(150_000)
                var totalRead = 0
                while (totalRead < buffer.size) {
                    val n = inputStream.read(buffer, totalRead, buffer.size - totalRead)
                    if (n == -1) break
                    totalRead += n
                }
                inputStream.close()
                val html = String(buffer, 0, totalRead)

                val regex = Regex("""&quot;murl&quot;:&quot;(https://[^&]+)""")
                val urls = regex.findAll(html).map { it.groupValues[1] }.toList()

                if (urls.isNotEmpty()) imageUrlCache[article] = urls

                activity?.runOnUiThread {
                    if (urls.isNotEmpty() && isAdded) showCardImageUrls(urls)
                }
            } catch (_: Exception) {}
        }
    }

    private fun showCardImageUrls(urls: List<String>) {
        imageUrls = urls
        val size = resources.displayMetrics.widthPixels - (32 * resources.displayMetrics.density).toInt()
        cardImageContainer.layoutParams = cardImageContainer.layoutParams.apply { height = size }
        cardImageContainer.visibility = View.VISIBLE
        loadCardImageAtIndex(0)
    }

    private fun loadCardImageAtIndex(index: Int) {
        if (!isAdded || imageUrls.isEmpty() || index >= imageUrls.size) {
            cardImageProgress.visibility = View.GONE
            return
        }
        currentImageIndex = index
        cardImageProgress.visibility = View.VISIBLE
        Glide.with(this)
            .load(imageUrls[index])
            .listener(object : RequestListener<Drawable> {
                override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean): Boolean {
                    cardImageView.post { loadCardImageAtIndex(index + 1) }
                    return true
                }
                override fun onResourceReady(resource: Drawable, model: Any, target: Target<Drawable>, dataSource: DataSource, isFirstResource: Boolean): Boolean {
                    cardImageProgress.visibility = View.GONE
                    return false
                }
            })
            .into(cardImageView)
    }

    // ────────────────────────────────────────────────────────────────
    // Існуючий функціонал (список)
    // ────────────────────────────────────────────────────────────────

    private fun updateCellsFromSheets() {
        val sheetsMap = GoogleSheetsSync.articleToCell
        if (sheetsMap.isEmpty()) return

        var hasChanges = false
        val updatedResults = salesResults.map { result ->
            val base = normalizeArticleForSearch(result.article)
            var newCell = sheetsMap[result.article] ?: sheetsMap[base]
            if (newCell == null) {
                for ((stored, cellId) in sheetsMap) {
                    if (stored.contains(base, ignoreCase = true) ||
                        normalizeArticleForSearch(stored).contains(base, ignoreCase = true)) {
                        newCell = cellId; break
                    }
                }
            }
            val updated = newCell ?: ""
            if (updated != result.cellId) { hasChanges = true; SaleResult(result.article, result.size, updated, result.count) }
            else result
        }
        if (hasChanges) {
            salesResults.clear()
            salesResults.addAll(updatedResults)
            salesResults.sortWith(compareBy({ extractLetters(it.cellId) }, { extractNumbers(it.cellId) }))
            activity?.runOnUiThread { salesAdapter.notifyDataSetChanged() }
        }
    }

    private fun showEditDialog(position: Int) {
        val result = salesResults[position]
        AlertDialog.Builder(requireContext())
            .setTitle(result.article)
            .setItems(arrayOf("✏️ Редагувати", "🗑️ Видалити зі списку")) { _, which ->
                when (which) {
                    0 -> if (result.cellId.isNotEmpty()) openCell(result.cellId, result.article)
                         else Toast.makeText(requireContext(), "Комірку не знайдено", Toast.LENGTH_SHORT).show()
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
        if (isCardMode) {
            cardCounterTextView.text = "${cardCurrentIndex + 1} / ${cardArticles.size}"
        }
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

    private fun openFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        }
        startActivityForResult(intent, PICK_EXCEL_FILE)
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
                val articlesToFind = mutableListOf<Pair<String, String>>()

                for (i in 1 until sheet.physicalNumberOfRows) {
                    val row = sheet.getRow(i) ?: continue
                    val article = row.getCell(0)?.toString()?.trim() ?: continue
                    val size = row.getCell(1)?.toString()?.trim() ?: ""
                    if (article.isNotEmpty()) articlesToFind.add(Pair(article, size))
                    if (i % 50 == 0) {
                        val progress = (i * 100) / sheet.physicalNumberOfRows
                        activity?.runOnUiThread { loadingTextView.text = "Читання файлу... $progress%" }
                    }
                }
                workbook.close(); inputStream?.close()
                activity?.runOnUiThread { loadingTextView.text = "Пошук артикулів у комірках..." }
                searchArticlesInCells(articlesToFind)
            } catch (e: Exception) {
                activity?.runOnUiThread {
                    hideLoading()
                    statusTextView.text = "Помилка завантаження файлу"
                    Toast.makeText(requireContext(), "Помилка: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun searchArticlesInCells(articlesToFind: List<Pair<String, String>>) {
        salesResults.clear()
        val sheetsMap = GoogleSheetsSync.articleToCell

        // Групуємо за (артикул, розмір) і рахуємо кількість
        val grouped = mutableMapOf<Pair<String, String>, Int>()
        for ((article, size) in articlesToFind) {
            val key = Pair(article, size)
            grouped[key] = (grouped[key] ?: 0) + 1
        }

        for ((key, count) in grouped) {
            val (article, size) = key
            val base = normalizeArticleForSearch(article)
            var foundCellId: String? = sheetsMap[article] ?: sheetsMap[base]
            if (foundCellId == null) {
                for ((stored, cellId) in sheetsMap) {
                    if (stored.contains(base, ignoreCase = true) ||
                        normalizeArticleForSearch(stored).contains(base, ignoreCase = true)) {
                        foundCellId = cellId; break
                    }
                }
            }
            // Пропускаємо артикули без ячейки
            if (!foundCellId.isNullOrEmpty()) {
                salesResults.add(SaleResult(article, size, foundCellId, count))
            }
        }

        salesResults.sortWith(compareBy({ extractLetters(it.cellId) }, { extractNumbers(it.cellId) }))
        activity?.runOnUiThread {
            hideLoading()
            updateStatus()
            salesAdapter.notifyDataSetChanged()
        }
    }

    private fun normalizeArticleForSearch(article: String): String {
        val parts = article.split(".")
        return if (parts.size > 3 && parts.last().matches(Regex("^[A-Z]{1,3}$"))) parts.dropLast(1).joinToString(".") else article
    }

    private fun extractLetters(cellId: String) = cellId.filter { it.isLetter() }.uppercase()
    private fun extractNumbers(cellId: String) = cellId.filter { it.isDigit() }.toIntOrNull() ?: 0

    private fun openCell(cellId: String, highlightArticle: String) {
        val intent = Intent(requireContext(), CellActivity::class.java)
        intent.putExtra("CELL_ID", cellId)
        intent.putExtra("HIGHLIGHT_ARTICLE", highlightArticle)
        startActivity(intent)
    }

    private fun showLoading(message: String) { loadingTextView.text = message; loadingOverlay.visibility = View.VISIBLE }
    private fun hideLoading() { loadingOverlay.visibility = View.GONE }

    // ────────────────────────────────────────────────────────────────
    // Адаптер списку
    // ────────────────────────────────────────────────────────────────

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
            view.findViewById<TextView>(R.id.quantityTextView)?.text = "${result.count} шт"
            view.findViewById<TextView>(R.id.cellTextView)?.apply {
                text = result.cellId
                setTextColor(Color.parseColor("#388E3C"))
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
