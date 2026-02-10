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

class CellsFragment : Fragment() {

    private lateinit var searchEditText: EditText
    private lateinit var keyboardButton: ImageButton
    private lateinit var menuButton: ImageButton
    private lateinit var statusTextView: TextView
    private lateinit var cellsListView: ListView
    private lateinit var loadingOverlay: LinearLayout
    private lateinit var loadingTextView: TextView
    private lateinit var selectionPanel: LinearLayout
    private lateinit var selectionCountText: TextView
    private lateinit var addCommentButton: ImageButton
    private lateinit var deleteSelectedButton: ImageButton
    private lateinit var cancelSelectionButton: ImageButton

    private val cellsList = mutableListOf<CellItem>()
    private lateinit var cellsAdapter: CellListAdapter

    private val PICK_EXCEL_FILE = 1

    private lateinit var toneGenerator: ToneGenerator
    private lateinit var vibrator: Vibrator

    private val duplicateArticles = mutableSetOf<String>()
    private val cellsWithDuplicates = mutableSetOf<String>()

    private var isSelectionMode = false
    private val selectedCells = mutableSetOf<String>()

    private var highlightedCellId: String? = null

    data class CellItem(
        val id: String,
        var comment: String = ""
    )

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_cells, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        searchEditText = view.findViewById(R.id.searchEditText)
        keyboardButton = view.findViewById(R.id.keyboardButton)
        menuButton = view.findViewById(R.id.menuButton)
        statusTextView = view.findViewById(R.id.statusTextView)
        cellsListView = view.findViewById(R.id.cellsListView)
        loadingOverlay = view.findViewById(R.id.loadingOverlay)
        loadingTextView = view.findViewById(R.id.loadingTextView)
        selectionPanel = view.findViewById(R.id.selectionPanel)
        selectionCountText = view.findViewById(R.id.selectionCountText)
        addCommentButton = view.findViewById(R.id.addCommentButton)
        deleteSelectedButton = view.findViewById(R.id.deleteSelectedButton)
        cancelSelectionButton = view.findViewById(R.id.cancelSelectionButton)

        toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
        vibrator = requireContext().getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

        cellsAdapter = CellListAdapter(requireContext(), cellsList, cellsWithDuplicates, selectedCells, highlightedCellId)
        cellsListView.adapter = cellsAdapter

        searchEditText.showSoftInputOnFocus = false
        searchEditText.requestFocus()

        showLoading("Завантаження даних...")
        loadCellsList()

        menuButton.setOnClickListener {
            (activity as? MainActivity)?.openDrawer()
        }

        searchEditText.setOnEditorActionListener { _, _, _ ->
            val query = searchEditText.text.toString().trim()
            if (query.isNotEmpty()) {
                handleSearch(query)
                searchEditText.text.clear()
            }
            true
        }

        keyboardButton.setOnClickListener {
            showKeyboard()
        }

        cellsListView.setOnItemClickListener { _, _, position, _ ->
            if (isSelectionMode) {
                toggleCellSelection(position)
            } else {
                val cellItem = cellsList[position]
                openCell(cellItem.id)
            }
        }

        cellsListView.setOnItemLongClickListener { _, _, position, _ ->
            if (!isSelectionMode) {
                startSelectionMode()
            }
            toggleCellSelection(position)
            true
        }

        addCommentButton.setOnClickListener {
            showAddCommentDialog()
        }

        deleteSelectedButton.setOnClickListener {
            showDeleteSelectedDialog()
        }

        cancelSelectionButton.setOnClickListener {
            exitSelectionMode()
        }
    }

    override fun onResume() {
        super.onResume()
        searchEditText.requestFocus()
        hideKeyboard()
        loadCellsList()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::toneGenerator.isInitialized) {
            toneGenerator.release()
        }
    }

    private fun showLoading(message: String) {
        loadingTextView.text = message
        loadingOverlay.visibility = View.VISIBLE
    }

    private fun hideLoading() {
        loadingOverlay.visibility = View.GONE
    }

    private fun loadCellsList() {
        FirebaseManager.getAllCells { cells ->
            cellsList.clear()

            if (cells.isEmpty()) {
                statusTextView.text = "Немає комірок. Відскануйте комірку для створення."
                hideLoading()
                cellsAdapter.notifyDataSetChanged()
                return@getAllCells
            }

            var loadedCount = 0

            cells.forEach { cellId ->
                FirebaseManager.cellsRef.child(cellId).child("comment").get()
                    .addOnSuccessListener { snapshot ->
                        val comment = snapshot.getValue(String::class.java) ?: ""

                        if (cellsList.none { it.id == cellId }) {
                            cellsList.add(CellItem(cellId, comment))
                        }
                        loadedCount++

                        if (loadedCount == cells.size) {
                            cellsList.sortBy { it.id }
                            statusTextView.text = "Комірок: ${cellsList.size}"
                            hideLoading()
                            cellsAdapter.notifyDataSetChanged()
                            checkForDuplicates()
                        }
                    }
                    .addOnFailureListener {
                        if (cellsList.none { it.id == cellId }) {
                            cellsList.add(CellItem(cellId, ""))
                        }
                        loadedCount++

                        if (loadedCount == cells.size) {
                            cellsList.sortBy { it.id }
                            statusTextView.text = "Комірок: ${cellsList.size}"
                            hideLoading()
                            cellsAdapter.notifyDataSetChanged()
                            checkForDuplicates()
                        }
                    }
            }
        }
    }

    private fun checkForDuplicates() {
        FirebaseManager.cellsRef.get().addOnSuccessListener { snapshot ->
            duplicateArticles.clear()
            cellsWithDuplicates.clear()

            val articleCounts = mutableMapOf<String, Int>()
            val articleToCells = mutableMapOf<String, MutableSet<String>>()

            snapshot.children.forEach { cellSnapshot ->
                val cellId = cellSnapshot.key ?: return@forEach
                cellSnapshot.child("articles").children.forEach { articleSnapshot ->
                    val article = articleSnapshot.getValue(String::class.java) ?: return@forEach
                    articleCounts[article] = (articleCounts[article] ?: 0) + 1
                    articleToCells.getOrPut(article) { mutableSetOf() }.add(cellId)
                }
            }

            articleCounts.forEach { (article, count) ->
                if (count > 1) {
                    duplicateArticles.add(article)
                    articleToCells[article]?.let { cellsWithDuplicates.addAll(it) }
                }
            }

            cellsAdapter.notifyDataSetChanged()
        }
    }

    private fun handleSearch(query: String) {
        val normalizedQuery = normalizeBarcode(query)

        if (isCellId(normalizedQuery)) {
            openCell(normalizedQuery)
            return
        }

        val foundCell = cellsList.find {
            it.id.contains(normalizedQuery, ignoreCase = true) ||
                    it.comment.contains(normalizedQuery, ignoreCase = true)
        }

        if (foundCell != null) {
            highlightedCellId = foundCell.id
            cellsAdapter.highlightedCellId = foundCell.id
            cellsAdapter.notifyDataSetChanged()

            val position = cellsList.indexOfFirst { it.id == foundCell.id }
            if (position >= 0) {
                cellsListView.smoothScrollToPosition(position)
            }

            view?.postDelayed({
                highlightedCellId = null
                cellsAdapter.highlightedCellId = null
                cellsAdapter.notifyDataSetChanged()
            }, 3000)

            return
        }

        showLoading("Пошук...")

        FirebaseManager.getArticleByBarcode(normalizedQuery) { article ->
            if (article != null) {
                searchArticle(article)
            } else {
                searchArticlePartial(normalizedQuery)
            }
        }
    }

    private fun normalizeBarcode(barcode: String): String {
        return if (barcode.startsWith("0") && barcode.length > 1) {
            barcode.substring(1)
        } else {
            barcode
        }
    }

    private fun searchArticlePartial(partialArticle: String) {
        FirebaseManager.getAllBarcodeMapping { mapping ->
            val matchingArticles = mutableSetOf<String>()

            for ((_, article) in mapping) {
                if (article.contains(partialArticle, ignoreCase = true)) {
                    matchingArticles.add(article)
                }
            }

            activity?.runOnUiThread {
                when {
                    matchingArticles.isEmpty() -> {
                        hideLoading()
                        showErrorDialog("Не знайдено", "Не знайдено комірок або артикулів за запитом \"$partialArticle\"")
                        playErrorSound()
                    }
                    matchingArticles.size == 1 -> {
                        hideLoading()
                        searchArticle(matchingArticles.first())
                    }
                    else -> {
                        hideLoading()
                        showMultipleArticlesDialog(partialArticle, matchingArticles.toList())
                    }
                }
            }
        }
    }

    private fun showMultipleArticlesDialog(query: String, articles: List<String>) {
        AlertDialog.Builder(requireContext())
            .setTitle("Знайдено артикулів: ${articles.size}")
            .setMessage("Оберіть артикул:")
            .setItems(articles.toTypedArray()) { _, which ->
                searchArticle(articles[which])
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun isCellId(query: String): Boolean {
        val regex = Regex("^[A-Z]+\\d+$", RegexOption.IGNORE_CASE)
        return regex.matches(query)
    }

    private fun searchArticle(article: String) {
        FirebaseManager.findCellsWithArticle(article) { cellsWithArticle ->
            hideLoading()

            if (cellsWithArticle.isEmpty()) {
                showErrorDialog("Артикул не знайдено", "Артикул \"$article\" не знайдено в жодній комірці")
                playErrorSound()
            } else if (cellsWithArticle.size == 1) {
                val cellId = cellsWithArticle.keys.first()
                openCell(cellId, highlightArticle = article)
            } else {
                showMultipleCellsDialog(article, cellsWithArticle)
            }
        }
    }

    private fun openCell(cellId: String, highlightArticle: String? = null) {
        val intent = Intent(requireContext(), CellActivity::class.java)
        intent.putExtra("CELL_ID", cellId.uppercase())
        highlightArticle?.let {
            intent.putExtra("HIGHLIGHT_ARTICLE", it)
        }
        startActivity(intent)
    }

    private fun showMultipleCellsDialog(article: String, cells: Map<String, Int>) {
        val cellsList = cells.entries.toList()
        val items = cellsList.map { (cellId, count) -> "$cellId ($count шт)" }.toTypedArray()

        AlertDialog.Builder(requireContext())
            .setTitle("Артикул знайдено в кількох комірках")
            .setItems(items) { _, which ->
                val cellId = cellsList[which].key
                openCell(cellId, highlightArticle = article)
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showErrorDialog(title: String, message: String) {
        AlertDialog.Builder(requireContext())
            .setTitle("❌ $title")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun playErrorSound() {
        toneGenerator.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 200)
        vibrator.vibrate(200)
    }

    private fun startSelectionMode() {
        isSelectionMode = true
        selectionPanel.visibility = View.VISIBLE
        cellsAdapter.isSelectionMode = true
        cellsAdapter.notifyDataSetChanged()
    }

    private fun exitSelectionMode() {
        isSelectionMode = false
        selectedCells.clear()
        selectionPanel.visibility = View.GONE
        cellsAdapter.isSelectionMode = false
        cellsAdapter.notifyDataSetChanged()
    }

    private fun toggleCellSelection(position: Int) {
        val cellItem = cellsList[position]
        if (selectedCells.contains(cellItem.id)) {
            selectedCells.remove(cellItem.id)
        } else {
            selectedCells.add(cellItem.id)
        }
        updateSelectionCount()
        cellsAdapter.notifyDataSetChanged()
    }

    private fun updateSelectionCount() {
        selectionCountText.text = "Обрано: ${selectedCells.size}"
    }

    private fun showAddCommentDialog() {
        if (selectedCells.isEmpty()) {
            Toast.makeText(requireContext(), "Оберіть комірки", Toast.LENGTH_SHORT).show()
            return
        }

        val input = EditText(requireContext())
        input.hint = "Введіть коментар"

        AlertDialog.Builder(requireContext())
            .setTitle("Додати коментар")
            .setMessage("Коментар буде додано до ${selectedCells.size} комірок")
            .setView(input)
            .setPositiveButton("Додати") { _, _ ->
                val comment = input.text.toString().trim()
                if (comment.isNotEmpty()) {
                    addCommentToSelectedCells(comment)
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun addCommentToSelectedCells(comment: String) {
        var completed = 0
        selectedCells.forEach { cellId ->
            FirebaseManager.cellsRef.child(cellId).child("comment").setValue(comment)
                .addOnCompleteListener {
                    completed++
                    if (completed == selectedCells.size) {
                        Toast.makeText(requireContext(), "✓ Коментар додано", Toast.LENGTH_SHORT).show()
                        exitSelectionMode()
                        loadCellsList()
                    }
                }
        }
    }

    private fun showDeleteSelectedDialog() {
        if (selectedCells.isEmpty()) {
            Toast.makeText(requireContext(), "Оберіть комірки", Toast.LENGTH_SHORT).show()
            return
        }

        AlertDialog.Builder(requireContext())
            .setTitle("⚠️ Видалити комірки?")
            .setMessage("Ви впевнені, що хочете видалити ${selectedCells.size} комірок з усіма артикулами?\n\nЦю дію не можна скасувати!")
            .setPositiveButton("Так, видалити") { _, _ ->
                deleteSelectedCells()
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun deleteSelectedCells() {
        var completed = 0
        selectedCells.forEach { cellId ->
            FirebaseManager.cellsRef.child(cellId).removeValue()
                .addOnCompleteListener {
                    completed++
                    if (completed == selectedCells.size) {
                        Toast.makeText(requireContext(), "✓ Видалено ${selectedCells.size} комірок", Toast.LENGTH_SHORT).show()
                        exitSelectionMode()
                        loadCellsList()
                    }
                }
        }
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
            data?.data?.let { uri ->
                loadExcelFile(uri)
            }
        }
    }

    private fun loadExcelFile(uri: Uri) {
        showLoading("Завантаження бази даних...")

        Thread {
            try {
                val inputStream: InputStream? = requireContext().contentResolver.openInputStream(uri)
                val workbook = WorkbookFactory.create(inputStream)
                val sheet = workbook.getSheetAt(0)

                val barcodeMapping = mutableMapOf<String, String>()
                val totalRows = sheet.physicalNumberOfRows

                for (i in 1 until totalRows) {
                    val row = sheet.getRow(i) ?: continue

                    val barcode = row.getCell(0)?.toString()?.trim() ?: continue
                    val article = row.getCell(1)?.toString()?.trim() ?: continue

                    if (barcode.isNotEmpty() && article.isNotEmpty()) {
                        val normalizedBarcode = if (barcode.startsWith("0") && barcode.length > 1) {
                            barcode.substring(1)
                        } else {
                            barcode
                        }

                        barcodeMapping[normalizedBarcode] = article
                    }

                    if (i % 100 == 0) {
                        val progress = (i * 100) / totalRows
                        activity?.runOnUiThread {
                            loadingTextView.text = "Обробка файлу... $progress%"
                        }
                    }
                }

                workbook.close()
                inputStream?.close()

                activity?.runOnUiThread {
                    loadingTextView.text = "Збереження до бази даних..."
                }

                FirebaseManager.uploadBarcodeMapping(barcodeMapping) { success ->
                    activity?.runOnUiThread {
                        hideLoading()

                        if (success) {
                            statusTextView.text = "Завантажено штрих-кодів: ${barcodeMapping.size}"
                            Toast.makeText(requireContext(), "✓ Базу даних оновлено!", Toast.LENGTH_SHORT).show()
                        } else {
                            statusTextView.text = "Помилка завантаження в Firebase"
                            Toast.makeText(requireContext(), "Помилка завантаження в Firebase", Toast.LENGTH_LONG).show()
                        }
                    }
                }

            } catch (e: Exception) {
                activity?.runOnUiThread {
                    hideLoading()
                    statusTextView.text = "Помилка завантаження файлу"
                    Toast.makeText(requireContext(), "Помилка: ${e.message}", Toast.LENGTH_LONG).show()
                }
                e.printStackTrace()
            }
        }.start()
    }

    class CellListAdapter(
        private val context: Context,
        private val cells: List<CellItem>,
        private val cellsWithDuplicates: Set<String>,
        private val selectedCells: Set<String>,
        var highlightedCellId: String?
    ) : ArrayAdapter<CellItem>(context, R.layout.item_cell, cells) {

        var isSelectionMode = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_cell, parent, false)

            val cellItem = cells[position]

            val checkBox: CheckBox? = view.findViewById(R.id.cellCheckBox)
            val nameTextView: TextView? = view.findViewById(R.id.cellNameTextView)
            val commentTextView: TextView? = view.findViewById(R.id.cellCommentTextView)

            nameTextView?.text = cellItem.id
            commentTextView?.text = cellItem.comment

            checkBox?.visibility = if (isSelectionMode) View.VISIBLE else View.GONE
            checkBox?.isChecked = selectedCells.contains(cellItem.id)

            when {
                highlightedCellId == cellItem.id -> {
                    view.setBackgroundColor(Color.parseColor("#A5D6A7"))
                }
                cellsWithDuplicates.contains(cellItem.id) -> {
                    view.setBackgroundColor(Color.parseColor("#FFCDD2"))
                }
                selectedCells.contains(cellItem.id) -> {
                    view.setBackgroundColor(Color.parseColor("#BBDEFB"))
                }
                else -> {
                    view.setBackgroundColor(Color.TRANSPARENT)
                }
            }

            return view
        }
    }
}