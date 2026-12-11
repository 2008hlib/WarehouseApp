package com.example.warehouseapp

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.appcompat.app.AppCompatActivity

class CellActivity : AppCompatActivity() {

    private lateinit var cellIdTextView: TextView
    private lateinit var commentEditText: EditText
    private lateinit var searchEditText: EditText
    private lateinit var keyboardButton: ImageButton
    private lateinit var articlesListView: ListView

    private var cellId: String = ""
    private val articlesList = mutableListOf<ArticleItem>()
    private lateinit var articlesAdapter: ArticleAdapter

    private lateinit var toneGenerator: ToneGenerator
    private lateinit var vibrator: Vibrator

    private var highlightArticle: String? = null

    data class ArticleItem(
        val article: String,
        var comment: String = ""
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_cell)

        cellIdTextView = findViewById(R.id.cellIdTextView)
        commentEditText = findViewById(R.id.commentEditText)
        searchEditText = findViewById(R.id.searchEditText)
        keyboardButton = findViewById(R.id.keyboardButton)
        articlesListView = findViewById(R.id.articlesListView)

        toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

        cellId = intent.getStringExtra("CELL_ID") ?: ""
        highlightArticle = intent.getStringExtra("HIGHLIGHT_ARTICLE")

        if (cellId.isEmpty()) {
            Toast.makeText(this, "Помилка: ID комірки не вказано", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        cellIdTextView.text = "Комірка: $cellId"

        articlesAdapter = ArticleAdapter(this, articlesList, highlightArticle)
        articlesListView.adapter = articlesAdapter

        loadCellData()

        searchEditText.showSoftInputOnFocus = false
        searchEditText.requestFocus()

        searchEditText.setOnEditorActionListener { _, _, _ ->
            val input = searchEditText.text.toString().trim()
            if (input.isNotEmpty()) {
                handleBarcodeInput(input)
                searchEditText.text.clear()
            }
            true
        }

        keyboardButton.setOnClickListener {
            toggleKeyboard()
        }

        cellIdTextView.setOnClickListener {
            showCellOptionsDialog()
        }

        commentEditText.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                saveCellComment()
            }
        }

        articlesListView.setOnItemClickListener { _, _, position, _ ->
            showArticleOptionsDialog(position)
        }

        articlesListView.setOnItemLongClickListener { _, _, position, _ ->
            showArticleLongPressDialog(position)
            true
        }
    }

    override fun onResume() {
        super.onResume()
        searchEditText.requestFocus()
        hideKeyboard()
    }

    override fun onPause() {
        super.onPause()
        saveCellComment()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::toneGenerator.isInitialized) {
            toneGenerator.release()
        }
    }

    private fun loadCellData() {
        FirebaseManager.cellsRef.child(cellId).child("comment").get()
            .addOnSuccessListener { snapshot ->
                val comment = snapshot.getValue(String::class.java) ?: ""
                commentEditText.setText(comment)
            }

        loadArticles()
    }

    private fun loadArticles() {
        FirebaseManager.cellsRef.child(cellId).get()
            .addOnSuccessListener { snapshot ->
                articlesList.clear()

                snapshot.child("articles").children.forEachIndexed { index, articleSnapshot ->
                    val article = articleSnapshot.getValue(String::class.java) ?: return@forEachIndexed
                    val commentKey = "article_comments/$index"
                    val comment = snapshot.child(commentKey).getValue(String::class.java) ?: ""
                    articlesList.add(ArticleItem(article, comment))
                }

                articlesAdapter.notifyDataSetChanged()

                highlightArticle?.let { highlight ->
                    val position = articlesList.indexOfFirst {
                        it.article.contains(highlight, ignoreCase = true) ||
                                normalizeArticleForSearch(it.article).contains(normalizeArticleForSearch(highlight), ignoreCase = true)
                    }
                    if (position >= 0) {
                        articlesListView.smoothScrollToPosition(position)
                        articlesAdapter.highlightedPosition = position

                        articlesListView.postDelayed({
                            articlesAdapter.highlightedPosition = -1
                            articlesAdapter.notifyDataSetChanged()
                        }, 3000)
                    }
                }

                checkForDuplicates()
            }
    }

    private fun normalizeArticleForSearch(article: String): String {
        val parts = article.split(".")
        return if (parts.size > 3 && parts.last().matches(Regex("^[A-Z]{1,3}$"))) {
            parts.dropLast(1).joinToString(".")
        } else article
    }

    private fun checkForDuplicates() {
        FirebaseManager.cellsRef.get().addOnSuccessListener { snapshot ->
            val articleCounts = mutableMapOf<String, Int>()

            snapshot.children.forEach { cellSnapshot ->
                cellSnapshot.child("articles").children.forEach { articleSnapshot ->
                    val article = articleSnapshot.getValue(String::class.java) ?: return@forEach
                    articleCounts[article] = (articleCounts[article] ?: 0) + 1
                }
            }

            val duplicates = articleCounts.filter { it.value > 1 }.keys
            articlesAdapter.duplicateArticles = duplicates
            articlesAdapter.notifyDataSetChanged()
        }
    }

    private fun saveCellComment() {
        val comment = commentEditText.text.toString().trim()
        FirebaseManager.cellsRef.child(cellId).child("comment").setValue(comment)
    }

    private fun handleBarcodeInput(input: String) {
        // Якщо введено артикул напряму (містить літери) — додаємо без пошуку по штрих-коду
        if (isArticleInput(input)) {
            checkAndAddArticle(input)
            return
        }

        val normalizedBarcode = normalizeBarcode(input)

        // Сначала ищем в локальной базе (SharedPreferences)
        val localArticle = getArticleFromLocalDatabase(normalizedBarcode)

        if (localArticle != null) {
            checkAndAddArticle(localArticle)
            return
        }

        // Если не нашли локально — ищем в Firebase
        FirebaseManager.getArticleByBarcode(normalizedBarcode) { article ->
            runOnUiThread {
                if (article != null) {
                    checkAndAddArticle(article)
                } else {
                    // Штрих-код не знайдено — показуємо помилку, нічого не додаємо
                    playErrorSound()
                    Toast.makeText(
                        this,
                        "❌ Штрих-код не знайдено в базі: $input",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    // Якщо рядок містить хоча б одну літеру — це артикул, а не штрих-код
    private fun isArticleInput(input: String): Boolean {
        return input.any { it.isLetter() }
    }

    private fun getArticleFromLocalDatabase(barcode: String): String? {
        try {
            val prefs = getSharedPreferences("SizeGridPrefs", MODE_PRIVATE)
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

    private fun normalizeBarcode(barcode: String): String {
        return if (barcode.startsWith("0") && barcode.length > 1) barcode.substring(1) else barcode
    }

    private fun checkAndAddArticle(article: String) {
        FirebaseManager.findCellsWithArticle(article) { cellsWithArticle ->
            if (cellsWithArticle.isEmpty()) {
                addArticleToCell(article)
            } else if (cellsWithArticle.containsKey(cellId)) {
                showDuplicateInSameCellDialog(article)
            } else {
                showDuplicateInOtherCellDialog(article, cellsWithArticle)
            }
        }
    }

    private fun showDuplicateInSameCellDialog(article: String) {
        playWarningSound()

        AlertDialog.Builder(this)
            .setTitle("⚠️ Артикул вже в цій комірці")
            .setMessage("Артикул \"$article\" вже є в комірці $cellId.\n\nДодати копію?")
            .setPositiveButton("Так, додати") { _, _ ->
                addArticleToCell(article)
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showDuplicateInOtherCellDialog(article: String, cellsWithArticle: Map<String, Int>) {
        playWarningSound()

        val otherCells = cellsWithArticle.keys.joinToString(", ")

        AlertDialog.Builder(this)
            .setTitle("⚠️ Артикул знайдено в інших комірках")
            .setMessage("Артикул \"$article\" знайдено в: $otherCells\n\nЩо зробити?")
            .setPositiveButton("Додати копію") { _, _ ->
                addArticleToCell(article)
            }
            .setNeutralButton("Перемістити сюди") { _, _ ->
                moveArticleToThisCell(article, cellsWithArticle.keys.first())
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun addArticleToCell(article: String) {
        FirebaseManager.addArticleToCell(cellId, article) { success ->
            if (success) {
                playSuccessSound()
                loadArticles()
            } else {
                playErrorSound()
                Toast.makeText(this, "Помилка додавання", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun moveArticleToThisCell(article: String, fromCellId: String) {
        FirebaseManager.cellsRef.child(fromCellId).child("articles").get()
            .addOnSuccessListener { snapshot ->
                val articles = mutableListOf<String>()
                snapshot.children.forEach { child ->
                    child.getValue(String::class.java)?.let { articles.add(it) }
                }

                val index = articles.indexOf(article)
                if (index >= 0) {
                    articles.removeAt(index)

                    if (articles.isEmpty()) {
                        FirebaseManager.cellsRef.child(fromCellId).removeValue()
                            .addOnSuccessListener {
                                addArticleToCell(article)
                            }
                    } else {
                        FirebaseManager.cellsRef.child(fromCellId).child("articles").setValue(articles)
                            .addOnSuccessListener {
                                addArticleToCell(article)
                            }
                    }
                }
            }
    }

    private fun showArticleOptionsDialog(position: Int) {
        val articleItem = articlesList[position]

        val options = arrayOf("✏️ Редагувати", "🗑️ Видалити")

        AlertDialog.Builder(this)
            .setTitle(articleItem.article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showEditArticleDialog(position)
                    1 -> showDeleteArticleDialog(position)
                }
            }
            .show()
    }

    private fun showArticleLongPressDialog(position: Int) {
        val articleItem = articlesList[position]

        val options = arrayOf(
            "📋 Скопіювати в буфер",
            "💬 Додати коментар",
            "📐 Розмірна сітка",
            "🌐 Знайти в інтернеті"
        )

        AlertDialog.Builder(this)
            .setTitle(articleItem.article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> copyToClipboard(articleItem.article)
                    1 -> showAddArticleCommentDialog(position)
                    2 -> openSizeGrid(articleItem.article)
                    3 -> searchInInternet(articleItem.article)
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

    private fun showAddArticleCommentDialog(position: Int) {
        val articleItem = articlesList[position]
        val input = EditText(this)
        input.setText(articleItem.comment)
        input.hint = "Коментар до артикулу"

        AlertDialog.Builder(this)
            .setTitle("Коментар")
            .setMessage("Артикул: ${articleItem.article}")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                val comment = input.text.toString().trim()
                saveArticleComment(position, comment)
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun saveArticleComment(position: Int, comment: String) {
        FirebaseManager.cellsRef.child(cellId).child("article_comments/$position").setValue(comment)
            .addOnSuccessListener {
                articlesList[position].comment = comment
                articlesAdapter.notifyDataSetChanged()
                Toast.makeText(this, "✓ Коментар збережено", Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener {
                Toast.makeText(this, "Помилка збереження", Toast.LENGTH_SHORT).show()
            }
    }

    private fun openSizeGrid(article: String) {
        val normalizedArticle = normalizeArticleForSearch(article)
        val intent = Intent(this, MainActivity::class.java)
        intent.putExtra("OPEN_SIZE_GRID", true)
        intent.putExtra("SEARCH_ARTICLE", normalizedArticle)
        startActivity(intent)
    }

    private fun searchInInternet(article: String) {
        val normalizedArticle = normalizeArticleForSearch(article)
        val url = "https://www.google.com/search?q=$normalizedArticle"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        startActivity(intent)
    }

    private fun showEditArticleDialog(position: Int) {
        val articleItem = articlesList[position]
        val input = EditText(this)
        input.setText(articleItem.article)

        AlertDialog.Builder(this)
            .setTitle("Редагувати артикул")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                val newArticle = input.text.toString().trim()
                if (newArticle.isNotEmpty()) {
                    updateArticle(position, newArticle)
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun updateArticle(position: Int, newArticle: String) {
        FirebaseManager.updateArticleInCell(cellId, position, newArticle) { success ->
            if (success) {
                Toast.makeText(this, "✓ Артикул оновлено", Toast.LENGTH_SHORT).show()
                loadArticles()
            } else {
                Toast.makeText(this, "Помилка оновлення", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showDeleteArticleDialog(position: Int) {
        val articleItem = articlesList[position]

        AlertDialog.Builder(this)
            .setTitle("⚠️ Видалити артикул?")
            .setMessage("Видалити \"${articleItem.article}\" з комірки $cellId?")
            .setPositiveButton("Так, видалити") { _, _ ->
                deleteArticle(position)
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun deleteArticle(position: Int) {
        FirebaseManager.removeArticleFromCell(cellId, position) { success ->
            if (success) {
                Toast.makeText(this, "✓ Артикул видалено", Toast.LENGTH_SHORT).show()

                if (articlesList.size <= 1) {
                    FirebaseManager.cellsRef.child(cellId).removeValue()
                        .addOnSuccessListener {
                            finish()
                        }
                } else {
                    loadArticles()
                }
            } else {
                Toast.makeText(this, "Помилка видалення", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showCellOptionsDialog() {
        val options = arrayOf("✏️ Перейменувати комірку", "🗑️ Видалити комірку")

        AlertDialog.Builder(this)
            .setTitle("Комірка: $cellId")
            .setItems(options) { _, which ->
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
                val newCellId = input.text.toString().trim()
                if (newCellId.isNotEmpty() && newCellId != cellId) {
                    renameCell(newCellId)
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun renameCell(newCellId: String) {
        FirebaseManager.cellsRef.child(cellId).get().addOnSuccessListener { snapshot ->
            val data = snapshot.value

            FirebaseManager.cellsRef.child(newCellId).setValue(data)
                .addOnSuccessListener {
                    FirebaseManager.cellsRef.child(cellId).removeValue()
                        .addOnSuccessListener {
                            cellId = newCellId
                            cellIdTextView.text = "Комірка: $cellId"
                            Toast.makeText(this, "✓ Комірку перейменовано", Toast.LENGTH_SHORT).show()
                        }
                }
        }
    }

    private fun showDeleteCellDialog() {
        AlertDialog.Builder(this)
            .setTitle("⚠️ Видалити комірку?")
            .setMessage("Ви впевнені, що хочете видалити комірку $cellId з усіма артикулами?\n\nЦю дію не можна скасувати!")
            .setPositiveButton("Так, видалити") { _, _ ->
                deleteCell()
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun deleteCell() {
        FirebaseManager.cellsRef.child(cellId).removeValue()
            .addOnSuccessListener {
                Toast.makeText(this, "✓ Комірку видалено", Toast.LENGTH_SHORT).show()
                finish()
            }
            .addOnFailureListener {
                Toast.makeText(this, "Помилка видалення", Toast.LENGTH_SHORT).show()
            }
    }

    private fun toggleKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (searchEditText.showSoftInputOnFocus) {
            imm.hideSoftInputFromWindow(searchEditText.windowToken, 0)
            searchEditText.showSoftInputOnFocus = false
        } else {
            searchEditText.showSoftInputOnFocus = true
            searchEditText.requestFocus()
            imm.showSoftInput(searchEditText, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(searchEditText.windowToken, 0)
        searchEditText.showSoftInputOnFocus = false
    }

    private fun playSuccessSound() {
        toneGenerator.startTone(ToneGenerator.TONE_PROP_ACK, 150)
    }

    private fun playWarningSound() {
        toneGenerator.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 200)
        vibrator.vibrate(200)
    }

    private fun playErrorSound() {
        toneGenerator.startTone(ToneGenerator.TONE_CDMA_ABBR_ALERT, 300)
        vibrator.vibrate(300)
    }

    class ArticleAdapter(
        private val context: Context,
        private val articles: List<ArticleItem>,
        private val highlightArticle: String?
    ) : ArrayAdapter<ArticleItem>(context, android.R.layout.simple_list_item_2, articles) {

        var duplicateArticles: Set<String> = emptySet()
        var highlightedPosition: Int = -1

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(
                android.R.layout.simple_list_item_2, parent, false
            )

            val articleItem = articles[position]
            val text1 = view.findViewById<TextView>(android.R.id.text1)
            val text2 = view.findViewById<TextView>(android.R.id.text2)

            text1.text = articleItem.article
            text2.text = if (articleItem.comment.isNotEmpty()) articleItem.comment else "—"
            text2.setTextColor(if (articleItem.comment.isNotEmpty()) Color.DKGRAY else Color.LTGRAY)

            when {
                position == highlightedPosition -> {
                    view.setBackgroundColor(Color.parseColor("#A5D6A7"))
                }
                duplicateArticles.contains(articleItem.article) -> {
                    view.setBackgroundColor(Color.parseColor("#FFCDD2"))
                }
                else -> {
                    view.setBackgroundColor(Color.TRANSPARENT)
                }
            }

            return view
        }
    }
}