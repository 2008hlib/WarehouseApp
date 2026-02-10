package com.example.warehouseapp

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import org.apache.poi.ss.usermodel.WorkbookFactory
import java.io.InputStream

class SalesFragment : Fragment() {

    private lateinit var menuButton: ImageButton
    private lateinit var loadExcelButton: ImageButton
    private lateinit var statusTextView: TextView
    private lateinit var resultsListView: ListView
    private lateinit var loadingOverlay: LinearLayout
    private lateinit var loadingTextView: TextView
    private lateinit var selectAllCheckBox: CheckBox

    private val salesResults = mutableListOf<SaleResult>()
    private val checkedItems = mutableSetOf<Int>()
    private lateinit var salesAdapter: SalesAdapter

    private val PICK_EXCEL_FILE = 3

    data class SaleResult(
        val article: String,
        val size: String,
        val cellId: String
    )

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_sales, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        menuButton = view.findViewById(R.id.menuButton)
        loadExcelButton = view.findViewById(R.id.loadExcelButton)
        statusTextView = view.findViewById(R.id.statusTextView)
        resultsListView = view.findViewById(R.id.resultsListView)
        loadingOverlay = view.findViewById(R.id.loadingOverlay)
        loadingTextView = view.findViewById(R.id.loadingTextView)
        selectAllCheckBox = view.findViewById(R.id.selectAllCheckBox)

        salesAdapter = SalesAdapter(requireContext(), salesResults, checkedItems)
        resultsListView.adapter = salesAdapter

        menuButton.setOnClickListener {
            (activity as? MainActivity)?.openDrawer()
        }

        loadExcelButton.setOnClickListener {
            openFilePicker()
        }

        selectAllCheckBox.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                for (i in salesResults.indices) {
                    checkedItems.add(i)
                }
            } else {
                checkedItems.clear()
            }
            updateStatus()
            salesAdapter.notifyDataSetChanged()
        }

        resultsListView.setOnItemClickListener { _, _, position, _ ->
            showEditDialog(position)
        }

        resultsListView.setOnItemLongClickListener { _, _, position, _ ->
            showItemOptionsDialog(position)
            true
        }
    }
    override fun onResume() {
        super.onResume()
        if (salesResults.isNotEmpty()) {
            updateCellsFromFirebase()
        }
    }

    private fun updateCellsFromFirebase() {
        FirebaseManager.cellsRef.get().addOnSuccessListener { snapshot ->
            val articleToCells = mutableMapOf<String, String>()

            snapshot.children.forEach { cellSnapshot ->
                val cellId = cellSnapshot.key ?: return@forEach
                cellSnapshot.child("articles").children.forEach { articleSnapshot ->
                    val article = articleSnapshot.getValue(String::class.java) ?: return@forEach
                    articleToCells[article] = cellId
                }
            }

            var hasChanges = false
            val updatedResults = salesResults.mapIndexed { index, result ->
                var newCell = articleToCells[result.article]

                if (newCell == null) {
                    val baseArticle = normalizeArticleForSearch(result.article)
                    for ((storedArticle, cellId) in articleToCells) {
                        if (storedArticle.contains(baseArticle, ignoreCase = true) ||
                            normalizeArticleForSearch(storedArticle).contains(baseArticle, ignoreCase = true)) {
                            newCell = cellId
                            break
                        }
                    }
                }

                val updatedCell = newCell ?: ""
                if (updatedCell != result.cellId) {
                    hasChanges = true
                    SaleResult(result.article, result.size, updatedCell)
                } else {
                    result
                }
            }

            if (hasChanges) {
                salesResults.clear()
                salesResults.addAll(updatedResults)

                salesResults.sortWith(compareBy(
                    { extractLetters(it.cellId) },
                    { extractNumbers(it.cellId) }
                ))

                activity?.runOnUiThread {
                    salesAdapter.notifyDataSetChanged()
                }
            }
        }
    }
    private fun showEditDialog(position: Int) {
        val result = salesResults[position]

        val options = arrayOf("✏️ Редагувати", "🗑️ Видалити зі списку")

        AlertDialog.Builder(requireContext())
            .setTitle(result.article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        if (result.cellId.isNotEmpty()) {
                            openCell(result.cellId, result.article)
                        } else {
                            Toast.makeText(requireContext(), "Комірку не знайдено", Toast.LENGTH_SHORT).show()
                        }
                    }
                    1 -> {
                        salesResults.removeAt(position)
                        checkedItems.remove(position)
                        updateStatus()
                        salesAdapter.notifyDataSetChanged()
                        Toast.makeText(requireContext(), "✓ Видалено", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun showItemOptionsDialog(position: Int) {
        val result = salesResults[position]

        val options = arrayOf(
            "📋 Скопіювати артикул",
            "📦 Знайти комірку",
            "📐 Розмірна сітка",
            "🌐 Знайти в інтернеті"
        )

        AlertDialog.Builder(requireContext())
            .setTitle(result.article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> copyToClipboard(result.article)
                    1 -> {
                        if (result.cellId.isNotEmpty()) {
                            openCell(result.cellId, result.article)
                        } else {
                            findCell(result.article)
                        }
                    }
                    2 -> openSizeGrid(result.article)
                    3 -> searchInInternet(result.article)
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

    private fun findCell(article: String) {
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

    private fun openSizeGrid(article: String) {
        val intent = Intent(requireContext(), MainActivity::class.java)
        intent.putExtra("OPEN_SIZE_GRID", true)
        intent.putExtra("SEARCH_ARTICLE", normalizeArticleForSearch(article))
        startActivity(intent)
    }

    private fun searchInInternet(article: String) {
        val normalizedArticle = normalizeArticleForSearch(article)
        val url = "https://www.google.com/search?q=$normalizedArticle"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        startActivity(intent)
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

                    if (article.isNotEmpty()) {
                        articlesToFind.add(Pair(article, size))
                    }

                    if (i % 50 == 0) {
                        val progress = (i * 100) / sheet.physicalNumberOfRows
                        activity?.runOnUiThread {
                            loadingTextView.text = "Читання файлу... $progress%"
                        }
                    }
                }

                workbook.close()
                inputStream?.close()

                activity?.runOnUiThread {
                    loadingTextView.text = "Пошук артикулів у комірках..."
                }

                searchArticlesInCells(articlesToFind)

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

    private fun searchArticlesInCells(articlesToFind: List<Pair<String, String>>) {
        FirebaseManager.cellsRef.get().addOnSuccessListener { snapshot ->
            salesResults.clear()

            val articleToCells = mutableMapOf<String, MutableList<String>>()

            snapshot.children.forEach { cellSnapshot ->
                val cellId = cellSnapshot.key ?: return@forEach
                cellSnapshot.child("articles").children.forEach { articleSnapshot ->
                    val article = articleSnapshot.getValue(String::class.java) ?: return@forEach
                    articleToCells.getOrPut(article) { mutableListOf() }.add(cellId)
                }
            }

            for ((article, size) in articlesToFind) {
                val baseArticle = normalizeArticleForSearch(article)

                var foundCellId: String? = null

                if (articleToCells.containsKey(article)) {
                    foundCellId = articleToCells[article]?.firstOrNull()
                }

                if (foundCellId == null) {
                    for ((storedArticle, cells) in articleToCells) {
                        if (storedArticle.contains(baseArticle, ignoreCase = true) ||
                            normalizeArticleForSearch(storedArticle).contains(baseArticle, ignoreCase = true)) {
                            foundCellId = cells.firstOrNull()
                            break
                        }
                    }
                }

                if (foundCellId == null && baseArticle.length >= 10) {
                    val searchPrefix = baseArticle.take(10)
                    for ((storedArticle, cells) in articleToCells) {
                        if (storedArticle.startsWith(searchPrefix, ignoreCase = true) ||
                            normalizeArticleForSearch(storedArticle).startsWith(searchPrefix, ignoreCase = true)) {
                            foundCellId = cells.firstOrNull()
                            break
                        }
                    }
                }

                if (foundCellId != null) {
                    salesResults.add(SaleResult(article, size, foundCellId))
                }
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
                statusTextView.text = "Помилка пошуку"
                Toast.makeText(requireContext(), "Помилка: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun updateStatus() {
        val checked = checkedItems.size
        val total = salesResults.size
        statusTextView.text = if (checked > 0) {
            "Відмічено: $checked з $total"
        } else {
            "Знайдено: $total"
        }
    }

    private fun extractLetters(cellId: String): String {
        return cellId.filter { it.isLetter() }.uppercase()
    }

    private fun extractNumbers(cellId: String): Int {
        return cellId.filter { it.isDigit() }.toIntOrNull() ?: 0
    }

    private fun normalizeArticleForSearch(article: String): String {
        val parts = article.split(".")
        return if (parts.size > 3 && parts.last().matches(Regex("^[A-Z]{1,3}$"))) {
            parts.dropLast(1).joinToString(".")
        } else {
            article
        }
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

    inner class SalesAdapter(
        private val context: Context,
        private val results: List<SaleResult>,
        private val checkedItems: MutableSet<Int>
    ) : ArrayAdapter<SaleResult>(context, R.layout.item_sale, results) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_sale, parent, false)

            val result = results[position]

            val checkBox: CheckBox? = view.findViewById(R.id.saleCheckBox)
            val articleTextView: TextView? = view.findViewById(R.id.articleTextView)
            val sizeTextView: TextView? = view.findViewById(R.id.sizeTextView)
            val cellTextView: TextView? = view.findViewById(R.id.cellTextView)

            articleTextView?.text = result.article
            sizeTextView?.text = result.size
            cellTextView?.text = result.cellId

            checkBox?.setOnCheckedChangeListener(null)
            checkBox?.isChecked = checkedItems.contains(position)

            checkBox?.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) {
                    checkedItems.add(position)
                } else {
                    checkedItems.remove(position)
                }
                updateStatus()

                selectAllCheckBox.setOnCheckedChangeListener(null)
                selectAllCheckBox.isChecked = checkedItems.size == results.size
                selectAllCheckBox.setOnCheckedChangeListener { _, checked ->
                    if (checked) {
                        for (i in results.indices) {
                            checkedItems.add(i)
                        }
                    } else {
                        checkedItems.clear()
                    }
                    updateStatus()
                    notifyDataSetChanged()
                }
            }

            if (checkedItems.contains(position)) {
                view.setBackgroundColor(Color.parseColor("#C8E6C9"))
            } else {
                view.setBackgroundColor(Color.parseColor("#E8F5E9"))
            }

            cellTextView?.setTextColor(Color.parseColor("#388E3C"))

            return view
        }
    }
}