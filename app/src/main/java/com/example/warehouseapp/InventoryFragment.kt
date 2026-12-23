package com.example.warehouseapp

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment

class InventoryFragment : Fragment() {

    private lateinit var menuButton: ImageButton
    private lateinit var loadTxtButton: ImageButton
    private lateinit var statusTextView: TextView
    private lateinit var headerRow: LinearLayout
    private lateinit var inventoryListView: ListView
    private lateinit var loadingOverlay: LinearLayout
    private lateinit var loadingTextView: TextView
    private lateinit var searchEditText: EditText

    /** Повний список у порядку TXT і відфільтрований список для відображення. */
    private var items: List<InventoryItem> = emptyList()
    private var filtered: List<InventoryItem> = emptyList()

    private lateinit var adapter: InventoryAdapter

    /** isMatched: кількість у TXT збігається із залишком з Excel. */
    private class InventoryItem(
        val barcode: String,
        val article: String,
        val cellId: String,
        val isMatched: Boolean,
        /** Рядок для пошуку в нижньому регістрі — рахується один раз при завантаженні. */
        val searchKey: String
    )

    private val pickTxt = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let { loadTxtFile(it) }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_inventory, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        menuButton = view.findViewById(R.id.menuButton)
        loadTxtButton = view.findViewById(R.id.loadTxtButton)
        statusTextView = view.findViewById(R.id.statusTextView)
        headerRow = view.findViewById(R.id.headerRow)
        inventoryListView = view.findViewById(R.id.inventoryListView)
        loadingOverlay = view.findViewById(R.id.loadingOverlay)
        loadingTextView = view.findViewById(R.id.loadingTextView)
        searchEditText = view.findViewById(R.id.searchEditText)
        searchEditText.lockSoftKeyboard()

        adapter = InventoryAdapter(requireContext())
        inventoryListView.adapter = adapter

        menuButton.setOnClickListener { (activity as? MainActivity)?.openDrawer() }
        loadTxtButton.setOnClickListener {
            pickTxt.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "application/octet-stream"))
            })
        }

        // Пошук по штрихкоду, артикулу або комірці
        searchEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = applyFilter(s?.toString().orEmpty())
        })

        inventoryListView.setOnItemClickListener { _, _, position, _ ->
            val item = filtered.getOrNull(position) ?: return@setOnItemClickListener
            if (item.cellId.isNotEmpty()) requireContext().openCell(item.cellId, item.article)
        }
        inventoryListView.setOnItemLongClickListener { _, _, position, _ ->
            filtered.getOrNull(position)?.let { showArticleOptionsDialog(it) }
            true
        }
    }

    private fun applyFilter(query: String) {
        val q = query.trim().lowercase()
        filtered = if (q.isEmpty()) items else items.filter { it.searchKey.contains(q) }
        adapter.notifyDataSetChanged()
        if (filtered.isNotEmpty()) inventoryListView.smoothScrollToPosition(0)
    }

    // ── Завантаження TXT ───────────────────────────────────────────────────

    private fun loadTxtFile(uri: Uri) {
        loadingTextView.text = "Читання файлу..."
        loadingOverlay.visibility = View.VISIBLE

        val ctx = requireContext().applicationContext
        Bg.io {
            try {
                val barcodes = ArrayList<String>()
                val stream = ctx.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Не вдалося відкрити файл")
                stream.bufferedReader().use { reader ->
                    reader.forEachLine { line ->
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty()) barcodes.add(trimmed)
                    }
                }
                Bg.ui {
                    if (view == null) return@ui
                    loadingTextView.text = "Пошук артикулів..."
                    // Комірки й каталог вже в пам'яті; чекаємо лише якщо вони ще вантажаться
                    Catalog.whenLoaded {
                        CellStore.whenReady { if (view != null) buildItems(barcodes) }
                    }
                }
            } catch (e: Exception) {
                Bg.ui {
                    if (view == null) return@ui
                    loadingOverlay.visibility = View.GONE
                    requireContext().toast("Помилка: ${e.message}", long = true)
                }
            }
        }
    }

    private fun buildItems(barcodes: List<String>) {
        val snap = CellStore.snapshot ?: return

        // Скільки разів кожен штрихкод зустрічається у TXT
        val txtCounts = HashMap<String, Int>()
        for (raw in barcodes) {
            val b = Text.barcode(raw)
            txtCounts[b] = (txtCounts[b] ?: 0) + 1
        }

        // Артикул шукається в індексі один раз, навіть якщо штрихкод повторюється
        val cellByArticle = HashMap<String, String>()
        val result = ArrayList<InventoryItem>(barcodes.size)
        for (raw in barcodes) {
            val normalized = Text.barcode(raw)
            val article = Catalog.article(normalized).orEmpty()
            val cell = if (article.isEmpty()) "" else cellByArticle.getOrPut(article) {
                snap.cellsFor(article).firstOrNull().orEmpty()
            }
            val stock = Catalog.stock(normalized)
            val matched = stock > 0 && txtCounts[normalized] == stock
            result.add(
                InventoryItem(raw, article, cell, matched, "$raw\n$article\n$cell".lowercase())
            )
        }

        items = result
        headerRow.visibility = View.VISIBLE
        statusTextView.text =
            "Рядків: ${result.size} | Знайдено: ${result.count { it.article.isNotEmpty() }} | Збіг: ${result.count { it.isMatched }}"
        loadingOverlay.visibility = View.GONE
        applyFilter(searchEditText.text?.toString().orEmpty())
    }

    private fun showArticleOptionsDialog(item: InventoryItem) {
        val ctx = requireContext()
        if (item.article.isEmpty()) {
            ctx.toast("Артикул не знайдено для цього штрих-коду")
            return
        }
        AlertDialog.Builder(ctx)
            .setTitle(item.article)
            .setItems(arrayOf("📋 Скопіювати артикул", "📐 Розмірна сітка", "🌐 Знайти в інтернеті")) { _, which ->
                when (which) {
                    0 -> ctx.copyArticle(item.article)
                    1 -> ctx.openSizeGrid(item.article)
                    2 -> ctx.searchInInternet(item.article)
                }
            }.show()
    }

    // ── Адаптер ────────────────────────────────────────────────────────────

    private inner class InventoryAdapter(private val context: Context) : BaseAdapter() {

        override fun getCount() = filtered.size
        override fun getItem(position: Int) = filtered[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_inventory, parent, false)
            val item = filtered[position]

            view.findViewById<TextView>(R.id.barcodeTextView).text = item.barcode
            view.findViewById<TextView>(R.id.articleTextView).apply {
                text = item.article.ifEmpty { "—" }
                setTextColor(Color.parseColor(if (item.article.isNotEmpty()) "#1565C0" else "#E53935"))
            }
            view.findViewById<TextView>(R.id.cellTextView).apply {
                text = item.cellId.ifEmpty { "—" }
                setTextColor(if (item.cellId.isNotEmpty()) Color.parseColor("#388E3C") else Color.GRAY)
            }

            // Червоний фон — збіг залишків, рожевий — артикул не знайдено
            view.setBackgroundColor(
                when {
                    item.isMatched -> Color.parseColor("#FFCDD2")
                    item.article.isEmpty() -> Color.parseColor("#FFEBEE")
                    else -> Color.WHITE
                }
            )
            return view
        }
    }
}
