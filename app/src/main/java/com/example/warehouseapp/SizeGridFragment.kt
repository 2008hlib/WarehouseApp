package com.example.warehouseapp

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
    private lateinit var cellValueTextView: TextView
    private lateinit var sizesLayout: LinearLayout
    private lateinit var statusTextView: TextView
    private lateinit var subsortButton: Button

    companion object {
        const val PREFS_NAME = "SizeGridPrefs"
        const val EXCEL_DATA = "excel_data"
        const val SUBSORT_DATA = "subsort_data"
        const val EXCEL_FILE_NAME = "excel_file_name"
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
    private var currentArticle: String = ""
    private var currentCell: String = ""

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
        cellValueTextView = view.findViewById(R.id.cellValueTextView)
        sizesLayout = view.findViewById(R.id.sizesLayout)
        statusTextView = view.findViewById(R.id.statusTextView)
        subsortButton = view.findViewById(R.id.subsortButton)

        loadSavedDatabase()

        activity?.intent?.let { intent ->
            if (intent.getBooleanExtra("OPEN_SIZE_GRID", false)) {
                intent.getStringExtra("SEARCH_ARTICLE")?.let { article ->
                    searchByBarcodeOrArticle(article)
                }
                intent.removeExtra("OPEN_SIZE_GRID")
                intent.removeExtra("SEARCH_ARTICLE")
            }
        }

        menuButton.setOnClickListener {
            (activity as? MainActivity)?.openDrawer()
        }

        keyboardButton.setOnClickListener {
            showKeyboard()
        }

        loadExcelButton.setOnClickListener {
            openFilePicker()
        }

        subsortButton.setOnClickListener {
            startActivity(Intent(requireContext(), SubsortActivity::class.java))
        }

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
            if (currentArticle.isNotEmpty()) {
                showArticleOptionsDialog(currentArticle)
            }
            true
        }

        cellValueTextView.setOnClickListener {
            if (currentCell.isNotEmpty() && currentCell != "—") {
                openCell(currentCell, currentArticle)
            }
        }

        searchEditText.showSoftInputOnFocus = false
        searchEditText.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        searchEditText.requestFocus()
        hideKeyboard()
    }

    private fun showArticleOptionsDialog(article: String) {
        val options = arrayOf(
            "📋 Скопіювати артикул",
            "📦 Знайти комірку",
            "📐 Розмірна сітка",
            "🌐 Знайти в інтернеті"
        )

        AlertDialog.Builder(requireContext())
            .setTitle(article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> copyToClipboard(article)
                    1 -> {
                        if (currentCell.isNotEmpty() && currentCell != "—") {
                            openCell(currentCell, article)
                        } else {
                            findAndOpenCell(article)
                        }
                    }
                    2 -> searchByBarcodeOrArticle(article)
                    3 -> searchInInternet(article)
                }
            }
            .show()
    }

    private fun copyToClipboard(text: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("article", text)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(requireContext(), "✓ Скопійовано: $text", Toast.LENGTH_SHORT).show()
    }

    private fun searchInInternet(article: String) {
        val normalizedArticle = normalizeArticleForSearch(article)
        val url = "https://www.google.com/search?q=$normalizedArticle"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        startActivity(intent)
    }

    private fun findAndOpenCell(article: String) {
        FirebaseManager.findCellsWithArticle(article) { cells ->
            activity?.runOnUiThread {
                if (cells.isEmpty()) {
                    Toast.makeText(requireContext(), "Комірку не знайдено", Toast.LENGTH_SHORT).show()
                } else {
                    openCell(cells.keys.first(), article)
                }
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
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES, arrayOf(
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", // xlsx
                    "application/vnd.ms-excel" // xls
                )
            )
        }
        startActivityForResult(intent, PICK_EXCEL_FILE)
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
            var loadedRows = 0

            for (i in 1 until sheet.physicalNumberOfRows) {
                val row = sheet.getRow(i) ?: continue

                var barcode = row.getCell(0)?.toString()?.trim() ?: continue
                val article = row.getCell(1)?.toString()?.trim() ?: ""
                val size = row.getCell(2)?.toString()?.trim() ?: ""
                val quantity = row.getCell(3)?.numericCellValue?.toInt() ?: 0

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

                    loadedRows++
                }
            }

            workbook.close()
            inputStream?.close()

            // Сохраняем имя файла
            requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(EXCEL_FILE_NAME, fileName).apply()

            statusTextView.text = "Завантажено файл: $fileName"
            Toast.makeText(requireContext(), "Файл успішно завантажено!", Toast.LENGTH_SHORT).show()

            saveDatabase()

        } catch (e: Exception) {
            statusTextView.text = "Помилка завантаження файлу"
            Toast.makeText(requireContext(), "Помилка: ${e.message}", Toast.LENGTH_LONG).show()
            e.printStackTrace()
        }
    }

    private fun normalizeBarcode(barcode: String): String {
        var normalized = barcode
        if (normalized.endsWith(".0")) {
            normalized = normalized.dropLast(2)
        }
        if (normalized.startsWith("0") && normalized.length > 1) {
            normalized = normalized.substring(1)
        }
        return normalized
    }

    private fun searchByBarcodeOrArticle(input: String) {
        val normalizedBarcode = normalizeBarcode(input)
        var article = barcodeToArticle[normalizedBarcode]

        if (article == null && articleToSizes.containsKey(input)) {
            article = input
        }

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
            cellValueTextView.text = "—"
            sizesLayout.removeAllViews()
            currentArticle = ""
            currentCell = ""
        }
    }

    private fun findCellForArticle(article: String, callback: (String) -> Unit) {
        FirebaseManager.findCellsWithArticle(article) { cells ->
            val cell = cells.keys.firstOrNull() ?: ""
            activity?.runOnUiThread {
                callback(cell)
            }
        }
    }

    private fun normalizeArticleForSearch(article: String): String {
        val parts = article.split(".")
        return if (parts.size > 3 && parts.last().matches(Regex("^[A-Z]{1,3}$"))) {
            parts.dropLast(1).joinToString(".")
        } else article
    }

    private fun showArticleInfo(article: String) {
        val sizes = articleToSizes[article]

        if (sizes.isNullOrEmpty()) {
            articleValueTextView.text = article
            cellValueTextView.text = if (currentCell.isNotEmpty()) currentCell else "—"
            sizesLayout.removeAllViews()
            currentArticle = article
            return
        }

        val sortedSizes = sizes.sortedWith(compareBy { getSizeOrder(it.size) })
        currentArticle = article

        articleValueTextView.text = article
        cellValueTextView.text = if (currentCell.isNotEmpty()) currentCell else "—"
        sizesLayout.removeAllViews()

        for (sizeItem in sortedSizes) {
            addSizeRow(sizeItem.size, sizeItem.quantity)
        }
    }

    private fun getSizeOrder(size: String): Double {
        return when (size.uppercase()) {
            "XXS" -> 1.0; "XS" -> 2.0; "S" -> 3.0; "M" -> 4.0
            "L" -> 5.0; "XL" -> 6.0; "XXL" -> 7.0; "XXXL" -> 8.0
            else -> size.toDoubleOrNull()?.let { it + 1000.0 } ?: 9999.0
        }
    }

    private fun addSizeRow(size: String, quantity: Int) {
        val rowLayout = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 8, 0, 8) }
            setPadding(16, 24, 16, 24)
        }

        val backgroundColor = when (size.uppercase()) {
            "S" -> ContextCompat.getColor(requireContext(), R.color.size_s_yellow)
            "M" -> ContextCompat.getColor(requireContext(), R.color.size_m_blue)
            "L" -> ContextCompat.getColor(requireContext(), R.color.size_l_red)
            "XL" -> ContextCompat.getColor(requireContext(), R.color.size_xl_green)
            else -> ContextCompat.getColor(requireContext(), R.color.size_default)
        }

        val bgDrawable = GradientDrawable().apply {
            setColor(backgroundColor)
            setStroke(3, ContextCompat.getColor(requireContext(), android.R.color.darker_gray))
            cornerRadius = 8f
        }
        rowLayout.background = bgDrawable

        val sizeTextView = TextView(requireContext()).apply {
            text = size
            textSize = 24f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val quantityTextView = TextView(requireContext()).apply {
            text = "$quantity шт"
            textSize = 24f
        }

        val addButton = Button(requireContext()).apply {
            text = "+"
            textSize = 24f
            layoutParams = LinearLayout.LayoutParams(80, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(16, 0, 0, 0)
            }
            setOnClickListener { addItemToSubsort(currentArticle, size, currentCell) }
        }

        rowLayout.addView(sizeTextView)
        rowLayout.addView(quantityTextView)
        rowLayout.addView(addButton)
        sizesLayout.addView(rowLayout)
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
        if (article.isEmpty()) {
            Toast.makeText(requireContext(), "Артикул не знайдено", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val prefs = requireContext().getSharedPreferences("WarehouseAppPrefs", Context.MODE_PRIVATE)
            val savedData = prefs.getString("subsort_data_v3", "") ?: ""
            val items = mutableListOf<SubsortItem>()

            if (savedData.isNotEmpty()) {
                savedData.split("\n").forEach { line ->
                    if (line.isNotEmpty()) {
                        val parts = line.split("|")
                        if (parts.size >= 3) {
                            val art = parts[0]
                            val sz = parts[1]
                            val qty = parts[2].toIntOrNull() ?: 1
                            val cl = if (parts.size >= 4) parts[3] else ""
                            val cmt = if (parts.size >= 5) parts[4] else ""
                            val done = if (parts.size >= 6) parts[5] == "1" else false
                            items.add(SubsortItem(art, sz, qty, cl, cmt, done))
                        }
                    }
                }
            }

            var found = false
            for (i in items.indices) {
                if (items[i].article == article && items[i].size == size) {
                    items[i] = items[i].copy(
                        quantity = items[i].quantity + 1,
                        cell = if (items[i].cell.isEmpty()) cell else items[i].cell
                    )
                    found = true
                    break
                }
            }

            if (!found) {
                items.add(SubsortItem(article, size, 1, cell, "", false))
            }

            val dataBuilder = StringBuilder()
            items.forEach { item ->
                val doneFlag = if (item.isDone) "1" else "0"
                dataBuilder.append("${item.article}|${item.size}|${item.quantity}|${item.cell}|${item.comment}|$doneFlag\n")
            }

            prefs.edit()
                .putString("subsort_data_v3", dataBuilder.toString())
                .commit()

            val displayQty = items.find { it.article == article && it.size == size }?.quantity ?: 1
            Toast.makeText(requireContext(), "✓ Додано: $article ($size) x$displayQty", Toast.LENGTH_SHORT).show()

        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Помилка: ${e.message}", Toast.LENGTH_LONG).show()
            e.printStackTrace()
        }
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
                    val sizeObj = JSONObject()
                    sizeObj.put("size", sizeItem.size)
                    sizeObj.put("quantity", sizeItem.quantity)
                    sizesArray.put(sizeObj)
                }
                articleJson.put(article, sizesArray)
            }
            json.put("articleToSizes", articleJson)

            requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(EXCEL_DATA, json.toString()).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun loadSavedDatabase() {
        try {
            barcodeToArticle.clear()
            articleToSizes.clear()

            val prefs = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val jsonString = prefs.getString(EXCEL_DATA, null)

            if (jsonString.isNullOrEmpty()) {
                statusTextView.text = "Файл не завантажено"
                return
            }

            val json = JSONObject(jsonString)

            val barcodeJson = json.getJSONObject("barcodeToArticle")
            barcodeJson.keys().forEach { key -> barcodeToArticle[key] = barcodeJson.getString(key) }

            val articleJson = json.getJSONObject("articleToSizes")
            articleJson.keys().forEach { key ->
                val sizesArray = articleJson.getJSONArray(key)
                val sizesList = mutableListOf<SizeItem>()
                for (i in 0 until sizesArray.length()) {
                    val sizeObj = sizesArray.getJSONObject(i)
                    sizesList.add(SizeItem(sizeObj.getString("size"), sizeObj.getInt("quantity")))
                }
                articleToSizes[key] = sizesList
            }

            // Показываем имя сохранённого файла
            val savedFileName = prefs.getString(EXCEL_FILE_NAME, null)
            statusTextView.text = if (savedFileName != null) {
                "Завантажено файл: $savedFileName"
            } else {
                "Файл не завантажено"
            }

        } catch (e: Exception) {
            statusTextView.text = "Помилка завантаження бази"
            e.printStackTrace()
        }
    }
}