package com.example.warehouseapp

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

class SizeGridFragment : Fragment() {

    private lateinit var searchEditText: EditText
    private lateinit var keyboardButton: ImageButton
    private lateinit var loadExcelButton: ImageButton
    private lateinit var menuButton: ImageButton
    private lateinit var articleValueTextView: TextView
    private lateinit var articleNameTextView: TextView
    private lateinit var articleNameContainer: LinearLayout
    private lateinit var cellValueTextView: TextView
    private lateinit var sizesLayout: LinearLayout
    private lateinit var totalTextView: TextView
    private lateinit var statusTextView: TextView
    private lateinit var subsortButton: Button
    private lateinit var priceContainer: LinearLayout
    private lateinit var priceFullTextView: TextView
    private lateinit var priceDiscountTextView: TextView

    companion object {
        const val PREFS_NAME = "SizeGridPrefs"
        const val EXCEL_DATA = "excel_data"
        const val SUBSORT_DATA = "subsort_data"
        const val EXCEL_FILE_NAME = "excel_file_name"
        const val SIZE_COMMENTS_KEY = "size_comments"
    }

    data class SubsortItem(
        val article: String,
        val size: String,
        var quantity: Int,
        var cell: String,
        var comment: String = "",
        var isDone: Boolean = false
    )

    private val barcodeToArticle = mutableMapOf<String, String>()
    private val articleToSizes = mutableMapOf<String, MutableList<SizeItem>>()
    private val articleToPrices = mutableMapOf<String, Pair<String, String>>()
    private val articleToName = mutableMapOf<String, String>()
    // article+size -> comment
    private val sizeComments = mutableMapOf<String, String>()
    private var currentArticle: String = ""
    private var currentCell: String = ""
    private var currentCells: List<String> = emptyList()

    private val PICK_EXCEL_FILE = 2

    data class SizeItem(val size: String, val quantity: Int)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_size_grid, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        searchEditText = view.findViewById(R.id.searchEditText)
        keyboardButton = view.findViewById(R.id.keyboardButton)
        loadExcelButton = view.findViewById(R.id.loadExcelButton)
        menuButton = view.findViewById(R.id.menuButton)
        articleValueTextView = view.findViewById(R.id.articleValueTextView)
        articleNameTextView = view.findViewById(R.id.articleNameTextView)
        articleNameContainer = view.findViewById(R.id.articleNameContainer)
        cellValueTextView = view.findViewById(R.id.cellValueTextView)
        sizesLayout = view.findViewById(R.id.sizesLayout)
        totalTextView = view.findViewById(R.id.totalTextView)
        statusTextView = view.findViewById(R.id.statusTextView)
        subsortButton = view.findViewById(R.id.subsortButton)
        priceContainer = view.findViewById(R.id.priceContainer)
        priceFullTextView = view.findViewById(R.id.priceFullTextView)
        priceDiscountTextView = view.findViewById(R.id.priceDiscountTextView)

        loadSavedDatabase()
        loadSizeComments()

        activity?.intent?.let { intent ->
            if (intent.getBooleanExtra("OPEN_SIZE_GRID", false)) {
                intent.getStringExtra("SEARCH_ARTICLE")?.let { article ->
                    searchByBarcodeOrArticle(article)
                }
                intent.removeExtra("OPEN_SIZE_GRID")
                intent.removeExtra("SEARCH_ARTICLE")
            }
        }

        menuButton.setOnClickListener { (activity as? MainActivity)?.openDrawer() }
        keyboardButton.setOnClickListener { showKeyboard() }
        loadExcelButton.setOnClickListener { openFilePicker() }
        subsortButton.setOnClickListener { startActivity(Intent(requireContext(), SubsortActivity::class.java)) }

        searchEditText.setOnEditorActionListener { _, _, _ ->
            val input = searchEditText.text.toString().trim()
            if (input.isNotEmpty()) {
                searchByBarcodeOrArticle(input)
                searchEditText.text.clear()
                hideKeyboard()
            }
            true
        }

        articleValueTextView.setOnLongClickListener {
            if (currentArticle.isNotEmpty()) showArticleOptionsDialog(currentArticle)
            true
        }

        cellValueTextView.setOnClickListener {
            when {
                currentCells.size == 1 -> openCell(currentCells[0], currentArticle)
                currentCells.size > 1 -> {
                    AlertDialog.Builder(requireContext())
                        .setTitle("Оберіть комірку")
                        .setItems(currentCells.toTypedArray()) { _, which ->
                            openCell(currentCells[which], currentArticle)
                        }.show()
                }
            }
        }

        searchEditText.showSoftInputOnFocus = false
        searchEditText.requestFocus()

        GoogleSheetsSync.addListener(sheetsUpdateListener)
    }

    private val sheetsUpdateListener = {
        if (currentArticle.isNotEmpty()) {
            val freshCell = GoogleSheetsSync.getCellForArticle(currentArticle)
            if (freshCell != null && freshCell != currentCell) {
                currentCell = freshCell
                cellValueTextView.text = freshCell
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideKeyboard()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        GoogleSheetsSync.removeListener(sheetsUpdateListener)
    }

    // --- Коментарі до розмірів ---

    private fun sizeCommentKey(article: String, size: String) = "$article::$size"

    private fun loadSizeComments() {
        try {
            sizeComments.clear()
            val prefs = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val jsonString = prefs.getString(SIZE_COMMENTS_KEY, null) ?: return
            val json = JSONObject(jsonString)
            json.keys().forEach { key -> sizeComments[key] = json.getString(key) }
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun saveSizeComments() {
        try {
            val json = JSONObject()
            sizeComments.forEach { (key, value) -> json.put(key, value) }
            requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(SIZE_COMMENTS_KEY, json.toString()).apply()
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun showSizeCommentDialog(article: String, size: String) {
        val key = sizeCommentKey(article, size)
        val currentComment = sizeComments[key] ?: ""
        val input = EditText(requireContext()).apply {
            setText(currentComment)
            hint = "Коментар до розміру $size"
        }
        AlertDialog.Builder(requireContext())
            .setTitle("$article — $size")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                val comment = input.text.toString().trim()
                if (comment.isEmpty()) sizeComments.remove(key)
                else sizeComments[key] = comment
                saveSizeComments()
                // Оновлюємо відображення
                if (currentArticle == article) showArticleInfo(article)
            }
            .setNegativeButton("Скасувати", null)
            .apply {
                if (currentComment.isNotEmpty()) {
                    setNeutralButton("Видалити коментар") { _, _ ->
                        sizeComments.remove(key)
                        saveSizeComments()
                        if (currentArticle == article) showArticleInfo(article)
                    }
                }
            }
            .show()
    }

    // --- Решта методів ---

    private fun showArticleOptionsDialog(article: String) {
        val options = arrayOf("📋 Скопіювати артикул", "📦 Знайти комірку", "📐 Розмірна сітка", "🌐 Знайти в інтернеті")
        AlertDialog.Builder(requireContext())
            .setTitle(article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> copyToClipboard(article)
                    1 -> if (currentCell.isNotEmpty() && currentCell != "—") openCell(currentCell, article) else findAndOpenCell(article)
                    2 -> searchByBarcodeOrArticle(article)
                    3 -> searchInInternet(article)
                }
            }.show()
    }

    private fun copyToClipboard(text: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("article", text))
        Toast.makeText(requireContext(), "✓ Скопійовано: $text", Toast.LENGTH_SHORT).show()
    }

    private fun searchInInternet(article: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${normalizeArticleForSearch(article)}")))
    }

    private fun findAndOpenCell(article: String) {
        FirebaseManager.findCellsWithArticle(article) { cells ->
            activity?.runOnUiThread {
                if (cells.isEmpty()) Toast.makeText(requireContext(), "Комірку не знайдено", Toast.LENGTH_SHORT).show()
                else openCell(cells.keys.first(), article)
            }
        }
    }

    private fun openCell(cellId: String, highlightArticle: String) {
        val intent = Intent(requireContext(), CellActivity::class.java)
        intent.putExtra("CELL_ID", cellId)
        intent.putExtra("HIGHLIGHT_ARTICLE", highlightArticle)
        startActivity(intent)
    }

    private fun openFilePicker() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.ms-excel"
            ))
        }, PICK_EXCEL_FILE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_EXCEL_FILE && resultCode == Activity.RESULT_OK) {
            data?.data?.let { uri -> loadExcelFile(uri) }
        }
    }

    private fun getFileName(uri: Uri): String {
        var name = "невідомий файл"
        requireContext().contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index >= 0) name = cursor.getString(index)
            }
        }
        return name
    }

    private fun loadExcelFile(uri: Uri) {
        try {
            val fileName = getFileName(uri)
            statusTextView.text = "Завантаження..."
            val inputStream: InputStream? = requireContext().contentResolver.openInputStream(uri)
            val workbook = WorkbookFactory.create(inputStream)
            val sheet = workbook.getSheetAt(0)

            barcodeToArticle.clear()
            articleToSizes.clear()
            articleToPrices.clear()
            articleToName.clear()

            for (i in 1 until sheet.physicalNumberOfRows) {
                val row = sheet.getRow(i) ?: continue
                var barcode = row.getCell(0)?.toString()?.trim() ?: continue
                val article = row.getCell(1)?.toString()?.trim() ?: ""
                val size = row.getCell(2)?.toString()?.trim() ?: ""
                val name = row.getCell(3)?.toString()?.trim() ?: ""
                val quantity = row.getCell(4)?.numericCellValue?.toInt() ?: 0
                val fullPrice = row.getCell(5)?.toString()?.trim() ?: ""
                val discountPrice = row.getCell(6)?.toString()?.trim() ?: ""

                if (barcode.isNotEmpty() && article.isNotEmpty()) {
                    barcode = normalizeBarcode(barcode)
                    barcodeToArticle[barcode] = article

                    val existingSizes = articleToSizes.getOrPut(article) { mutableListOf() }
                    val existingSize = existingSizes.find { it.size == size }
                    if (existingSize != null) {
                        existingSizes.remove(existingSize)
                        existingSizes.add(SizeItem(size, existingSize.quantity + quantity))
                    } else {
                        existingSizes.add(SizeItem(size, quantity))
                    }

                    if (!articleToPrices.containsKey(article) && (fullPrice.isNotEmpty() || discountPrice.isNotEmpty())) {
                        articleToPrices[article] = Pair(fullPrice, discountPrice)
                    }

                    if (!articleToName.containsKey(article) && name.isNotEmpty()) {
                        articleToName[article] = name.split(" ").firstOrNull() ?: name
                    }
                }
            }

            workbook.close(); inputStream?.close()
            requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(EXCEL_FILE_NAME, fileName).apply()
            statusTextView.text = "Завантажено файл: $fileName"
            Toast.makeText(requireContext(), "Файл успішно завантажено!", Toast.LENGTH_SHORT).show()
            saveDatabase()
            saveBarcodeToSizeMapping()
        } catch (e: Exception) {
            statusTextView.text = "Помилка завантаження файлу"
            Toast.makeText(requireContext(), "Помилка: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun normalizeBarcode(barcode: String): String {
        var normalized = barcode
        if (normalized.endsWith(".0")) normalized = normalized.dropLast(2)
        if (normalized.startsWith("0") && normalized.length > 1) normalized = normalized.substring(1)
        return normalized
    }

    private fun searchByBarcodeOrArticle(input: String) {
        val normalizedBarcode = normalizeBarcode(input)
        var article = barcodeToArticle[normalizedBarcode]
        if (article == null && articleToSizes.containsKey(input)) article = input
        if (article == null) {
            val normalizedInput = normalizeArticleForSearch(input)
            article = articleToSizes.keys.find {
                it.contains(normalizedInput, ignoreCase = true) ||
                        normalizeArticleForSearch(it).contains(normalizedInput, ignoreCase = true)
            }
        }

        if (article != null) {
            findCellForArticle(article) { cell ->
                currentCell = cell
                showArticleInfo(article)
            }
        } else {
            articleValueTextView.text = "Не знайдено ($input)"
            articleNameContainer.visibility = View.GONE
            cellValueTextView.text = "—"
            sizesLayout.removeAllViews()
            totalTextView.visibility = View.GONE
            priceContainer.visibility = View.GONE
            currentArticle = ""
            currentCell = ""
            currentCells = emptyList()
        }
    }

    private fun findCellForArticle(article: String, callback: (String) -> Unit) {
        val sheetsCell = GoogleSheetsSync.getCellForArticle(article)
        if (sheetsCell != null) {
            currentCells = listOf(sheetsCell)
            callback(sheetsCell)
            return
        }
        FirebaseManager.findCellsWithArticle(article) { cells ->
            val cellList = cells.keys.toList()
            activity?.runOnUiThread {
                currentCells = cellList
                callback(cellList.joinToString(", ").ifEmpty { "" })
            }
        }
    }

    private fun normalizeArticleForSearch(article: String): String {
        val parts = article.split(".")
        return if (parts.size > 3 && parts.last().matches(Regex("^[A-Z]{1,3}$")))
            parts.dropLast(1).joinToString(".") else article
    }

    private fun showArticleInfo(article: String) {
        currentArticle = article
        articleValueTextView.text = article
        cellValueTextView.text = if (currentCell.isNotEmpty()) currentCell else "—"

        val name = articleToName[article]
        if (!name.isNullOrEmpty()) {
            articleNameTextView.text = name
            articleNameContainer.visibility = View.VISIBLE
        } else {
            articleNameContainer.visibility = View.GONE
        }

        val prices = articleToPrices[article]
        if (prices != null && (prices.first.isNotEmpty() || prices.second.isNotEmpty())) {
            priceContainer.visibility = View.VISIBLE
            if (prices.first.isNotEmpty()) {
                priceFullTextView.text = formatPrice(prices.first)
                priceFullTextView.paintFlags = priceFullTextView.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                priceFullTextView.visibility = View.VISIBLE
            } else priceFullTextView.visibility = View.GONE

            if (prices.second.isNotEmpty()) {
                priceDiscountTextView.text = formatPrice(prices.second)
                val lastDigit = prices.second.replace(".0", "").trim().lastOrNull()
                priceDiscountTextView.setTextColor(
                    if (lastDigit == '0') Color.BLACK else Color.RED
                )
                priceDiscountTextView.visibility = View.VISIBLE
            } else priceDiscountTextView.visibility = View.GONE
        } else priceContainer.visibility = View.GONE

        sizesLayout.removeAllViews()
        val sizes = articleToSizes[article]
        if (sizes.isNullOrEmpty()) {
            totalTextView.visibility = View.GONE
            return
        }

        val sortedSizes = sizes.sortedWith(compareBy { getSizeOrder(it.size) })
        sortedSizes.forEach { addSizeRow(article, it.size, it.quantity) }

        val total = sizes.sumOf { it.quantity }
        val sizeCount = sizes.size
        totalTextView.text = "всього — $total одиниць | $sizeCount розмірів"
        totalTextView.visibility = View.VISIBLE
    }

    private fun formatPrice(raw: String): String {
        val cleaned = if (raw.endsWith(".0")) raw.dropLast(2) else raw
        return "$cleaned грн"
    }

    private fun getSizeOrder(size: String): Double = when (size.uppercase()) {
        "XXS" -> 1.0; "XS" -> 2.0; "S" -> 3.0; "M" -> 4.0
        "L" -> 5.0; "XL" -> 6.0; "XXL" -> 7.0; "XXXL" -> 8.0
        else -> size.toDoubleOrNull()?.let { it + 1000.0 } ?: 9999.0
    }

    private fun addSizeRow(article: String, size: String, quantity: Int) {
        val comment = sizeComments[sizeCommentKey(article, size)]

        val backgroundColor = when (size.uppercase()) {
            "S"  -> ContextCompat.getColor(requireContext(), R.color.size_s_yellow)
            "M"  -> ContextCompat.getColor(requireContext(), R.color.size_m_blue)
            "L"  -> ContextCompat.getColor(requireContext(), R.color.size_l_red)
            "XL" -> ContextCompat.getColor(requireContext(), R.color.size_xl_green)
            else -> ContextCompat.getColor(requireContext(), R.color.size_default)
        }

        // Вся плитка — вертикальний контейнер з рамкою
        val tileLayout = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 8, 0, 8) }
            setPadding(16, 16, 16, 16)
            background = GradientDrawable().apply {
                setColor(backgroundColor)
                setStroke(3, ContextCompat.getColor(requireContext(), android.R.color.darker_gray))
                cornerRadius = 8f
            }
            setOnLongClickListener {
                showSizeCommentDialog(article, size)
                true
            }
        }

        // Рядок: розмір / кількість / кнопка +
        val rowLayout = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        rowLayout.addView(TextView(requireContext()).apply {
            text = size; textSize = 24f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        rowLayout.addView(TextView(requireContext()).apply { text = "$quantity шт"; textSize = 24f })
        rowLayout.addView(Button(requireContext()).apply {
            text = "+"; textSize = 24f
            layoutParams = LinearLayout.LayoutParams(80, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(16, 0, 0, 0) }
            setOnClickListener { addItemToSubsort(currentArticle, size, currentCell) }
        })

        tileLayout.addView(rowLayout)

        // Коментар всередині плитки під рядком з розміром
        if (!comment.isNullOrEmpty()) {
            tileLayout.addView(TextView(requireContext()).apply {
                text = "💬 $comment"
                textSize = 13f
                setTextColor(Color.parseColor("#444444"))
                setPadding(4, 8, 4, 0)
            })
        }

        sizesLayout.addView(tileLayout)
    }

    private fun showKeyboard() {
        searchEditText.showSoftInputOnFocus = true
        searchEditText.requestFocus()
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(searchEditText, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(searchEditText.windowToken, 0)
        searchEditText.showSoftInputOnFocus = false
    }

    private fun addItemToSubsort(article: String, size: String, cell: String) {
        if (article.isEmpty()) { Toast.makeText(requireContext(), "Артикул не знайдено", Toast.LENGTH_SHORT).show(); return }
        try {
            val prefs = requireContext().getSharedPreferences("WarehouseAppPrefs", Context.MODE_PRIVATE)
            val savedData = prefs.getString("subsort_data_v3", "") ?: ""
            val items = mutableListOf<SubsortItem>()
            if (savedData.isNotEmpty()) {
                savedData.split("\n").forEach { line ->
                    if (line.isNotEmpty()) {
                        val parts = line.split("|")
                        if (parts.size >= 3) {
                            items.add(SubsortItem(
                                parts[0], parts[1], parts[2].toIntOrNull() ?: 1,
                                if (parts.size >= 4) parts[3] else "",
                                if (parts.size >= 5) parts[4] else "",
                                if (parts.size >= 6) parts[5] == "1" else false
                            ))
                        }
                    }
                }
            }
            var found = false
            for (i in items.indices) {
                if (items[i].article == article && items[i].size == size) {
                    items[i] = items[i].copy(quantity = items[i].quantity + 1, cell = if (items[i].cell.isEmpty()) cell else items[i].cell)
                    found = true; break
                }
            }
            if (!found) items.add(SubsortItem(article, size, 1, cell, "", false))
            val dataBuilder = StringBuilder()
            items.forEach { item -> dataBuilder.append("${item.article}|${item.size}|${item.quantity}|${item.cell}|${item.comment}|${if (item.isDone) "1" else "0"}\n") }
            prefs.edit().putString("subsort_data_v3", dataBuilder.toString()).commit()
            val displayQty = items.find { it.article == article && it.size == size }?.quantity ?: 1
            Toast.makeText(requireContext(), "✓ Додано: $article ($size) x$displayQty", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Помилка: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun saveBarcodeToSizeMapping() {
        try {
            val prefs = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val jsonString = prefs.getString(EXCEL_DATA, null) ?: return
            val json = JSONObject(jsonString)
            val barcodeToArticle = json.optJSONObject("barcodeToArticle") ?: return
            val articleToSizesJson = json.optJSONObject("articleToSizes") ?: return

            val barcodeToSize = JSONObject()
            barcodeToArticle.keys().forEach { barcode ->
                val article = barcodeToArticle.getString(barcode)
                val sizesArray = articleToSizesJson.optJSONArray(article)
                if (sizesArray != null && sizesArray.length() > 0) {
                    barcodeToSize.put(barcode, sizesArray.getJSONObject(0).getString("size"))
                }
            }
            prefs.edit().putString("excel_data_barcode_size", barcodeToSize.toString()).apply()
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun saveDatabase() {
        try {
            val json = JSONObject()
            val barcodeJson = JSONObject()
            barcodeToArticle.forEach { (barcode, article) -> barcodeJson.put(barcode, article) }
            json.put("barcodeToArticle", barcodeJson)

            val articleJson = JSONObject()
            articleToSizes.forEach { (article, sizes) ->
                val sizesArray = JSONArray()
                sizes.forEach { sizeItem ->
                    sizesArray.put(JSONObject().apply { put("size", sizeItem.size); put("quantity", sizeItem.quantity) })
                }
                articleJson.put(article, sizesArray)
            }
            json.put("articleToSizes", articleJson)

            val pricesJson = JSONObject()
            articleToPrices.forEach { (article, prices) ->
                pricesJson.put(article, JSONObject().apply { put("full", prices.first); put("discount", prices.second) })
            }
            json.put("articleToPrices", pricesJson)

            val namesJson = JSONObject()
            articleToName.forEach { (article, name) -> namesJson.put(article, name) }
            json.put("articleToName", namesJson)

            requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(EXCEL_DATA, json.toString()).apply()
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun loadSavedDatabase() {
        try {
            barcodeToArticle.clear(); articleToSizes.clear(); articleToPrices.clear(); articleToName.clear()
            val prefs = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val jsonString = prefs.getString(EXCEL_DATA, null)
            if (jsonString.isNullOrEmpty()) { statusTextView.text = "Файл не завантажено"; return }

            val json = JSONObject(jsonString)
            json.getJSONObject("barcodeToArticle").keys().forEach { key ->
                barcodeToArticle[key] = json.getJSONObject("barcodeToArticle").getString(key)
            }
            json.getJSONObject("articleToSizes").keys().forEach { key ->
                val sizesArray = json.getJSONObject("articleToSizes").getJSONArray(key)
                val sizesList = mutableListOf<SizeItem>()
                for (i in 0 until sizesArray.length()) {
                    val obj = sizesArray.getJSONObject(i)
                    sizesList.add(SizeItem(obj.getString("size"), obj.getInt("quantity")))
                }
                articleToSizes[key] = sizesList
            }
            if (json.has("articleToPrices")) {
                val pricesJson = json.getJSONObject("articleToPrices")
                pricesJson.keys().forEach { key ->
                    val obj = pricesJson.getJSONObject(key)
                    articleToPrices[key] = Pair(obj.optString("full", ""), obj.optString("discount", ""))
                }
            }
            if (json.has("articleToName")) {
                val namesJson = json.getJSONObject("articleToName")
                namesJson.keys().forEach { key -> articleToName[key] = namesJson.getString(key) }
            }
            val savedFileName = prefs.getString(EXCEL_FILE_NAME, null)
            statusTextView.text = if (savedFileName != null) "Завантажено файл: $savedFileName" else "Файл не завантажено"
        } catch (e: Exception) { statusTextView.text = "Помилка завантаження бази" }
    }
}