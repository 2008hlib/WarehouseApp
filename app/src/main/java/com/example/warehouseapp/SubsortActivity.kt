package com.example.warehouseapp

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
import android.widget.ListView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class SubsortActivity : AppCompatActivity() {

    private lateinit var backButton: ImageButton
    private lateinit var clearButton: ImageButton
    private lateinit var saveButton: ImageButton
    private lateinit var statusTextView: TextView
    private lateinit var subsortListView: ListView

    private val subsortItems = mutableListOf<SubsortItem>()
    private lateinit var subsortAdapter: SubsortAdapter

    companion object {
        const val PREFS_NAME = "WarehouseAppPrefs"
        const val SUBSORT_DATA = "subsort_data_v3"  // Новое имя!
    }

    data class SubsortItem(
        val article: String,
        val size: String,
        var quantity: Int,
        var cell: String,
        var comment: String = "",
        var isDone: Boolean = false
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_subsort)

        backButton = findViewById(R.id.backButton)
        clearButton = findViewById(R.id.clearButton)
        saveButton = findViewById(R.id.saveButton)
        statusTextView = findViewById(R.id.statusTextView)
        subsortListView = findViewById(R.id.subsortListView)

        subsortAdapter = SubsortAdapter(this, subsortItems)
        subsortListView.adapter = subsortAdapter

        loadData()

        backButton.setOnClickListener {
            saveData()
            finish()
        }

        clearButton.setOnClickListener {
            showClearConfirmDialog()
        }

        saveButton.setOnClickListener {
            sortAndSave()
        }

        subsortListView.setOnItemClickListener { _, _, position, _ ->
            showEditDialog(position)
        }

        subsortListView.setOnItemLongClickListener { _, _, position, _ ->
            showItemOptionsDialog(position)
            true
        }
    }

    override fun onPause() {
        super.onPause()
        saveData()
    }
    override fun onResume() {
        super.onResume()
        loadData()
    }
    private fun loadData() {
        subsortItems.clear()

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedData = prefs.getString(SUBSORT_DATA, "") ?: ""

        if (savedData.isNotEmpty()) {
            savedData.split("\n").forEach { line ->
                if (line.isNotEmpty()) {
                    val parts = line.split("|")
                    if (parts.size >= 3) {
                        val article = parts[0]
                        val size = parts[1]
                        val quantity = parts[2].toIntOrNull() ?: 1
                        val cell = if (parts.size >= 4) parts[3] else ""
                        val comment = if (parts.size >= 5) parts[4] else ""
                        val isDone = if (parts.size >= 6) parts[5] == "1" else false

                        subsortItems.add(SubsortItem(article, size, quantity, cell, comment, isDone))
                    }
                }
            }
        }

        sortItems()
        updateStatus()
        subsortAdapter.notifyDataSetChanged()

        // Обновляем ячейки из Firebase
        updateCellsFromFirebase()
    }

    private fun updateCellsFromFirebase() {
        if (subsortItems.isEmpty()) return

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

            subsortItems.forEachIndexed { index, item ->
                // Якщо комірка вже заповнена вручну — не чіпаємо
                if (item.cell.isNotEmpty()) return@forEachIndexed

                var newCell = articleToCells[item.article]

                if (newCell == null) {
                    for ((storedArticle, cellId) in articleToCells) {
                        if (storedArticle.contains(item.article, ignoreCase = true) ||
                            item.article.contains(storedArticle, ignoreCase = true)) {
                            newCell = cellId
                            break
                        }
                    }
                }

                val updatedCell = newCell ?: ""
                if (updatedCell != item.cell) {
                    subsortItems[index] = item.copy(cell = updatedCell)
                    hasChanges = true
                }
            }

            if (hasChanges) {
                saveData()
                sortItems()
                subsortAdapter.notifyDataSetChanged()
            }
        }
    }

    private fun saveData() {
        val dataBuilder = StringBuilder()

        subsortItems.forEach { item ->
            val doneFlag = if (item.isDone) "1" else "0"
            val comment = item.comment.replace("|", "").replace("\n", " ")  // Защита от спецсимволов
            dataBuilder.append("${item.article}|${item.size}|${item.quantity}|${item.cell}|$comment|$doneFlag\n")
        }

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(SUBSORT_DATA, dataBuilder.toString())
            .commit()  // commit вместо apply для гарантированного сохранения
    }

    private fun sortAndSave() {
        sortItems()
        saveData()
        subsortAdapter.notifyDataSetChanged()
        Toast.makeText(this, "✓ Збережено та відсортовано", Toast.LENGTH_SHORT).show()
    }

    private fun sortItems() {
        subsortItems.sortWith(compareBy(
            { it.isDone }, // Сначала невыполненные
            { extractLetters(it.cell) }, // По буквам ячейки
            { extractNumbers(it.cell) } // По цифрам ячейки
        ))
    }

    private fun extractLetters(cellId: String): String {
        return cellId.filter { it.isLetter() }.uppercase()
    }

    private fun extractNumbers(cellId: String): Int {
        return cellId.filter { it.isDigit() }.toIntOrNull() ?: 0
    }

    private fun updateStatus() {
        val total = subsortItems.size
        val done = subsortItems.count { it.isDone }
        statusTextView.text = "Позицій: $total | Виконано: $done"
    }

    private fun showClearConfirmDialog() {
        if (subsortItems.isEmpty()) {
            Toast.makeText(this, "Список вже порожній", Toast.LENGTH_SHORT).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("⚠️ Очистити список?")
            .setMessage("Ви впевнені, що хочете очистити весь список підсорту?\n\nЦю дію не можна скасувати!")
            .setPositiveButton("Так, очистити") { _, _ ->
                subsortItems.clear()
                saveData()
                updateStatus()
                subsortAdapter.notifyDataSetChanged()
                Toast.makeText(this, "✓ Список очищено", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showEditDialog(position: Int) {
        val item = subsortItems[position]

        val options = arrayOf("✏️ Змінити кількість", "🗑️ Видалити")

        AlertDialog.Builder(this)
            .setTitle("${item.article} (${item.size})")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showEditQuantityDialog(position)
                    1 -> showDeleteConfirmDialog(position)
                }
            }
            .show()
    }

    private fun showEditQuantityDialog(position: Int) {
        val item = subsortItems[position]
        val input = EditText(this)
        input.setText(item.quantity.toString())
        input.inputType = android.text.InputType.TYPE_CLASS_NUMBER

        AlertDialog.Builder(this)
            .setTitle("Змінити кількість")
            .setMessage("Артикул: ${item.article}\nРозмір: ${item.size}")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                val newQuantity = input.text.toString().toIntOrNull() ?: 1
                if (newQuantity > 0) {
                    subsortItems[position] = item.copy(quantity = newQuantity)
                    saveData()
                    subsortAdapter.notifyDataSetChanged()
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showDeleteConfirmDialog(position: Int) {
        val item = subsortItems[position]

        AlertDialog.Builder(this)
            .setTitle("⚠️ Видалити?")
            .setMessage("Видалити ${item.article} (${item.size})?")
            .setPositiveButton("Да") { _, _ ->
                subsortItems.removeAt(position)
                saveData()
                updateStatus()
                subsortAdapter.notifyDataSetChanged()
                Toast.makeText(this, "✓ Видалено", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showItemOptionsDialog(position: Int) {
        val item = subsortItems[position]

        val options = arrayOf(
            "📋 Скопіювати артикул",
            "💬 Коментар",
            "📦 Знайти комірку",
            "📐 Розмірна сітка",
            "🌐 Знайти в інтернеті"
        )

        AlertDialog.Builder(this)
            .setTitle(item.article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> copyToClipboard(item.article)
                    1 -> showCommentDialog(position)
                    2 -> findCell(item)
                    3 -> openSizeGrid(item.article)
                    4 -> searchInInternet(item.article)
                }
            }
            .show()
    }

    private fun copyToClipboard(text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("article", text)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(this, "✓ Скопійовано: $text", Toast.LENGTH_SHORT).show()
    }

    private fun showCommentDialog(position: Int) {
        val item = subsortItems[position]
        val input = EditText(this)
        input.setText(item.comment)
        input.hint = "Коментар"

        AlertDialog.Builder(this)
            .setTitle("Коментар")
            .setMessage("Артикул: ${item.article}")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                val comment = input.text.toString().trim()
                subsortItems[position] = item.copy(comment = comment)
                saveData()
                subsortAdapter.notifyDataSetChanged()
                Toast.makeText(this, "✓ Коментар збережено", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }
    private fun showEditCellDialog(position: Int) {
        val item = subsortItems[position]
        val input = EditText(this)
        input.setText(item.cell)
        input.hint = "Комірка"
        input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS

        val dialog = AlertDialog.Builder(this)
            .setView(input)
            .create()

        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                val newCell = input.text.toString().trim().uppercase()
                subsortItems[position] = item.copy(cell = newCell)
                saveData()
                sortItems()
                subsortAdapter.notifyDataSetChanged()
                dialog.dismiss()
                true
            } else {
                false
            }
        }

        dialog.show()
    }
    private fun findCell(item: SubsortItem) {
        if (item.cell.isNotEmpty()) {
            openCell(item.cell, item.article)
        } else {
            FirebaseManager.findCellsWithArticle(item.article) { cells ->
                runOnUiThread {
                    if (cells.isEmpty()) {
                        Toast.makeText(this, "Комірку не знайдено", Toast.LENGTH_SHORT).show()
                    } else {
                        openCell(cells.keys.first(), item.article)
                    }
                }
            }
        }
    }

    private fun openCell(cellId: String, highlightArticle: String) {
        val intent = Intent(this, CellActivity::class.java)
        intent.putExtra("CELL_ID", cellId)
        intent.putExtra("HIGHLIGHT_ARTICLE", highlightArticle)
        startActivity(intent)
    }

    private fun openSizeGrid(article: String) {
        val intent = Intent(this, MainActivity::class.java)
        intent.putExtra("OPEN_SIZE_GRID", true)
        intent.putExtra("SEARCH_ARTICLE", article)
        startActivity(intent)
    }

    private fun searchInInternet(article: String) {
        val url = "https://www.google.com/search?q=$article"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        startActivity(intent)
    }

    inner class SubsortAdapter(
        private val context: Context,
        private val items: MutableList<SubsortItem>
    ) : ArrayAdapter<SubsortItem>(context, R.layout.item_subsort, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_subsort, parent, false)

            val item = items[position]

            val numberTextView: TextView = view.findViewById(R.id.numberTextView)
            val articleTextView: TextView = view.findViewById(R.id.articleTextView)
            val commentTextView: TextView = view.findViewById(R.id.commentTextView)
            val sizeTextView: TextView = view.findViewById(R.id.sizeTextView)
            val quantityTextView: TextView = view.findViewById(R.id.quantityTextView)
            val cellTextView: TextView = view.findViewById(R.id.cellTextView)
            // Клик по ячейке для редактирования
            cellTextView.setOnClickListener {
                showEditCellDialog(position)
            }
            val doneCheckBox: CheckBox = view.findViewById(R.id.doneCheckBox)

            numberTextView.text = (position + 1).toString()
            articleTextView.text = item.article
            sizeTextView.text = item.size
            quantityTextView.text = item.quantity.toString()
            cellTextView.text = if (item.cell.isNotEmpty()) item.cell else "—"

            if (item.comment.isNotEmpty()) {
                commentTextView.text = item.comment
                commentTextView.visibility = View.VISIBLE
            } else {
                commentTextView.visibility = View.GONE
            }

            doneCheckBox.setOnCheckedChangeListener(null)
            doneCheckBox.isChecked = item.isDone

            doneCheckBox.setOnCheckedChangeListener { _, isChecked ->
                items[position] = item.copy(isDone = isChecked)
                saveData()
                sortItems()
                updateStatus()
                notifyDataSetChanged()
            }

            if (item.isDone) {
                view.setBackgroundColor(Color.parseColor("#E0E0E0"))
                articleTextView.setTextColor(Color.parseColor("#888888"))
                sizeTextView.setTextColor(Color.parseColor("#888888"))
                quantityTextView.setTextColor(Color.parseColor("#888888"))
                cellTextView.setTextColor(Color.parseColor("#888888"))
            } else {
                view.setBackgroundColor(Color.WHITE)
                articleTextView.setTextColor(Color.parseColor("#000000"))
                sizeTextView.setTextColor(Color.parseColor("#333333"))
                quantityTextView.setTextColor(Color.parseColor("#333333"))
                cellTextView.setTextColor(Color.parseColor("#1976D2"))
            }

            return view
        }
    }
}