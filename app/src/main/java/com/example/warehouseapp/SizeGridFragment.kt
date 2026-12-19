package com.example.warehouseapp

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import org.json.JSONObject

class SizeGridFragment : Fragment() {

    companion object {
        private const val PREFS_NAME = "SizeGridPrefs"
        private const val SIZE_COMMENTS_KEY = "size_comments"
    }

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

    // article::size -> коментар
    private val sizeComments = mutableMapOf<String, String>()

    private var currentArticle = ""
    private var currentCells: List<String> = emptyList()

    private val currentCellText: String get() = currentCells.joinToString(", ")

    private val storeListener: () -> Unit = { refreshCells() }

    private val pickExcel = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let { importExcel(it) }
    }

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

        loadSizeComments()
        statusTextView.text = "Завантаження бази..."
        Catalog.whenLoaded { updateStatus() }

        menuButton.setOnClickListener { (activity as? MainActivity)?.openDrawer() }
        keyboardButton.setOnClickListener { searchEditText.showKeyboard() }
        loadExcelButton.setOnClickListener { openFilePicker() }
        subsortButton.setOnClickListener { startActivity(Intent(requireContext(), SubsortActivity::class.java)) }

        searchEditText.lockSoftKeyboard()
        searchEditText.setOnEditorActionListener { _, _, _ ->
            val input = searchEditText.text.toString().trim()
            if (input.isNotEmpty()) {
                search(input)
                searchEditText.text.clear()
                searchEditText.hideKeyboard()
            }
            true
        }

        articleValueTextView.setOnLongClickListener {
            if (currentArticle.isNotEmpty()) showArticleOptionsDialog(currentArticle)
            true
        }

        cellValueTextView.setOnClickListener {
            when {
                currentCells.size == 1 -> requireContext().openCell(currentCells[0], currentArticle)
                currentCells.size > 1 -> AlertDialog.Builder(requireContext())
                    .setTitle("Оберіть комірку")
                    .setItems(currentCells.toTypedArray()) { _, which ->
                        requireContext().openCell(currentCells[which], currentArticle)
                    }.show()
            }
        }

        // Перехід з іншого екрана: "розмірна сітка" для артикулу
        activity?.intent?.let { intent ->
            if (intent.getBooleanExtra(MainActivity.OPEN_SIZE_GRID, false)) {
                intent.getStringExtra(MainActivity.SEARCH_ARTICLE)?.let { search(it) }
                intent.removeExtra(MainActivity.OPEN_SIZE_GRID)
                intent.removeExtra(MainActivity.SEARCH_ARTICLE)
            }
        }

        CellStore.addListener(storeListener)
    }

    override fun onResume() {
        super.onResume()
        searchEditText.hideKeyboard()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        CellStore.removeListener(storeListener)
    }

    private fun updateStatus() {
        statusTextView.text = Catalog.fileName?.let { "Завантажено файл: $it" } ?: "Файл не завантажено"
    }

    // ── Імпорт Excel ───────────────────────────────────────────────────────

    private fun openFilePicker() {
        pickExcel.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, Excel.MIME_TYPES)
        })
    }

    private fun importExcel(uri: android.net.Uri) {
        statusTextView.text = "Завантаження..."
        Catalog.importExcel(requireContext(), uri) { ok, info ->
            val ctx = context ?: return@importExcel
            if (ok) {
                statusTextView.text = "Завантажено файл: $info"
                ctx.toast("Файл успішно завантажено!")
            } else {
                statusTextView.text = "Помилка завантаження файлу"
                ctx.toast("Помилка: $info", long = true)
            }
        }
    }

    // ── Пошук ──────────────────────────────────────────────────────────────

    private fun search(input: String) {
        // Спочатку швидкий шлях — штрихкод у пам'яті; потім артикул або його частина
        val article = Catalog.article(input) ?: Catalog.findArticle(input)
        if (article != null) {
            showArticle(article)
            return
        }
        // Каталог ще вантажиться — дочекаємось і повторимо
        Catalog.whenLoaded {
            if (view == null) return@whenLoaded
            val late = Catalog.article(input) ?: Catalog.findArticle(input)
            if (late != null) showArticle(late) else showNotFound(input)
        }
    }

    private fun showNotFound(input: String) {
        articleValueTextView.text = "Не знайдено ($input)"
        articleNameContainer.visibility = View.GONE
        cellValueTextView.text = "—"
        sizesLayout.removeAllViews()
        totalTextView.visibility = View.GONE
        priceContainer.visibility = View.GONE
        currentArticle = ""
        currentCells = emptyList()
    }

    private fun showArticle(article: String) {
        currentArticle = article
        articleValueTextView.text = article
        refreshCells()

        val name = Catalog.name(article)
        if (!name.isNullOrEmpty()) {
            articleNameTextView.text = name
            articleNameContainer.visibility = View.VISIBLE
        } else {
            articleNameContainer.visibility = View.GONE
        }

        showPrices(Catalog.price(article))
        showSizes(article)
    }

    /** Комірки беруться з живого знімка — оновлюються самі, коли їх змінюють на іншому пристрої. */
    private fun refreshCells() {
        if (currentArticle.isEmpty()) return
        val snap = CellStore.snapshot
        currentCells = snap?.cellsForFuzzy(currentArticle).orEmpty()
        cellValueTextView.text = currentCellText.ifEmpty { "—" }
    }

    private fun showPrices(prices: Pair<String, String>?) {
        if (prices == null || (prices.first.isEmpty() && prices.second.isEmpty())) {
            priceContainer.visibility = View.GONE
            return
        }
        priceContainer.visibility = View.VISIBLE

        if (prices.first.isNotEmpty()) {
            priceFullTextView.text = formatPrice(prices.first)
            priceFullTextView.paintFlags = priceFullTextView.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            priceFullTextView.visibility = View.VISIBLE
        } else priceFullTextView.visibility = View.GONE

        if (prices.second.isNotEmpty()) {
            priceDiscountTextView.text = formatPrice(prices.second)
            val lastDigit = prices.second.replace(".0", "").trim().lastOrNull()
            priceDiscountTextView.setTextColor(if (lastDigit == '0') Color.BLACK else Color.RED)
            priceDiscountTextView.visibility = View.VISIBLE
        } else priceDiscountTextView.visibility = View.GONE
    }

    private fun formatPrice(raw: String): String {
        val cleaned = if (raw.endsWith(".0")) raw.dropLast(2) else raw
        return "$cleaned грн"
    }

    private fun showSizes(article: String) {
        sizesLayout.removeAllViews()
        val sizes = Catalog.sizes(article)
        if (sizes.isEmpty()) {
            totalTextView.visibility = View.GONE
            return
        }
        sizes.sortedBy { Text.sizeOrder(it.size) }.forEach { addSizeRow(article, it.size, it.quantity) }
        totalTextView.text = "всього — ${sizes.sumOf { it.quantity }} одиниць | ${sizes.size} розмірів"
        totalTextView.visibility = View.VISIBLE
    }

    private fun addSizeRow(article: String, size: String, quantity: Int) {
        val ctx = requireContext()
        val comment = sizeComments[sizeCommentKey(article, size)]

        val backgroundColor = ContextCompat.getColor(
            ctx, when (size.uppercase()) {
                "S" -> R.color.size_s_yellow
                "M" -> R.color.size_m_blue
                "L" -> R.color.size_l_red
                "XL" -> R.color.size_xl_green
                else -> R.color.size_default
            }
        )

        val tile = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 8, 0, 8) }
            setPadding(16, 16, 16, 16)
            background = GradientDrawable().apply {
                setColor(backgroundColor)
                setStroke(3, ContextCompat.getColor(ctx, android.R.color.darker_gray))
                cornerRadius = 8f
            }
            setOnLongClickListener {
                showSizeCommentDialog(article, size)
                true
            }
        }

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        row.addView(TextView(ctx).apply {
            text = size
            textSize = 24f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(ctx).apply { text = "$quantity шт"; textSize = 24f })
        row.addView(Button(ctx).apply {
            text = "+"
            textSize = 24f
            layoutParams = LinearLayout.LayoutParams(80, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(16, 0, 0, 0) }
            setOnClickListener { addToSubsort(article, size) }
        })
        tile.addView(row)

        if (!comment.isNullOrEmpty()) {
            tile.addView(TextView(ctx).apply {
                text = "💬 $comment"
                textSize = 13f
                setTextColor(Color.parseColor("#444444"))
                setPadding(4, 8, 4, 0)
            })
        }
        sizesLayout.addView(tile)
    }

    private fun addToSubsort(article: String, size: String) {
        val ctx = requireContext()
        if (article.isEmpty()) {
            ctx.toast("Артикул не знайдено")
            return
        }
        val quantity = SubsortStore.add(ctx, article, size, currentCells.firstOrNull() ?: "")
        ctx.toast("✓ Додано: $article ($size) x$quantity")
    }

    // ── Дії з артикулом ────────────────────────────────────────────────────

    private fun showArticleOptionsDialog(article: String) {
        val ctx = requireContext()
        val options = arrayOf("📋 Скопіювати артикул", "📦 Знайти комірку", "📐 Розмірна сітка", "🌐 Знайти в інтернеті")
        AlertDialog.Builder(ctx)
            .setTitle(article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> ctx.copyArticle(article)
                    1 -> {
                        val cell = currentCells.firstOrNull()
                        if (cell != null) ctx.openCell(cell, article) else ctx.toast("Комірку не знайдено")
                    }
                    2 -> search(article)
                    3 -> ctx.searchInInternet(article)
                }
            }.show()
    }

    // ── Коментарі до розмірів ──────────────────────────────────────────────

    private fun sizeCommentKey(article: String, size: String) = "$article::$size"

    private fun loadSizeComments() {
        sizeComments.clear()
        val json = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(SIZE_COMMENTS_KEY, null) ?: return
        try {
            val obj = JSONObject(json)
            for (key in obj.keys()) sizeComments[key] = obj.getString(key)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun saveSizeComments() {
        val obj = JSONObject()
        sizeComments.forEach { (key, value) -> obj.put(key, value) }
        requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(SIZE_COMMENTS_KEY, obj.toString()).apply()
    }

    private fun showSizeCommentDialog(article: String, size: String) {
        val key = sizeCommentKey(article, size)
        val currentComment = sizeComments[key] ?: ""
        val input = EditText(requireContext()).apply {
            setText(currentComment)
            hint = "Коментар до розміру $size"
        }

        fun update(comment: String?) {
            if (comment.isNullOrEmpty()) sizeComments.remove(key) else sizeComments[key] = comment
            saveSizeComments()
            if (currentArticle == article) showSizes(article)
        }

        AlertDialog.Builder(requireContext())
            .setTitle("$article — $size")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ -> update(input.text.toString().trim()) }
            .setNegativeButton("Скасувати", null)
            .apply {
                if (currentComment.isNotEmpty()) setNeutralButton("Видалити коментар") { _, _ -> update(null) }
            }
            .show()
    }
}
