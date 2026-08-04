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
import org.json.JSONObject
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
    private var filteredCells: List<CellItem>? = null
    private var filterQuery: String = ""

    private lateinit var cellsAdapter: CellListAdapter

    private val PICK_EXCEL_FILE = 1

    private lateinit var toneGenerator: ToneGenerator
    private lateinit var vibrator: Vibrator

    private val duplicateArticles = mutableSetOf<String>()
    private val cellsWithDuplicates = mutableSetOf<String>()

    private var isSelectionMode = false
    private val selectedCells = mutableSetOf<String>()

    private var highlightedCellId: String? = null
    private lateinit var addCellButton: ImageButton

    data class CellItem(
        val id: String,
        var comment: String = ""
    )

    private val displayList: List<CellItem>
        get() = filteredCells ?: cellsList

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
        addCellButton = view.findViewById(R.id.addCellButton)

        toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
        vibrator = requireContext().getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

        cellsAdapter = CellListAdapter(requireContext(), displayList, cellsWithDuplicates, selectedCells, highlightedCellId)
        cellsListView.adapter = cellsAdapter

        searchEditText.showSoftInputOnFocus = false
        searchEditText.requestFocus()

        showLoading("Завантаження даних...")
        loadCellsList()

        menuButton.setOnClickListener { (activity as? MainActivity)?.openDrawer() }

        searchEditText.setOnEditorActionListener { _, _, _ ->
            val query = searchEditText.text.toString().trim()
            if (query.isNotEmpty()) {
                handleSearch(query)
                searchEditText.text.clear()
            }
            true
        }

        keyboardButton.setOnClickListener { showKeyboard() }

        cellsListView.setOnItemClickListener { _, _, position, _ ->
            if (position >= displayList.size) return@setOnItemClickListener
            if (isSelectionMode) toggleCellSelection(position)
            else openCell(displayList[position].id)
        }

        cellsListView.setOnItemLongClickListener { _, _, position, _ ->
            if (position >= displayList.size) return@setOnItemLongClickListener true
            if (!isSelectionMode) startSelectionMode()
            toggleCellSelection(position)
            true
        }

        addCommentButton.setOnClickListener { showAddCommentDialog() }
        addCellButton.setOnClickListener { showCreateCellDialog() }
        deleteSelectedButton.setOnClickListener { showDeleteSelectedDialog() }
        cancelSelectionButton.setOnClickListener { exitSelectionMode() }
    }

    override fun onResume() {
        super.onResume()
        searchEditText.requestFocus()
        hideKeyboard()
        requireActivity().onBackPressedDispatcher.addCallback(
            this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (filteredCells != null) clearFilter()
                    else { isEnabled = false; requireActivity().onBackPressedDispatcher.onBackPressed() }
                }
            }
        )
        loadCellsList()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::toneGenerator.isInitialized) toneGenerator.release()
    }

    // ── Створення комірки ──────────────────────────────────────────────────────

    private fun showCreateCellDialog() {
        val input = EditText(requireContext())
        input.hint = "Назва комірки (наприклад A1, KIDS 1)"
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS

        AlertDialog.Builder(requireContext())
            .setTitle("➕ Нова комірка")
            .setView(input)
            .setPositiveButton("Створити") { _, _ ->
                val cellId = input.text.toString().trim()
                if (cellId.isEmpty()) {
                    Toast.makeText(requireContext(), "Введіть назву комірки", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (cellsList.any { it.id.equals(cellId, ignoreCase = true) }) {
                    Toast.makeText(requireContext(), "Комірка \"$cellId\" вже існує", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                FirebaseManager.cellsRef.child(cellId).child("comment").setValue("")
                    .addOnSuccessListener {
                        Toast.makeText(requireContext(), "✓ Комірку \"$cellId\" створено", Toast.LENGTH_SHORT).show()
                        loadCellsList()
                    }
                    .addOnFailureListener {
                        Toast.makeText(requireContext(), "Помилка створення комірки", Toast.LENGTH_SHORT).show()
                    }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showLoading(message: String) {
        loadingTextView.text = message
        loadingOverlay.visibility = View.VISIBLE
    }

    private fun hideLoading() {
        loadingOverlay.visibility = View.GONE
    }

    // ── Завантаження ячеек ─────────────────────────────────────────────────────

    private fun loadCellsList() {
        FirebaseManager.getAllCells { cells ->
            if (cells.isEmpty()) {
                activity?.runOnUiThread {
                    cellsList.clear()
                    filteredCells = null
                    statusTextView.text = "Немає комірок."
                    hideLoading()
                    refreshAdapter()
                }
                return@getAllCells
            }

            val tempList = mutableListOf<CellItem>()
            var loadedCount = 0

            cells.forEach { cellId ->
                FirebaseManager.cellsRef.child(cellId).child("comment").get()
                    .addOnSuccessListener { snapshot ->
                        val comment = snapshot.getValue(String::class.java) ?: ""
                        synchronized(tempList) {
                            if (tempList.none { it.id == cellId }) tempList.add(CellItem(cellId, comment))
                            loadedCount++
                            if (loadedCount == cells.size) finishLoading(tempList)
                        }
                    }
                    .addOnFailureListener {
                        synchronized(tempList) {
                            if (tempList.none { it.id == cellId }) tempList.add(CellItem(cellId, ""))
                            loadedCount++
                            if (loadedCount == cells.size) finishLoading(tempList)
                        }
                    }
            }
        }
    }

    private fun finishLoading(tempList: MutableList<CellItem>) {
        tempList.sortWith(compareBy({ naturalSortKey(it.id).first }, { naturalSortKey(it.id).second }, { naturalSortKey(it.id).third }))
        activity?.runOnUiThread {
            cellsList.clear()
            cellsList.addAll(tempList)
            if (filteredCells != null && filterQuery.isNotEmpty()) {
                applyFilter(filterQuery, silent = true)
            } else {
                filteredCells = null
            }
            statusTextView.text = "Комірок: ${cellsList.size}"
            hideLoading()
            refreshAdapter()
            checkForDuplicates()
        }
    }

    private fun naturalSortKey(id: String): Triple<Int, String, Int> {
        val trimmed = id.trim()
        val simpleMatch = Regex("^([A-Za-z])(\\d+)$").find(trimmed)
        if (simpleMatch != null) {
            return Triple(0, simpleMatch.groupValues[1].uppercase(), simpleMatch.groupValues[2].toInt())
        }
        val complexMatch = Regex("^([A-Za-zА-Яа-яЁёІіЇїЄє ]+)(\\d+)$").find(trimmed)
        return if (complexMatch != null) {
            Triple(1, complexMatch.groupValues[1].uppercase(), complexMatch.groupValues[2].toInt())
        } else {
            Triple(2, trimmed.uppercase(), 0)
        }
    }

    private fun refreshAdapter() {
        cellsAdapter.updateList(displayList)
    }

    // ── Фільтр ─────────────────────────────────────────────────────────────────

    private fun applyFilter(article: String, silent: Boolean = false) {
        filterQuery = article
        FirebaseManager.findCellsWithArticle(article) { cellsWithArticle ->
            activity?.runOnUiThread {
                hideLoading()
                if (cellsWithArticle.isEmpty()) {
                    filteredCells = null
                    filterQuery = ""
                    if (!silent) {
                        showErrorDialog("Артикул не знайдено", "Артикул \"$article\" не знайдено в жодній комірці")
                        playErrorSound()
                    }
                } else {
                    val matchingIds = cellsWithArticle.keys
                    filteredCells = cellsList.filter { it.id in matchingIds }
                    statusTextView.text = "Знайдено: ${filteredCells!!.size} ячеек з \"$article\" (← назад для скидання)"
                }
                refreshAdapter()
            }
        }
    }

    private fun clearFilter() {
        filteredCells = null
        filterQuery = ""
        statusTextView.text = "Комірок: ${cellsList.size}"
        refreshAdapter()
    }

    // ── Пошук ──────────────────────────────────────────────────────────────────

    private fun handleSearch(query: String) {
        val normalizedQuery = normalizeBarcode(query)

        // 1. Точний збіг з існуючою ячейкою — відкриваємо її
        val exactCell = cellsList.find { it.id.equals(normalizedQuery, ignoreCase = true) }
        if (exactCell != null) {
            openCell(exactCell.id)
            return
        }

        // 2. Частковий збіг по назві або коментарю ячейки — підсвічуємо
        val foundCell = cellsList.find {
            it.id.contains(normalizedQuery, ignoreCase = true) ||
                    it.comment.contains(normalizedQuery, ignoreCase = true)
        }
        if (foundCell != null) {
            highlightCell(foundCell.id)
            return
        }

        showLoading("Пошук...")

        // 3. Штрих-код → артикул через локальну базу Excel
        val localArticle = getArticleFromLocalDatabase(normalizedQuery)
        if (localArticle != null) {
            applyFilter(localArticle)
            return
        }

        // 4. Прямий пошук артикулу у Firebase
        FirebaseManager.findCellsWithArticle(normalizedQuery) { cells ->
            if (cells.isNotEmpty()) {
                activity?.runOnUiThread { applyFilter(normalizedQuery) }
                return@findCellsWithArticle
            }
            // 5. Штрих-код → артикул через Firebase barcode_mapping
            FirebaseManager.getArticleByBarcode(normalizedQuery) { article ->
                if (article != null) {
                    applyFilter(article)
                } else {
                    // 6. Частковий збіг по артикулу ("7676-100" знайде "SX7676-100")
                    searchArticleByPartialMatch(normalizedQuery)
                }
            }
        }
    }

    private fun getArticleFromLocalDatabase(barcode: String): String? {
        return try {
            val prefs = requireContext().getSharedPreferences("SizeGridPrefs", Context.MODE_PRIVATE)
            val jsonString = prefs.getString("excel_data", null) ?: return null
            val json = JSONObject(jsonString)
            val barcodeJson = json.optJSONObject("barcodeToArticle") ?: return null
            barcodeJson.optString(barcode, null)
                ?: barcodeJson.optString("0$barcode", null)
                ?: if (barcode.startsWith("0")) barcodeJson.optString(barcode.substring(1), null) else null
        } catch (e: Exception) { null }
    }

    private fun normalizeBarcode(barcode: String): String {
        return if (barcode.startsWith("0") && barcode.length > 1) barcode.substring(1) else barcode
    }

    private fun searchArticleByPartialMatch(partialArticle: String) {
        FirebaseManager.cellsRef.get().addOnSuccessListener { snapshot ->
            val matchingArticles = mutableSetOf<String>()
            snapshot.children.forEach { cellSnapshot ->
                cellSnapshot.child("articles").children.forEach { articleSnapshot ->
                    val article = articleSnapshot.getValue(String::class.java) ?: return@forEach
                    if (article.contains(partialArticle, ignoreCase = true)) matchingArticles.add(article)
                }
            }
            FirebaseManager.getAllBarcodeMapping { mapping ->
                for ((_, article) in mapping) {
                    if (article.contains(partialArticle, ignoreCase = true)) matchingArticles.add(article)
                }
                activity?.runOnUiThread {
                    hideLoading()
                    when {
                        matchingArticles.isEmpty() -> {
                            showErrorDialog("Не знайдено", "Не знайдено артикулів за запитом \"$partialArticle\"")
                            playErrorSound()
                        }
                        matchingArticles.size == 1 -> applyFilter(matchingArticles.first())
                        else -> showMultipleArticlesDialog(partialArticle, matchingArticles.toList())
                    }
                }
            }
        }.addOnFailureListener {
            activity?.runOnUiThread {
                hideLoading()
                showErrorDialog("Помилка", "Не вдалося виконати пошук")
                playErrorSound()
            }
        }
    }

    private fun highlightCell(cellId: String) {
        highlightedCellId = cellId
        cellsAdapter.highlightedCellId = cellId
        refreshAdapter()
        val position = displayList.indexOfFirst { it.id == cellId }
        if (position >= 0) cellsListView.smoothScrollToPosition(position)
        view?.postDelayed({
            highlightedCellId = null
            cellsAdapter.highlightedCellId = null
            refreshAdapter()
        }, 3000)
    }

    private fun showMultipleArticlesDialog(query: String, articles: List<String>) {
        AlertDialog.Builder(requireContext())
            .setTitle("Знайдено артикулів: ${articles.size}")
            .setItems(articles.toTypedArray()) { _, which -> applyFilter(articles[which]) }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun openCell(cellId: String, highlightArticle: String? = null) {
        val intent = Intent(requireContext(), CellActivity::class.java)
        intent.putExtra("CELL_ID", cellId)
        highlightArticle?.let { intent.putExtra("HIGHLIGHT_ARTICLE", it) }
        startActivity(intent)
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

    // ── Дублі ──────────────────────────────────────────────────────────────────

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

    // ── Режим вибору ───────────────────────────────────────────────────────────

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
        if (position >= displayList.size) return
        val cellItem = displayList[position]
        if (selectedCells.contains(cellItem.id)) selectedCells.remove(cellItem.id)
        else selectedCells.add(cellItem.id)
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
                if (comment.isNotEmpty()) addCommentToSelectedCells(comment)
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
                        activity?.runOnUiThread {
                            Toast.makeText(requireContext(), "✓ Коментар додано", Toast.LENGTH_SHORT).show()
                            exitSelectionMode()
                            loadCellsList()
                        }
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
            .setPositiveButton("Так, видалити") { _, _ -> deleteSelectedCells() }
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
                        activity?.runOnUiThread {
                            Toast.makeText(requireContext(), "✓ Видалено ${selectedCells.size} комірок", Toast.LENGTH_SHORT).show()
                            exitSelectionMode()
                            loadCellsList()
                        }
                    }
                }
        }
    }

    // ── Клавіатура ─────────────────────────────────────────────────────────────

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

    // ── Excel ──────────────────────────────────────────────────────────────────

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
                        val normalized = if (barcode.startsWith("0") && barcode.length > 1) barcode.substring(1) else barcode
                        barcodeMapping[normalized] = article
                    }
                    if (i % 100 == 0) {
                        val progress = (i * 100) / totalRows
                        activity?.runOnUiThread { loadingTextView.text = "Обробка файлу... $progress%" }
                    }
                }
                workbook.close(); inputStream?.close()
                activity?.runOnUiThread { loadingTextView.text = "Збереження до бази даних..." }

                FirebaseManager.uploadBarcodeMapping(barcodeMapping) { success ->
                    activity?.runOnUiThread {
                        hideLoading()
                        if (success) {
                            statusTextView.text = "Завантажено штрих-кодів: ${barcodeMapping.size}"
                            Toast.makeText(requireContext(), "✓ Базу даних оновлено!", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(requireContext(), "Помилка завантаження в Firebase", Toast.LENGTH_LONG).show()
                        }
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

    // ── Адаптер ────────────────────────────────────────────────────────────────

    class CellListAdapter(
        private val context: Context,
        private var cells: List<CellItem>,
        private val cellsWithDuplicates: Set<String>,
        private val selectedCells: Set<String>,
        var highlightedCellId: String?
    ) : BaseAdapter() {

        var isSelectionMode = false

        fun updateList(newList: List<CellItem>) {
            cells = newList
            notifyDataSetChanged()
        }

        override fun getCount() = cells.size
        override fun getItem(position: Int) = cells[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_cell, parent, false)
            if (position >= cells.size) return view

            val cellItem = cells[position]
            view.findViewById<CheckBox>(R.id.cellCheckBox)?.apply {
                visibility = if (isSelectionMode) View.VISIBLE else View.GONE
                isChecked = selectedCells.contains(cellItem.id)
            }
            view.findViewById<TextView>(R.id.cellNameTextView)?.text = cellItem.id
            view.findViewById<TextView>(R.id.cellCommentTextView)?.text = cellItem.comment

            view.setBackgroundColor(when {
                highlightedCellId == cellItem.id -> Color.parseColor("#A5D6A7")
                cellsWithDuplicates.contains(cellItem.id) -> Color.parseColor("#FFCDD2")
                selectedCells.contains(cellItem.id) -> Color.parseColor("#BBDEFB")
                else -> Color.TRANSPARENT
            })
            return view
        }
    }
}