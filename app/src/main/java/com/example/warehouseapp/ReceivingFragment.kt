package com.example.warehouseapp

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.os.Vibrator
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import org.apache.poi.ss.usermodel.WorkbookFactory
import java.io.InputStream

class ReceivingFragment : Fragment() {

    private lateinit var menuButton: ImageButton
    private lateinit var loadExcelButton: ImageButton
    private lateinit var clearButton: ImageButton
    private lateinit var scanEditText: EditText
    private lateinit var keyboardButton: ImageButton
    private lateinit var statusTextView: TextView
    private lateinit var itemsListView: ListView
    private var articleToCellsCache = mutableMapOf<String, String>()
    private val receivingItems = mutableListOf<ReceivingItem>()
    private lateinit var receivingAdapter: ReceivingAdapter

    private lateinit var toneGenerator: ToneGenerator
    private lateinit var vibrator: Vibrator

    private val PICK_EXCEL_FILE = 4

    data class ReceivingItem(
        val article: String,
        val expected: Int,
        var scanned: Int = 0
    )

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_receiving, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        menuButton = view.findViewById(R.id.menuButton)
        loadExcelButton = view.findViewById(R.id.loadExcelButton)
        clearButton = view.findViewById(R.id.clearButton)
        scanEditText = view.findViewById(R.id.scanEditText)
        keyboardButton = view.findViewById(R.id.keyboardButton)
        statusTextView = view.findViewById(R.id.statusTextView)
        itemsListView = view.findViewById(R.id.itemsListView)

        toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
        vibrator = requireContext().getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

        receivingAdapter = ReceivingAdapter(requireContext(), receivingItems)
        itemsListView.adapter = receivingAdapter

        menuButton.setOnClickListener {
            (activity as? MainActivity)?.openDrawer()
        }

        loadExcelButton.setOnClickListener {
            openFilePicker()
        }

        clearButton.setOnClickListener {
            showClearConfirmDialog()
        }

        keyboardButton.setOnClickListener {
            toggleKeyboard()
        }

        scanEditText.setOnEditorActionListener { _, _, _ ->
            val input = scanEditText.text.toString().trim()
            if (input.isNotEmpty()) {
                handleScan(input)
                scanEditText.text.clear()
            }
            true
        }

        itemsListView.setOnItemLongClickListener { _, _, position, _ ->
            showItemOptionsDialog(position)
            true
        }

        scanEditText.showSoftInputOnFocus = false
        scanEditText.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        scanEditText.requestFocus()
        hideKeyboard()
        if (receivingItems.isNotEmpty()) {
            updateCellsInfo()
        }
    }

    private fun updateCellsInfo() {
        FirebaseManager.cellsRef.get().addOnSuccessListener { snapshot ->
            val articleToCells = mutableMapOf<String, String>()

            snapshot.children.forEach { cellSnapshot ->
                val cellId = cellSnapshot.key ?: return@forEach
                cellSnapshot.child("articles").children.forEach { articleSnapshot ->
                    val article = articleSnapshot.getValue(String::class.java) ?: return@forEach
                    articleToCells[article] = cellId
                }
            }

            // Сохраняем для использования в findCell
            this.articleToCellsCache = articleToCells
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::toneGenerator.isInitialized) {
            toneGenerator.release()
        }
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
        try {
            statusTextView.text = "Завантаження файлу..."

            val inputStream: InputStream? = requireContext().contentResolver.openInputStream(uri)
            val workbook = WorkbookFactory.create(inputStream)
            val sheet = workbook.getSheetAt(0)

            receivingItems.clear()

            val barcodeQuantityList = mutableListOf<Pair<String, Int>>()

            for (i in 1 until sheet.physicalNumberOfRows) {
                val row = sheet.getRow(i) ?: continue

                val barcode = row.getCell(0)?.toString()?.trim() ?: continue
                val quantityCell = row.getCell(1)
                val quantity = try {
                    when (quantityCell?.cellType) {
                        org.apache.poi.ss.usermodel.CellType.NUMERIC -> quantityCell.numericCellValue.toInt()
                        org.apache.poi.ss.usermodel.CellType.STRING -> quantityCell.stringCellValue.trim().toIntOrNull() ?: 0
                        else -> 0
                    }
                } catch (e: Exception) {
                    0
                }

                if (barcode.isNotEmpty() && quantity > 0) {
                    val normalizedBarcode = normalizeBarcode(barcode)
                    barcodeQuantityList.add(Pair(normalizedBarcode, quantity))
                }
            }

            workbook.close()
            inputStream?.close()

            statusTextView.text = "Завантаження артикулів з бази..."

            FirebaseManager.getAllBarcodeMapping { barcodeMapping ->
                val localMapping = getBarcodeMapping()
                val combinedMapping = localMapping + barcodeMapping

                for ((barcode, quantity) in barcodeQuantityList) {
                    val article = combinedMapping[barcode] ?: barcode

                    val existing = receivingItems.find { it.article.equals(article, ignoreCase = true) }
                    if (existing != null) {
                        val index = receivingItems.indexOf(existing)
                        receivingItems[index] = existing.copy(expected = existing.expected + quantity)
                    } else {
                        receivingItems.add(ReceivingItem(article, quantity))
                    }
                }

                activity?.runOnUiThread {
                    receivingAdapter.notifyDataSetChanged()
                    updateStatus()
                    Toast.makeText(requireContext(), "✓ Завантажено артикулів: ${receivingItems.size}", Toast.LENGTH_SHORT).show()
                }
            }

        } catch (e: Exception) {
            statusTextView.text = "Помилка завантаження файлу"
            Toast.makeText(requireContext(), "Помилка: ${e.message}", Toast.LENGTH_LONG).show()
            e.printStackTrace()
        }
    }

    private fun handleScan(input: String) {
        val normalizedInput = normalizeBarcode(input)

        // Сначала пробуем найти напрямую в списке приёма
        val directIndex = findArticleInList(normalizedInput)

        if (directIndex != -1) {
            updateArticleCount(directIndex)
            return
        }

        // Ищем в локальной базе размерной сетки (SharedPreferences)
        val article = getArticleFromSizeGridDatabase(normalizedInput)

        if (article != null) {
            val index = findArticleInList(article)
            if (index != -1) {
                updateArticleCount(index)
            } else {
                val partialIndex = findArticlePartial(article)
                if (partialIndex != -1) {
                    updateArticleCount(partialIndex)
                } else {
                    playErrorSound()
                    Toast.makeText(requireContext(), "❌ Артикул не в списку: $article", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        // Если не нашли в локальной базе — ищем в Firebase
        FirebaseManager.getArticleByBarcode(normalizedInput) { firebaseArticle ->
            activity?.runOnUiThread {
                if (firebaseArticle != null) {
                    val index = findArticleInList(firebaseArticle)
                    if (index != -1) {
                        updateArticleCount(index)
                    } else {
                        val partialIndex = findArticlePartial(firebaseArticle)
                        if (partialIndex != -1) {
                            updateArticleCount(partialIndex)
                        } else {
                            playErrorSound()
                            Toast.makeText(requireContext(), "❌ Артикул не в списку: $firebaseArticle", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    playErrorSound()
                    Toast.makeText(requireContext(), "❌ Не знайдено: $normalizedInput", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun getArticleFromSizeGridDatabase(barcode: String): String? {
        try {
            val prefs = requireContext().getSharedPreferences("SizeGridPrefs", Context.MODE_PRIVATE)
            val jsonString = prefs.getString("excel_data", null) ?: return null

            val json = org.json.JSONObject(jsonString)
            val barcodeJson = json.optJSONObject("barcodeToArticle") ?: return null

            if (barcodeJson.has(barcode)) {
                return barcodeJson.getString(barcode)
            }

            val barcodeWithZero = "0$barcode"
            if (barcodeJson.has(barcodeWithZero)) {
                return barcodeJson.getString(barcodeWithZero)
            }

            if (barcode.startsWith("0")) {
                val barcodeWithoutZero = barcode.substring(1)
                if (barcodeJson.has(barcodeWithoutZero)) {
                    return barcodeJson.getString(barcodeWithoutZero)
                }
            }

        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    private fun getBarcodeMapping(): Map<String, String> {
        val mapping = mutableMapOf<String, String>()
        try {
            val prefs = requireContext().getSharedPreferences("SizeGridPrefs", Context.MODE_PRIVATE)
            val jsonString = prefs.getString("excel_data", null) ?: return mapping

            val json = org.json.JSONObject(jsonString)
            val barcodeJson = json.optJSONObject("barcodeToArticle") ?: return mapping

            barcodeJson.keys().forEach { key ->
                mapping[key] = barcodeJson.getString(key)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return mapping
    }

    private fun findArticleInList(searchArticle: String): Int {
        var index = receivingItems.indexOfFirst {
            it.article.equals(searchArticle, ignoreCase = true)
        }

        if (index != -1) return index

        index = receivingItems.indexOfFirst {
            it.article.contains(searchArticle, ignoreCase = true)
        }

        if (index != -1) return index

        index = receivingItems.indexOfFirst {
            searchArticle.contains(it.article, ignoreCase = true)
        }

        return index
    }

    private fun findArticlePartial(searchArticle: String): Int {
        val normalizedSearch = normalizeArticleForSearch(searchArticle)

        var index = receivingItems.indexOfFirst {
            normalizeArticleForSearch(it.article).contains(normalizedSearch, ignoreCase = true) ||
                    normalizedSearch.contains(normalizeArticleForSearch(it.article), ignoreCase = true)
        }

        if (index != -1) return index

        if (searchArticle.length >= 10) {
            val prefix = searchArticle.take(10)
            index = receivingItems.indexOfFirst {
                it.article.startsWith(prefix, ignoreCase = true) ||
                        normalizeArticleForSearch(it.article).startsWith(prefix, ignoreCase = true)
            }
        }

        return index
    }

    private fun updateArticleCount(index: Int) {
        val item = receivingItems[index]
        val newScanned = item.scanned + 1
        receivingItems[index] = item.copy(scanned = newScanned)

        receivingAdapter.notifyDataSetChanged()
        updateStatus()

        itemsListView.smoothScrollToPosition(index)

        if (newScanned > item.expected) {
            playErrorSound()
            Toast.makeText(requireContext(), "⚠️ Перевищення! ${item.article}: $newScanned/${item.expected}", Toast.LENGTH_SHORT).show()
        } else if (newScanned == item.expected) {
            playSuccessSound()
        } else {
            playBeepSound()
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

    private fun normalizeArticleForSearch(article: String): String {
        val parts = article.split(".")
        return if (parts.size > 3 && parts.last().matches(Regex("^[A-Z]{1,3}$"))) {
            parts.dropLast(1).joinToString(".")
        } else article
    }

    private fun updateStatus() {
        if (receivingItems.isEmpty()) {
            statusTextView.text = "Завантажте Excel файл з артикулами"
            return
        }

        val totalExpected = receivingItems.sumOf { it.expected }
        val totalScanned = receivingItems.sumOf { it.scanned }
        val completed = receivingItems.count { it.scanned >= it.expected }

        statusTextView.text = "Скан: $totalScanned / $totalExpected | Готово: $completed / ${receivingItems.size}"
    }

    private fun showClearConfirmDialog() {
        if (receivingItems.isEmpty()) {
            Toast.makeText(requireContext(), "Список вже порожній", Toast.LENGTH_SHORT).show()
            return
        }

        AlertDialog.Builder(requireContext())
            .setTitle("⚠️ Очистити список?")
            .setMessage("Ви впевнені, що хочете очистити весь список прийому?\n\nЦю дію не можна скасувати!")
            .setPositiveButton("Так, очистити") { _, _ ->
                receivingItems.clear()
                receivingAdapter.notifyDataSetChanged()
                updateStatus()
                Toast.makeText(requireContext(), "✓ Список очищено", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showItemOptionsDialog(position: Int) {
        val item = receivingItems[position]

        val options = arrayOf(
            "📋 Скопіювати артикул",
            "📦 Знайти комірку",
            "📐 Розмірна сітка",
            "🌐 Знайти в інтернеті",
            "🔄 Скинути лічильник"
        )

        AlertDialog.Builder(requireContext())
            .setTitle(item.article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> copyToClipboard(item.article)
                    1 -> findCell(item.article)
                    2 -> openSizeGrid(item.article)
                    3 -> searchInInternet(item.article)
                    4 -> resetCounter(position)
                }
            }
            .show()
    }

    private fun copyToClipboard(text: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = android.content.ClipData.newPlainText("article", text)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(requireContext(), "✓ Скопійовано: $text", Toast.LENGTH_SHORT).show()
    }

    private fun searchInInternet(article: String) {
        val normalizedArticle = normalizeArticleForSearch(article)
        val url = "https://www.google.com/search?q=$normalizedArticle"
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
        startActivity(intent)
    }

    private fun findCell(article: String) {
        // Сначала ищем в кэше
        var cellId = articleToCellsCache[article]

        if (cellId == null) {
            val normalized = normalizeArticleForSearch(article)
            for ((storedArticle, cell) in articleToCellsCache) {
                if (storedArticle.contains(normalized, ignoreCase = true) ||
                    normalizeArticleForSearch(storedArticle).contains(normalized, ignoreCase = true)) {
                    cellId = cell
                    break
                }
            }
        }

        if (cellId != null) {
            openCell(cellId, article)
        } else {
            // Если в кэше нет — ищем в Firebase
            FirebaseManager.findCellsWithArticle(article) { cells ->
                if (cells.isEmpty()) {
                    val normalized = normalizeArticleForSearch(article)
                    FirebaseManager.findCellsWithArticle(normalized) { cells2 ->
                        activity?.runOnUiThread {
                            if (cells2.isEmpty()) {
                                Toast.makeText(requireContext(), "Комірку не знайдено", Toast.LENGTH_SHORT).show()
                            } else {
                                openCell(cells2.keys.first(), article)
                            }
                        }
                    }
                } else {
                    activity?.runOnUiThread {
                        openCell(cells.keys.first(), article)
                    }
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

    private fun openSizeGrid(article: String) {
        val normalizedArticle = normalizeArticleForSearch(article)
        val intent = Intent(requireContext(), MainActivity::class.java)
        intent.putExtra("OPEN_SIZE_GRID", true)
        intent.putExtra("SEARCH_ARTICLE", normalizedArticle)
        startActivity(intent)
    }

    private fun resetCounter(position: Int) {
        val item = receivingItems[position]
        receivingItems[position] = item.copy(scanned = 0)
        receivingAdapter.notifyDataSetChanged()
        updateStatus()
        Toast.makeText(requireContext(), "✓ Лічильник скинуто", Toast.LENGTH_SHORT).show()
    }

    private fun toggleKeyboard() {
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (scanEditText.showSoftInputOnFocus) {
            imm.hideSoftInputFromWindow(scanEditText.windowToken, 0)
            scanEditText.showSoftInputOnFocus = false
        } else {
            scanEditText.showSoftInputOnFocus = true
            scanEditText.requestFocus()
            imm.showSoftInput(scanEditText, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(scanEditText.windowToken, 0)
        scanEditText.showSoftInputOnFocus = false
    }

    private fun playSuccessSound() {
        toneGenerator.startTone(ToneGenerator.TONE_PROP_ACK, 150)
    }

    private fun playBeepSound() {
        toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 100)
    }

    private fun playErrorSound() {
        toneGenerator.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 300)
        vibrator.vibrate(300)
    }

    inner class ReceivingAdapter(
        private val context: Context,
        private val items: List<ReceivingItem>
    ) : ArrayAdapter<ReceivingItem>(context, R.layout.item_receiving, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_receiving, parent, false)

            val item = items[position]

            val articleTextView: TextView? = view.findViewById(R.id.articleTextView)
            val expectedTextView: TextView? = view.findViewById(R.id.expectedTextView)
            val scannedTextView: TextView? = view.findViewById(R.id.scannedTextView)

            articleTextView?.text = item.article
            expectedTextView?.text = item.expected.toString()
            scannedTextView?.text = item.scanned.toString()

            when {
                item.scanned > item.expected -> {
                    view.setBackgroundColor(Color.parseColor("#FFCDD2"))
                    scannedTextView?.setTextColor(Color.parseColor("#D32F2F"))
                }
                item.scanned == item.expected && item.scanned > 0 -> {
                    view.setBackgroundColor(Color.parseColor("#C8E6C9"))
                    scannedTextView?.setTextColor(Color.parseColor("#388E3C"))
                }
                item.scanned > 0 -> {
                    view.setBackgroundColor(Color.parseColor("#FFF9C4"))
                    scannedTextView?.setTextColor(Color.parseColor("#F57F17"))
                }
                else -> {
                    view.setBackgroundColor(Color.WHITE)
                    scannedTextView?.setTextColor(Color.parseColor("#000000"))
                }
            }

            return view
        }
    }
}