package com.example.warehouseapp

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class CellActivity : AppCompatActivity() {

    companion object {
        const val CELL_ID = "CELL_ID"
        const val HIGHLIGHT_ARTICLE = "HIGHLIGHT_ARTICLE"
    }

    private lateinit var cellIdTextView: TextView
    private lateinit var commentEditText: EditText
    private lateinit var searchEditText: EditText
    private lateinit var keyboardButton: ImageButton
    private lateinit var articlesListView: ListView

    private lateinit var feedback: Feedback
    private lateinit var adapter: ArticleAdapter

    private var cellId = ""
    private var highlightPending: String? = null

    /** Комірку видалено — коментар більше не зберігаємо, щоб не воскресити порожню комірку. */
    private var cellGone = false

    private val articles = mutableListOf<ArticleItem>()

    private class ArticleItem(val article: String, val comment: String)

    private val storeListener: () -> Unit = { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_cell)

        cellIdTextView = findViewById(R.id.cellIdTextView)
        commentEditText = findViewById(R.id.commentEditText)
        searchEditText = findViewById(R.id.searchEditText)
        keyboardButton = findViewById(R.id.keyboardButton)
        articlesListView = findViewById(R.id.articlesListView)

        feedback = Feedback(this)

        cellId = intent.getStringExtra(CELL_ID) ?: ""
        highlightPending = intent.getStringExtra(HIGHLIGHT_ARTICLE)

        if (cellId.isEmpty()) {
            toast("Помилка: ID комірки не вказано", long = true)
            finish()
            return
        }

        cellIdTextView.text = "Комірка: $cellId"

        adapter = ArticleAdapter(this, articles)
        articlesListView.adapter = adapter

        searchEditText.lockSoftKeyboard()
        searchEditText.setOnEditorActionListener { _, _, _ ->
            val input = searchEditText.text.toString().trim()
            if (input.isNotEmpty()) {
                handleInput(input)
                searchEditText.text.clear()
            }
            true
        }

        keyboardButton.setOnClickListener { searchEditText.toggleKeyboard() }
        cellIdTextView.setOnClickListener { showCellOptionsDialog() }
        commentEditText.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) saveCellComment() }
        articlesListView.setOnItemClickListener { _, _, position, _ -> showArticleOptionsDialog(position) }
        articlesListView.setOnItemLongClickListener { _, _, position, _ ->
            showArticleLongPressDialog(position)
            true
        }

        CellStore.addListener(storeListener)
        CellStore.whenReady { render() }
    }

    override fun onResume() {
        super.onResume()
        searchEditText.requestFocus()
        searchEditText.hideKeyboard()
    }

    override fun onPause() {
        super.onPause()
        saveCellComment()
    }

    override fun onDestroy() {
        super.onDestroy()
        CellStore.removeListener(storeListener)
        if (::feedback.isInitialized) feedback.release()
    }

    // ── Відображення ───────────────────────────────────────────────────────

    /** Перемальовує екран з живого знімка. Викликається при кожній зміні в базі. */
    private fun render() {
        val snap = CellStore.snapshot ?: return
        val cell = snap.byId[cellId]

        articles.clear()
        var highlightPosition = -1
        if (cell != null) {
            cell.articles.forEachIndexed { i, article -> articles.add(ArticleItem(article, cell.articleComments[i])) }

            // Не перезаписуємо коментар, поки його редагують
            if (!commentEditText.hasFocus() && commentEditText.text.toString() != cell.comment) {
                commentEditText.setText(cell.comment)
            }

            highlightPending?.let { target ->
                highlightPending = null
                val targetBase = Text.articleBase(target)
                highlightPosition = articles.indexOfFirst {
                    it.article.contains(target, ignoreCase = true) ||
                            Text.articleBase(it.article).contains(targetBase, ignoreCase = true)
                }
            }
        }

        adapter.duplicates = snap.duplicates
        adapter.cellId = cellId
        adapter.highlighted = highlightPosition
        adapter.notifyDataSetChanged()

        if (highlightPosition >= 0) {
            articlesListView.smoothScrollToPosition(highlightPosition)
            articlesListView.postDelayed({
                adapter.highlighted = -1
                adapter.notifyDataSetChanged()
            }, 3000)
        }
    }

    private fun saveCellComment() {
        if (cellGone) return
        val cell = CellStore.snapshot?.byId?.get(cellId) ?: return
        val text = commentEditText.text.toString().trim()
        if (text != cell.comment) CellStore.setCellComment(cellId, text)
    }

    // ── Скан / додавання ───────────────────────────────────────────────────

    private fun handleInput(input: String) {
        // Є літери — це артикул, а не штрихкод
        if (input.any { it.isLetter() }) {
            addScanned(input)
            return
        }
        Catalog.resolveBarcode(input) { article ->
            if (article != null) {
                addScanned(article)
            } else {
                feedback.error()
                toast("❌ Штрих-код не знайдено в базі: $input")
            }
        }
    }

    private fun addScanned(article: String) {
        CellStore.whenReady {
            val cells = CellStore.snapshot?.cellsFor(article).orEmpty()
            when {
                cells.isEmpty() -> addArticle(article)
                cellId in cells -> showDuplicateInSameCellDialog(article)
                else -> showDuplicateInOtherCellDialog(article, cells)
            }
        }
    }

    private fun addArticle(article: String) {
        // Звук одразу: локальний індекс оновлюється миттєво, підтвердження сервера може йти довше
        feedback.success()
        CellStore.addArticle(cellId, article) { ok ->
            if (!ok) {
                feedback.error()
                toast("Помилка додавання")
            }
        }
    }

    private fun showDuplicateInSameCellDialog(article: String) {
        feedback.warning()
        AlertDialog.Builder(this)
            .setTitle("⚠️ Артикул вже в цій комірці")
            .setMessage("Артикул \"$article\" вже є в комірці $cellId.\n\nДодати копію?")
            .setPositiveButton("Так, додати") { _, _ -> addArticle(article) }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showDuplicateInOtherCellDialog(article: String, cells: List<String>) {
        feedback.warning()
        AlertDialog.Builder(this)
            .setTitle("⚠️ Артикул знайдено в інших комірках")
            .setMessage("Артикул \"$article\" знайдено в: ${cells.joinToString(", ")}\n\nЩо зробити?")
            .setPositiveButton("Додати копію") { _, _ -> addArticle(article) }
            .setNeutralButton("Перемістити сюди") { _, _ ->
                CellStore.moveArticle(article, cells.first(), cellId) { ok ->
                    if (ok) feedback.success() else {
                        feedback.error()
                        toast("Помилка переміщення")
                    }
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    // ── Дії з артикулом ────────────────────────────────────────────────────

    private fun showArticleOptionsDialog(position: Int) {
        val item = articles.getOrNull(position) ?: return
        AlertDialog.Builder(this)
            .setTitle(item.article)
            .setItems(arrayOf("✏️ Редагувати", "🗑️ Видалити")) { _, which ->
                when (which) {
                    0 -> showEditArticleDialog(position)
                    1 -> showDeleteArticleDialog(position)
                }
            }
            .show()
    }

    private fun showArticleLongPressDialog(position: Int) {
        val item = articles.getOrNull(position) ?: return
        val options = arrayOf("📋 Скопіювати в буфер", "💬 Додати коментар", "📐 Розмірна сітка", "🌐 Знайти в інтернеті")
        AlertDialog.Builder(this)
            .setTitle(item.article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> copyArticle(item.article)
                    1 -> showAddArticleCommentDialog(position)
                    2 -> openSizeGrid(item.article)
                    3 -> searchInInternet(item.article)
                }
            }
            .show()
    }

    private fun showAddArticleCommentDialog(position: Int) {
        val item = articles.getOrNull(position) ?: return
        val input = EditText(this)
        input.setText(item.comment)
        input.hint = "Коментар до артикулу"

        AlertDialog.Builder(this)
            .setTitle("Коментар")
            .setMessage("Артикул: ${item.article}")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                CellStore.setArticleComment(cellId, position, input.text.toString().trim()) { ok ->
                    toast(if (ok) "✓ Коментар збережено" else "Помилка збереження")
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showEditArticleDialog(position: Int) {
        val item = articles.getOrNull(position) ?: return
        val input = EditText(this)
        input.setText(item.article)

        AlertDialog.Builder(this)
            .setTitle("Редагувати артикул")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                val newArticle = input.text.toString().trim()
                if (newArticle.isNotEmpty()) {
                    CellStore.updateArticle(cellId, position, item.article, newArticle) { ok ->
                        toast(if (ok) "✓ Артикул оновлено" else "Помилка оновлення")
                    }
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showDeleteArticleDialog(position: Int) {
        val item = articles.getOrNull(position) ?: return
        AlertDialog.Builder(this)
            .setTitle("⚠️ Видалити артикул?")
            .setMessage("Видалити \"${item.article}\" з комірки $cellId?")
            .setPositiveButton("Так, видалити") { _, _ -> deleteArticle(position, item.article) }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun deleteArticle(position: Int, article: String) {
        val wasLast = articles.size <= 1
        CellStore.removeArticle(cellId, position, article) { ok ->
            if (ok) {
                toast("✓ Артикул видалено")
                // Остання позиція видаляє і саму комірку
                if (wasLast) {
                    cellGone = true
                    finish()
                }
            } else {
                toast("Помилка видалення")
            }
        }
    }

    // ── Дії з коміркою ─────────────────────────────────────────────────────

    private fun showCellOptionsDialog() {
        AlertDialog.Builder(this)
            .setTitle("Комірка: $cellId")
            .setItems(arrayOf("✏️ Перейменувати комірку", "🗑️ Видалити комірку")) { _, which ->
                when (which) {
                    0 -> showRenameCellDialog()
                    1 -> showDeleteCellDialog()
                }
            }
            .show()
    }

    private fun showRenameCellDialog() {
        val input = EditText(this)
        input.setText(cellId)

        AlertDialog.Builder(this)
            .setTitle("Перейменувати комірку")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                val newId = input.text.toString().trim()
                if (newId.isNotEmpty() && newId != cellId) renameCell(newId)
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun renameCell(newId: String) {
        if (!isValidCellId(newId)) {
            toast(INVALID_CELL_ID_MESSAGE, long = true)
            return
        }
        CellStore.renameCell(cellId, newId) { ok ->
            if (ok) {
                cellId = newId
                cellIdTextView.text = "Комірка: $cellId"
                render()
                toast("✓ Комірку перейменовано")
            } else {
                toast("Не вдалося перейменувати: назва \"$newId\" вже зайнята", long = true)
            }
        }
    }

    private fun showDeleteCellDialog() {
        AlertDialog.Builder(this)
            .setTitle("⚠️ Видалити комірку?")
            .setMessage("Ви впевнені, що хочете видалити комірку $cellId з усіма артикулами?\n\nЦю дію не можна скасувати!")
            .setPositiveButton("Так, видалити") { _, _ ->
                CellStore.deleteCells(listOf(cellId)) { ok ->
                    if (ok) {
                        cellGone = true
                        toast("✓ Комірку видалено")
                        finish()
                    } else {
                        toast("Помилка видалення")
                    }
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    // ── Адаптер ────────────────────────────────────────────────────────────

    private class ArticleAdapter(
        private val context: Context,
        private val items: List<ArticleItem>
    ) : BaseAdapter() {

        var duplicates: Set<String> = emptySet()
        var highlighted = -1
        var cellId: String = ""

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_cell_article, parent, false)
            val item = items[position]
            val text1 = view.findViewById<TextView>(android.R.id.text1)
            val text2 = view.findViewById<TextView>(android.R.id.text2)

            text1.text = item.article
            text2.text = item.comment.ifEmpty { "—" }
            text2.setTextColor(if (item.comment.isNotEmpty()) Color.DKGRAY else Color.LTGRAY)

            view.findViewById<TextView>(R.id.otherCellTextView).apply {
                val others = if (item.article in duplicates) {
                    CellStore.snapshot?.cellsFor(item.article).orEmpty().filter { it != cellId }
                } else emptyList()
                text = if (others.size > 3) others.take(3).joinToString(", ") + " …" else others.joinToString(", ")
                visibility = if (others.isEmpty()) View.GONE else View.VISIBLE
            }

            view.setBackgroundColor(
                when {
                    position == highlighted -> Color.parseColor("#A5D6A7")
                    item.article in duplicates -> Color.parseColor("#FFCDD2")
                    else -> Color.TRANSPARENT
                }
            )
            return view
        }
    }
}
