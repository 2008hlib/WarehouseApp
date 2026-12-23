package com.example.warehouseapp

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.util.Log
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment

class ReceivingFragment : Fragment() {

    private companion object {
        const val TAG = "Receiving"
    }

    private lateinit var menuButton: ImageButton
    private lateinit var loadExcelButton: ImageButton
    private lateinit var clearButton: ImageButton
    private lateinit var scanEditText: EditText
    private lateinit var keyboardButton: ImageButton
    private lateinit var statusTextView: TextView
    private lateinit var itemsListView: ListView

    // Список зберігається в ReceivingStore: не губиться при зміні вкладки чи перезапуску
    private val items get() = ReceivingStore.items
    private lateinit var adapter: ReceivingAdapter
    private lateinit var feedback: Feedback

    /** Артикул, відсканований останнім (лише в пам'яті): для звуку «повернулись до раніше сканованого». */
    private var lastScanned: ReceivingStore.Item? = null

    /** Артикул у нижньому регістрі → позиція в списку. Точний збіг без обходу списку. */
    private val indexByArticle = HashMap<String, Int>()

    private val pickExcel = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let { loadExcelFile(it) }
    }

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

        feedback = Feedback(requireContext())
        ReceivingStore.load(requireContext())
        indexByArticle.clear()
        items.forEachIndexed { i, item -> indexByArticle[item.article.lowercase()] = i }
        adapter = ReceivingAdapter(requireContext())
        itemsListView.adapter = adapter

        menuButton.setOnClickListener { (activity as? MainActivity)?.openDrawer() }
        loadExcelButton.setOnClickListener {
            pickExcel.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, Excel.MIME_TYPES)
            })
        }
        clearButton.setOnClickListener { showClearConfirmDialog() }
        keyboardButton.setOnClickListener { scanEditText.toggleKeyboard() }

        scanEditText.lockSoftKeyboard()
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

        updateStatus()
    }

    override fun onResume() {
        super.onResume()
        scanEditText.requestFocus()
        scanEditText.hideKeyboard()
    }

    override fun onPause() {
        super.onPause()
        ReceivingStore.save(requireContext())
    }

    override fun onDestroyView() {
        super.onDestroyView()
        feedback.release()
    }

    // ── Імпорт ─────────────────────────────────────────────────────────────
    // Колонки: 0 штрихкод, 1 артикул, 2 кількість

    private fun loadExcelFile(uri: Uri) {
        statusTextView.text = "Завантаження файлу..."
        val ctx = requireContext().applicationContext
        Bg.io {
            try {
                val rows = Excel.readRows(ctx, uri)
                Bg.ui { if (view != null) buildItems(rows) }
            } catch (e: Exception) {
                Bg.ui {
                    if (view == null) return@ui
                    statusTextView.text = "Помилка завантаження файлу"
                    requireContext().toast("Помилка: ${e.message}", long = true)
                }
            }
        }
    }

    /** Рядки з однаковим артикулом склеюються в одну позицію, кількості додаються. */
    private fun buildItems(rows: List<List<String>>) {
        items.clear()
        indexByArticle.clear()
        ReceivingStore.barcodes.clear()
        lastScanned = null

        var noQuantity = 0
        var noArticle = 0
        for (r in rows) {
            val barcode = Text.barcode(r.at(0))
            val quantity = r.at(2).toQuantity()
            if (quantity <= 0) {
                noQuantity++
                continue
            }

            // Артикул з файлу; якщо порожній — пробуємо знайти за штрихкодом у загальному каталозі
            val article = Text.cleanArticle(r.at(1)).ifEmpty { if (barcode.isEmpty()) "" else Catalog.article(barcode).orEmpty() }
            if (article.isEmpty()) {
                noArticle++
                continue
            }

            val key = article.lowercase()
            val existing = indexByArticle[key]
            val index = if (existing != null) {
                items[existing].expected += quantity
                existing
            } else {
                indexByArticle[key] = items.size
                items.add(ReceivingStore.Item(article, quantity))
                items.size - 1
            }
            if (barcode.isNotEmpty()) ReceivingStore.barcodes[barcode] = items[index].article
        }

        Log.d(TAG, "import: rows=${rows.size} items=${items.size} barcodes=${ReceivingStore.barcodes.size} " +
                "noQuantity=$noQuantity noArticle=$noArticle first=${rows.firstOrNull()}")

        ReceivingStore.save(requireContext())
        adapter.notifyDataSetChanged()
        updateStatus()

        if (items.isEmpty()) {
            showEmptyImportDialog(rows, noQuantity, noArticle)
        } else {
            requireContext().toast("✓ Завантажено артикулів: ${items.size}")
        }
    }

    /** Якщо жодного рядка не прочитано — показуємо, що саме не так з файлом. */
    private fun showEmptyImportDialog(rows: List<List<String>>, noQuantity: Int, noArticle: Int) {
        val first = rows.firstOrNull()?.joinToString("  |  ") { it.ifEmpty { "(порожньо)" } } ?: "(рядків немає)"
        AlertDialog.Builder(requireContext())
            .setTitle("Не вдалося прочитати файл")
            .setMessage(
                "Очікувані колонки: штрих-код | артикул | кількість (перший рядок — заголовок).\n\n" +
                        "Рядків даних: ${rows.size}\n" +
                        "Без кількості: $noQuantity\n" +
                        "Без артикула: $noArticle\n\n" +
                        "Перший рядок даних:\n$first"
            )
            .setPositiveButton("OK", null)
            .show()
    }

    // ── Скан ───────────────────────────────────────────────────────────────

    private fun handleScan(input: String) {
        val normalized = Text.barcode(input)
        Log.d(TAG, "scan: raw='$input' normalized='$normalized' inFile=${ReceivingStore.articleForBarcode(normalized)} " +
                "fileBarcodes=${ReceivingStore.barcodes.size} items=${items.size}")

        // 1. Штрихкод із завантаженого файлу → артикул → позиція (миттєво)
        ReceivingStore.articleForBarcode(normalized)?.let { article ->
            val index = indexByArticle[article.lowercase()]
            if (index != null) {
                count(index)
                return
            }
        }

        // 2. Скан уже є артикулом зі списку
        val direct = findInList(normalized)
        if (direct != -1) {
            count(direct)
            return
        }

        // 3. Запасний варіант: штрихкод з загального каталогу
        Catalog.resolveBarcode(normalized) { article ->
            if (view == null) return@resolveBarcode
            if (article == null) {
                feedback.error()
                requireContext().toast(
                    "❌ Не знайдено: $normalized (у файлі штрих-кодів: ${ReceivingStore.barcodes.size}, " +
                            "позицій: ${items.size})", long = true
                )
                return@resolveBarcode
            }
            val index = findInList(article)
            if (index != -1) {
                count(index)
            } else {
                feedback.error()
                requireContext().toast("❌ Артикул не в списку: $article")
            }
        }
    }

    /** Точний збіг через індекс, потім часткові збіги (артикул без суфікса кольору, префікс). */
    private fun findInList(query: String): Int {
        indexByArticle[query.lowercase()]?.let { return it }

        var index = items.indexOfFirst { it.article.contains(query, ignoreCase = true) }
        if (index != -1) return index
        index = items.indexOfFirst { query.contains(it.article, ignoreCase = true) }
        if (index != -1) return index

        val base = Text.articleBase(query)
        index = items.indexOfFirst {
            val itemBase = Text.articleBase(it.article)
            itemBase.contains(base, ignoreCase = true) || base.contains(itemBase, ignoreCase = true)
        }
        if (index != -1) return index

        if (query.length >= 10) {
            val prefix = query.take(10)
            index = items.indexOfFirst {
                it.article.startsWith(prefix, ignoreCase = true) ||
                        Text.articleBase(it.article).startsWith(prefix, ignoreCase = true)
            }
        }
        return index
    }

    private fun count(index: Int) {
        val item = items[index]
        // Повернення: артикул уже сканували раніше, а перед цим сканували інший
        val returning = item.scanned > 0 && lastScanned !== item
        lastScanned = item

        item.scanned++
        ReceivingStore.save(requireContext())
        adapter.notifyDataSetChanged()
        updateStatus()
        itemsListView.smoothScrollToPosition(index)
        // Пріоритет: перевищення, потім повернення до раніше сканованого, потім звичайні сигнали
        when {
            item.scanned > item.expected -> {
                feedback.error()
                requireContext().toast("⚠️ Перевищення! ${item.article}: ${item.scanned}/${item.expected}")
            }
            returning -> feedback.returning()
            item.scanned == item.expected -> feedback.success()
            else -> feedback.beep()
        }
    }

    /** Ручна зміна лічильника кнопками «−» / «+» (без звуку). */
    private fun changeScanned(item: ReceivingStore.Item, delta: Int) {
        item.scanned = (item.scanned + delta).coerceAtLeast(0)
        ReceivingStore.save(requireContext())
        adapter.notifyDataSetChanged()
        updateStatus()
    }

    // ── Діалоги ────────────────────────────────────────────────────────────

    private fun showEditScannedDialog(position: Int) {
        val item = items.getOrNull(position) ?: return
        val input = EditText(requireContext()).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(item.scanned.toString())
            selectAll()
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Кількість: ${item.article}")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                val value = input.text.toString().toIntOrNull()
                if (value != null && value >= 0) {
                    item.scanned = value
                    ReceivingStore.save(requireContext())
                    adapter.notifyDataSetChanged()
                    updateStatus()
                } else {
                    requireContext().toast("Введіть коректне число")
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showCommentDialog(item: ReceivingStore.Item) {
        val input = EditText(requireContext()).apply {
            setText(item.comment)
            hint = "Коментар до артикулу"
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Коментар")
            .setMessage("Артикул: ${item.article}")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ -> saveComment(item, input.text.toString()) }
            .setNegativeButton("Скасувати", null)
            .apply { if (item.comment.isNotEmpty()) setNeutralButton("Видалити") { _, _ -> saveComment(item, "") } }
            .show()
    }

    private fun saveComment(item: ReceivingStore.Item, text: String) {
        item.comment = text.trim().replace('\t', ' ').replace('\n', ' ')
        ReceivingStore.save(requireContext())
        adapter.notifyDataSetChanged()
    }

    private fun showClearConfirmDialog() {
        if (items.isEmpty()) {
            requireContext().toast("Список вже порожній")
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle("⚠️ Очистити список?")
            .setMessage("Ви впевнені, що хочете очистити весь список прийому?\n\nЦю дію не можна скасувати!")
            .setPositiveButton("Так, очистити") { _, _ ->
                ReceivingStore.clear(requireContext())
                indexByArticle.clear()
                lastScanned = null
                adapter.notifyDataSetChanged()
                updateStatus()
                requireContext().toast("✓ Список очищено")
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showItemOptionsDialog(position: Int) {
        val item = items.getOrNull(position) ?: return
        val ctx = requireContext()
        val options = arrayOf("📋 Скопіювати артикул", "💬 Коментар", "📦 Знайти комірку", "📐 Розмірна сітка", "🌐 Знайти в інтернеті", "🔄 Скинути лічильник")
        AlertDialog.Builder(ctx)
            .setTitle(item.article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> ctx.copyArticle(item.article)
                    1 -> showCommentDialog(item)
                    2 -> {
                        val cell = CellStore.snapshot?.cellsForFuzzy(item.article)?.firstOrNull()
                        if (cell != null) ctx.openCell(cell, item.article) else ctx.toast("Комірку не знайдено")
                    }
                    3 -> ctx.openSizeGrid(Text.articleBase(item.article))
                    4 -> ctx.searchInInternet(item.article)
                    5 -> {
                        item.scanned = 0
                        ReceivingStore.save(requireContext())
                        adapter.notifyDataSetChanged()
                        updateStatus()
                        ctx.toast("✓ Лічильник скинуто")
                    }
                }
            }.show()
    }

    private fun updateStatus() {
        if (items.isEmpty()) {
            statusTextView.text = "Завантажте Excel файл з артикулами"
            return
        }
        val expected = items.sumOf { it.expected }
        val scanned = items.sumOf { it.scanned }
        val completed = items.count { it.scanned >= it.expected }
        statusTextView.text = "Скан: $scanned / $expected | Готово: $completed / ${items.size}"
    }

    // ── Адаптер ────────────────────────────────────────────────────────────

    private inner class ReceivingAdapter(private val context: Context) : BaseAdapter() {

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_receiving, parent, false)
            val item = items[position]

            val scannedText = view.findViewById<TextView>(R.id.scannedTextView)
            view.findViewById<TextView>(R.id.articleTextView)?.text = item.article
            view.findViewById<TextView>(R.id.commentTextView)?.apply {
                text = "💬 ${item.comment}"
                visibility = if (item.comment.isNotEmpty()) View.VISIBLE else View.GONE
            }
            view.findViewById<TextView>(R.id.expectedTextView)?.text = item.expected.toString()
            scannedText?.text = item.scanned.toString()
            scannedText?.setOnClickListener { showEditScannedDialog(position) }
            view.findViewById<View>(R.id.minusButton)?.setOnClickListener {
                if (item.scanned > 0) changeScanned(item, -1)
            }
            view.findViewById<View>(R.id.plusButton)?.setOnClickListener { changeScanned(item, 1) }

            val (background, textColor) = when {
                item.scanned > item.expected -> Pair("#FFCDD2", "#D32F2F")
                item.scanned == item.expected && item.scanned > 0 -> Pair("#C8E6C9", "#388E3C")
                item.scanned > 0 -> Pair("#FFF9C4", "#F57F17")
                else -> Pair("#FFFFFF", "#000000")
            }
            view.setBackgroundColor(Color.parseColor(background))
            scannedText?.setTextColor(Color.parseColor(textColor))
            return view
        }
    }
}
