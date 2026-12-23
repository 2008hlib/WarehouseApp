package com.example.warehouseapp

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment

class SalesFragment : Fragment() {

    private lateinit var menuButton: ImageButton
    private lateinit var loadExcelButton: ImageButton
    private lateinit var toggleViewButton: ImageButton
    private lateinit var clearButton: ImageButton
    private lateinit var statusTextView: TextView
    private lateinit var resultsListView: ListView
    private lateinit var loadingOverlay: LinearLayout
    private lateinit var loadingTextView: TextView
    private lateinit var selectAllCheckBox: CheckBox
    private lateinit var listModeContainer: LinearLayout

    private lateinit var cardModeContainer: LinearLayout
    private lateinit var cardCounterTextView: TextView
    private lateinit var cardArticleTextView: TextView
    private lateinit var cardCellTextView: TextView
    private lateinit var cardSalesSizeTextView: TextView
    private lateinit var cardSalesQtyTextView: TextView
    private lateinit var cardSizesLayout: LinearLayout
    private lateinit var doneButton: Button
    private lateinit var prevArticleButton: Button
    private lateinit var nextArticleButton: Button

    // Список, відмітки й позиція зберігаються в SalesStore: не губляться при зміні вкладки чи перезапуску
    private val sales get() = SalesStore.sales
    private lateinit var adapter: SalesAdapter

    private val cardArticles = mutableListOf<String>()
    private var cardIndex: Int
        get() = SalesStore.cardIndex
        set(value) { SalesStore.cardIndex = value }
    private var isCardMode: Boolean
        get() = SalesStore.cardMode
        set(value) { SalesStore.cardMode = value }

    private val pickExcel = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let { loadExcelFile(it) }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_sales, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        menuButton = view.findViewById(R.id.menuButton)
        loadExcelButton = view.findViewById(R.id.loadExcelButton)
        toggleViewButton = view.findViewById(R.id.toggleViewButton)
        clearButton = view.findViewById(R.id.clearButton)
        statusTextView = view.findViewById(R.id.statusTextView)
        resultsListView = view.findViewById(R.id.resultsListView)
        loadingOverlay = view.findViewById(R.id.loadingOverlay)
        loadingTextView = view.findViewById(R.id.loadingTextView)
        selectAllCheckBox = view.findViewById(R.id.selectAllCheckBox)
        listModeContainer = view.findViewById(R.id.listModeContainer)

        cardModeContainer = view.findViewById(R.id.cardModeContainer)
        cardCounterTextView = view.findViewById(R.id.cardCounterTextView)
        cardArticleTextView = view.findViewById(R.id.cardArticleTextView)
        cardCellTextView = view.findViewById(R.id.cardCellTextView)
        cardSalesSizeTextView = view.findViewById(R.id.cardSalesSizeTextView)
        cardSalesQtyTextView = view.findViewById(R.id.cardSalesQtyTextView)
        cardSizesLayout = view.findViewById(R.id.cardSizesLayout)
        doneButton = view.findViewById(R.id.doneButton)
        prevArticleButton = view.findViewById(R.id.prevArticleButton)
        nextArticleButton = view.findViewById(R.id.nextArticleButton)

        SalesStore.load(requireContext())
        adapter = SalesAdapter(requireContext())
        resultsListView.adapter = adapter

        menuButton.setOnClickListener { (activity as? MainActivity)?.openDrawer() }
        loadExcelButton.setOnClickListener {
            pickExcel.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, Excel.MIME_TYPES)
            })
        }

        clearButton.setOnClickListener { showClearConfirmDialog() }

        toggleViewButton.setOnClickListener {
            if (sales.isEmpty()) {
                requireContext().toast("Спочатку завантажте файл")
            } else if (isCardMode) switchToListMode() else switchToCardMode()
        }

        selectAllCheckBox.setOnCheckedChangeListener { _, isChecked ->
            sales.forEach { it.checked = isChecked }
            updateStatus()
            adapter.notifyDataSetChanged()
            SalesStore.save(requireContext())
        }

        resultsListView.setOnItemClickListener { _, _, position, _ -> showEditDialog(position) }
        resultsListView.setOnItemLongClickListener { _, _, position, _ ->
            sales.getOrNull(position)?.let { showArticleMenu(it.article, it.cellId) }
            true
        }

        cardArticleTextView.setOnLongClickListener {
            cardArticles.getOrNull(cardIndex)?.let { article ->
                showArticleMenu(article, sales.firstOrNull { it.article == article }?.cellId.orEmpty())
            }
            true
        }

        // «Назад» з першого артикула веде на останній — так список проходять з кінця
        prevArticleButton.setOnClickListener { step(-1) }
        nextArticleButton.setOnClickListener { step(1) }
        doneButton.setOnClickListener { markCurrentDone() }

        // Після зміни вкладки повертаємось у те саме місце, де зупинились
        if (sales.isNotEmpty()) {
            updateStatus()
            if (isCardMode) {
                switchToCardMode()
                // Каталог міг ще вантажитись при холодному старті — оновимо розміри, коли він буде готовий
                Catalog.whenLoaded { if (view != null && isCardMode) showCardAt(cardIndex) }
            } else switchToListMode()
        } else {
            isCardMode = false
            updateStatus()
        }
    }

    override fun onPause() {
        super.onPause()
        SalesStore.save(requireContext())
    }

    /** Крок по колу. Запам'ятовує напрямок, щоб «Знайдено» йшло в той самий бік. */
    private fun step(direction: Int) {
        val n = cardArticles.size
        if (n == 0) return
        SalesStore.direction = direction
        cardIndex = ((cardIndex + direction) % n + n) % n
        SalesStore.save(requireContext())
        showCardAt(cardIndex)
    }

    private fun showClearConfirmDialog() {
        if (sales.isEmpty()) {
            requireContext().toast("Список вже порожній")
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle("⚠️ Очистити список?")
            .setMessage("Список продажів і всі відмітки буде видалено.\n\nЦю дію не можна скасувати!")
            .setPositiveButton("Так, очистити") { _, _ ->
                SalesStore.clear(requireContext())
                cardArticles.clear()
                selectAllCheckBox.isChecked = false
                switchToListMode()
                adapter.notifyDataSetChanged()
                requireContext().toast("✓ Список очищено")
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    // ── Режими ─────────────────────────────────────────────────────────────

    private fun isArticleDone(article: String) = sales.none { it.article == article && !it.checked }

    private fun markCurrentDone() {
        val article = cardArticles.getOrNull(cardIndex) ?: return
        sales.forEach { if (it.article == article) it.checked = true }
        adapter.notifyDataSetChanged()
        updateStatus()

        // Наступний невиконаний у напрямку руху (по колу): один сканер іде з початку, інший з кінця
        val n = cardArticles.size
        val dir = SalesStore.direction
        val next = (1 until n).map { ((cardIndex + dir * it) % n + n) % n }
            .firstOrNull { !isArticleDone(cardArticles[it]) }

        if (next != null) {
            cardIndex = next
            SalesStore.save(requireContext())
            showCardAt(cardIndex)
        } else {
            requireContext().toast("✓ Всі артикули переглянуто!", long = true)
            switchToListMode()
        }
    }

    private fun switchToCardMode() {
        isCardMode = true
        cardArticles.clear()
        cardArticles.addAll(sales.map { it.article }.distinct())
        // Продовжуємо з останньої позиції; якщо її немає (новий файл) — перший невиконаний
        cardIndex = if (cardIndex in cardArticles.indices) cardIndex
        else cardArticles.indexOfFirst { !isArticleDone(it) }.coerceAtLeast(0)

        listModeContainer.visibility = View.GONE
        cardModeContainer.visibility = View.VISIBLE
        toggleViewButton.setImageResource(android.R.drawable.ic_menu_agenda)
        showCardAt(cardIndex)
    }

    private fun switchToListMode() {
        isCardMode = false
        SalesStore.save(requireContext())
        listModeContainer.visibility = View.VISIBLE
        cardModeContainer.visibility = View.GONE
        toggleViewButton.setImageResource(android.R.drawable.ic_menu_slideshow)
        updateStatus()
        adapter.notifyDataSetChanged()
    }

    private fun showCardAt(index: Int) {
        val article = cardArticles.getOrNull(index) ?: return
        val forArticle = sales.filter { it.article == article }

        cardCounterTextView.text = "${index + 1} / ${cardArticles.size}"
        cardArticleTextView.text = article
        cardCellTextView.text = cellsOf(article, forArticle.firstOrNull()?.cellId.orEmpty())
            .joinToString(" / ").ifEmpty { "—" }

        cardSalesSizeTextView.text = forArticle.filter { it.size.isNotEmpty() }
            .sortedBy { Text.sizeOrder(it.size) }
            .joinToString(", ") { it.size }
            .ifEmpty { "—" }

        val qty = forArticle.sumOf { it.count }
        cardSalesQtyTextView.text = "$qty шт"
        cardSalesQtyTextView.setTextColor(if (qty >= 2) Color.RED else Color.BLACK)

        cardSizesLayout.removeAllViews()
        val sizes = Catalog.sizes(article).ifEmpty {
            // Артикулу немає в каталозі — показуємо хоча б розміри з файлу продажів
            forArticle.filter { it.size.isNotEmpty() }.map { Catalog.SizeItem(it.size, it.count) }
        }
        sizes.sortedBy { Text.sizeOrder(it.size) }.forEach { addCardSizeRow(it.size, it.quantity) }

        updateStatus()
    }

    private fun addCardSizeRow(size: String, quantity: Int) {
        val ctx = requireContext()
        val color = ContextCompat.getColor(
            ctx, when (size.uppercase()) {
                "S" -> R.color.size_s_yellow
                "M" -> R.color.size_m_blue
                "L" -> R.color.size_l_red
                "XL" -> R.color.size_xl_green
                else -> R.color.size_default
            }
        )
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 8, 0, 8) }
            setPadding(16, 24, 16, 24)
            background = GradientDrawable().apply {
                setColor(color)
                setStroke(3, ContextCompat.getColor(ctx, android.R.color.darker_gray))
                cornerRadius = 8f
            }
        }
        row.addView(TextView(ctx).apply {
            text = size
            textSize = 24f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(ctx).apply { text = "$quantity шт"; textSize = 24f })
        cardSizesLayout.addView(row)
    }

    // ── Імпорт ─────────────────────────────────────────────────────────────
    // Колонки: 0 артикул, 1 розмір, 2 кількість. Комірки беруться з індексу в пам'яті.

    private fun loadExcelFile(uri: Uri) {
        showLoading("Завантаження файлу...")
        if (isCardMode) switchToListMode()
        selectAllCheckBox.isChecked = false

        val ctx = requireContext().applicationContext
        Bg.io {
            try {
                val rows = Excel.readRows(ctx, uri)
                Bg.ui {
                    if (view == null) return@ui
                    CellStore.whenReady {
                        if (view != null) buildResults(rows)
                    }
                }
            } catch (e: Exception) {
                Bg.ui {
                    if (view == null) return@ui
                    hideLoading()
                    requireContext().toast("Помилка: ${e.message}", long = true)
                }
            }
        }
    }

    private fun buildResults(rows: List<List<String>>) {
        val snap = CellStore.snapshot ?: return
        val grouped = LinkedHashMap<Pair<String, String>, Int>()
        for (r in rows) {
            val article = r.at(0)
            val qty = r.at(2).toQuantity()
            if (article.isEmpty() || qty <= 0) continue
            val key = Pair(article, r.at(1))
            grouped[key] = (grouped[key] ?: 0) + qty
        }

        // Кожен артикул шукається в індексі один раз, навіть якщо у нього кілька розмірів
        val cellByArticle = HashMap<String, String?>()
        sales.clear()
        SalesStore.cardIndex = 0
        SalesStore.direction = 1
        for ((key, count) in grouped) {
            val (article, size) = key
            // Першою береться комірка, що раніше за інші стоїть у маршруті збору; усі решта показуються поруч
            val cell = cellByArticle.getOrPut(article) { snap.cellsForFuzzy(article).minByOrNull { Text.routeKey(it) } }
            // Артикули без знайденої комірки не показуємо
            if (cell != null) sales.add(SalesStore.Sale(article, size, cell, count))
        }
        sales.sortBy { Text.routeKey(it.cellId) }
        SalesStore.save(requireContext())

        hideLoading()
        updateStatus()
        adapter.notifyDataSetChanged()
    }

    // ── Діалоги ────────────────────────────────────────────────────────────

    private fun showEditDialog(position: Int) {
        val sale = sales.getOrNull(position) ?: return
        AlertDialog.Builder(requireContext())
            .setTitle(sale.article)
            .setItems(arrayOf("✏️ Відкрити комірку", "🗑️ Видалити зі списку")) { _, which ->
                when (which) {
                    0 -> openCellOf(sale.article, sale.cellId)
                    1 -> {
                        sales.remove(sale)
                        SalesStore.save(requireContext())
                        updateStatus()
                        adapter.notifyDataSetChanged()
                        requireContext().toast("✓ Видалено")
                    }
                }
            }.show()
    }

    /** Усі комірки, де лежить артикул (за поточним станом складу); якщо склад не знайшов — збережена. */
    private fun cellsOf(article: String, fallback: String): List<String> {
        val found = CellStore.snapshot?.cellsForFuzzy(article).orEmpty()
        return if (found.isNotEmpty()) found.sortedBy { Text.routeKey(it) } else listOfNotNull(fallback.ifEmpty { null })
    }

    /** Відкриває комірку артикулу; якщо їх кілька — спершу питає, яку саме. */
    private fun openCellOf(article: String, fallback: String) {
        val ctx = requireContext()
        val cells = cellsOf(article, fallback)
        when {
            cells.isEmpty() -> ctx.toast("Комірку не знайдено")
            cells.size == 1 -> ctx.openCell(cells[0], article)
            else -> AlertDialog.Builder(ctx)
                .setTitle("$article: комірки")
                .setItems(cells.toTypedArray()) { _, which -> ctx.openCell(cells[which], article) }
                .setNegativeButton("Скасувати", null)
                .show()
        }
    }

    private fun showArticleMenu(article: String, cellId: String) {
        val ctx = requireContext()
        AlertDialog.Builder(ctx)
            .setTitle(article)
            .setItems(arrayOf("📋 Скопіювати артикул", "📦 Знайти комірку", "📐 Розмірна сітка", "🌐 Знайти в інтернеті")) { _, which ->
                when (which) {
                    0 -> ctx.copyArticle(article)
                    1 -> openCellOf(article, cellId)
                    2 -> ctx.openSizeGrid(Text.articleBase(article))
                    3 -> ctx.searchInInternet(article)
                }
            }.show()
    }

    private fun updateStatus() {
        val checked = sales.count { it.checked }
        statusTextView.text = if (checked > 0) "Відмічено: $checked з ${sales.size}" else "Всього: ${sales.size}"
        if (isCardMode) cardCounterTextView.text = "${cardIndex + 1} / ${cardArticles.size}"
    }

    private fun showLoading(message: String) {
        loadingTextView.text = message
        loadingOverlay.visibility = View.VISIBLE
    }

    private fun hideLoading() {
        loadingOverlay.visibility = View.GONE
    }

    // ── Адаптер ────────────────────────────────────────────────────────────

    private inner class SalesAdapter(private val context: Context) : BaseAdapter() {

        override fun getCount() = sales.size
        override fun getItem(position: Int) = sales[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_sale, parent, false)
            val sale = sales[position]

            view.findViewById<TextView>(R.id.articleTextView)?.text = sale.article
            view.findViewById<TextView>(R.id.sizeTextView)?.text = sale.size
            view.findViewById<TextView>(R.id.quantityTextView)?.apply {
                text = "${sale.count} шт"
                if (sale.count > 1) {
                    setTextColor(Color.parseColor("#D32F2F"))
                    setTypeface(null, Typeface.BOLD)
                } else {
                    setTextColor(Color.BLACK)
                    setTypeface(null, Typeface.NORMAL)
                }
            }
            view.findViewById<TextView>(R.id.cellTextView)?.apply {
                text = cellsOf(sale.article, sale.cellId).joinToString("\n").ifEmpty { "—" }
                setTextColor(Color.parseColor("#388E3C"))
            }

            view.findViewById<CheckBox>(R.id.saleCheckBox)?.apply {
                setOnCheckedChangeListener(null)
                isChecked = sale.checked
                setOnCheckedChangeListener { _, isChecked ->
                    sale.checked = isChecked
                    SalesStore.save(context)
                    updateStatus()
                    view.setBackgroundColor(rowColor(sale))
                    val all = sales.all { it.checked }
                    if (selectAllCheckBox.isChecked != all) {
                        // Без каскаду: програмна зміна не повинна відмічати/знімати всі рядки
                        selectAllCheckBox.setOnCheckedChangeListener(null)
                        selectAllCheckBox.isChecked = all
                        selectAllCheckBox.setOnCheckedChangeListener { _, checked ->
                            sales.forEach { it.checked = checked }
                            SalesStore.save(context)
                            updateStatus()
                            notifyDataSetChanged()
                        }
                    }
                }
            }

            view.setBackgroundColor(rowColor(sale))
            return view
        }

        private fun rowColor(sale: SalesStore.Sale) = Color.parseColor(if (sale.checked) "#C8E6C9" else "#E8F5E9")
    }
}
