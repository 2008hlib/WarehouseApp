package com.example.warehouseapp

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment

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
    private lateinit var addCellButton: ImageButton

    private lateinit var adapter: CellListAdapter
    private lateinit var feedback: Feedback
    private lateinit var backCallback: OnBackPressedCallback

    /** Комірки, які зараз показано (весь склад або результат фільтра за артикулом). */
    private var shownCells: List<CellStore.Cell> = emptyList()
    private var filterArticle: String? = null

    private var isSelectionMode = false
    private val selectedCells = mutableSetOf<String>()

    /** Розгорнуті групи (B, KIDS, ...). Під час фільтра за артикулом розгортаються всі. */
    private val expandedGroups = mutableSetOf<String>()

    private val storeListener: () -> Unit = { refresh() }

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

        feedback = Feedback(requireContext())

        adapter = CellListAdapter(requireContext(), selectedCells, expandedGroups)
        cellsListView.adapter = adapter

        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (isSelectionMode) exitSelectionMode() else clearFilter()
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        searchEditText.lockSoftKeyboard()
        searchEditText.setOnEditorActionListener { _, _, _ ->
            val query = searchEditText.text.toString().trim()
            if (query.isNotEmpty()) {
                handleSearch(query)
                searchEditText.text.clear()
            }
            true
        }

        menuButton.setOnClickListener { (activity as? MainActivity)?.openDrawer() }
        keyboardButton.setOnClickListener { searchEditText.showKeyboard() }
        addCellButton.setOnClickListener { showCreateCellDialog() }
        addCommentButton.setOnClickListener { showAddCommentDialog() }
        deleteSelectedButton.setOnClickListener { showDeleteSelectedDialog() }
        cancelSelectionButton.setOnClickListener { exitSelectionMode() }

        cellsListView.setOnItemClickListener { _, _, position, _ ->
            when (val row = adapter.rowAt(position) ?: return@setOnItemClickListener) {
                is Row.Header -> toggleGroup(row.name)
                is Row.Item ->
                    if (isSelectionMode) toggleCellSelection(row.cell.id) else requireContext().openCell(row.cell.id)
            }
        }
        cellsListView.setOnItemLongClickListener { _, _, position, _ ->
            when (val row = adapter.rowAt(position) ?: return@setOnItemLongClickListener true) {
                is Row.Header ->
                    if (isSelectionMode) toggleGroupSelection(row.cells) else showGroupMenu(row)
                is Row.Item -> {
                    if (!isSelectionMode) startSelectionMode()
                    toggleCellSelection(row.cell.id)
                }
            }
            true
        }

        if (CellStore.snapshot == null) {
            loadingTextView.text = "Завантаження даних..."
            loadingOverlay.visibility = View.VISIBLE
        }
        CellStore.addListener(storeListener)
        CellStore.whenReady { refresh() }
    }

    override fun onResume() {
        super.onResume()
        searchEditText.requestFocus()
        searchEditText.hideKeyboard()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        CellStore.removeListener(storeListener)
        feedback.release()
    }

    // ── Список ─────────────────────────────────────────────────────────────

    /** Перебудовує список з живого знімка: комірки, фільтр, дублі. Викликається при кожній зміні в базі. */
    private fun refresh() {
        val snap = CellStore.snapshot ?: return
        loadingOverlay.visibility = View.GONE

        val article = filterArticle
        shownCells = if (article != null) {
            val ids = snap.cellsFor(article)
            if (ids.isEmpty()) {
                filterArticle = null
                snap.cells
            } else {
                val idSet = ids.toHashSet()
                snap.cells.filter { it.id in idSet }
            }
        } else snap.cells

        selectedCells.retainAll(snap.byId.keys)
        adapter.expandAll = filterArticle != null
        adapter.update(shownCells, snap.cellsWithDuplicates)

        statusTextView.text = when {
            filterArticle != null -> "Знайдено: ${shownCells.size} ячеек з \"$filterArticle\" (← назад для скидання)"
            snap.cells.isEmpty() -> "Немає комірок."
            else -> "Комірок: ${snap.cells.size}"
        }
        updateSelectionCount()
        backCallback.isEnabled = isSelectionMode || filterArticle != null
    }

    private fun clearFilter() {
        filterArticle = null
        refresh()
    }

    private fun applyFilter(article: String) {
        val snap = CellStore.snapshot ?: return
        if (snap.cellsFor(article).isEmpty()) {
            clearFilter()
            showError("Артикул не знайдено", "Артикул \"$article\" не знайдено в жодній комірці")
            return
        }
        filterArticle = article
        refresh()
    }

    // ── Пошук ──────────────────────────────────────────────────────────────

    private fun handleSearch(query: String) {
        val snap = CellStore.snapshot ?: return
        val normalized = Text.barcode(query)

        // 1. Точний збіг з назвою комірки — відкриваємо
        val exact = snap.cellIgnoreCase(query) ?: snap.cellIgnoreCase(normalized)
        if (exact != null) {
            requireContext().openCell(exact.id)
            return
        }

        // 2. Частковий збіг по назві або коментарю комірки — підсвічуємо
        val partial = snap.cells.firstOrNull {
            it.id.contains(normalized, ignoreCase = true) || it.comment.contains(normalized, ignoreCase = true)
        }
        if (partial != null) {
            highlightCell(partial.id)
            return
        }

        // 3. Артикул, що лежить у комірках
        val directArticle = listOf(query, normalized).firstOrNull { snap.cellsFor(it).isNotEmpty() }
        if (directArticle != null) {
            applyFilter(directArticle)
            return
        }

        // 4. Штрихкод → артикул
        Catalog.resolveBarcode(query) { article ->
            if (article != null) applyFilter(article) else searchByPartialArticle(normalized)
        }
    }

    // 5. Частина артикулу ("7676-100" знайде "SX7676-100")
    private fun searchByPartialArticle(partial: String) {
        val matches = CellStore.snapshot?.articlesContaining(partial).orEmpty()
        when {
            matches.isEmpty() -> showError("Не знайдено", "Не знайдено артикулів за запитом \"$partial\"")
            matches.size == 1 -> applyFilter(matches[0])
            else -> AlertDialog.Builder(requireContext())
                .setTitle("Знайдено артикулів: ${matches.size}")
                .setItems(matches.toTypedArray()) { _, which -> applyFilter(matches[which]) }
                .setNegativeButton("Скасувати", null)
                .show()
        }
    }

    private fun highlightCell(cellId: String) {
        expandedGroups.add(Text.cellGroup(cellId))
        adapter.highlightedCellId = cellId
        adapter.rebuild()
        val position = adapter.positionOfCell(cellId)
        if (position >= 0) cellsListView.smoothScrollToPosition(position)
        view?.postDelayed({
            adapter.highlightedCellId = null
            adapter.notifyDataSetChanged()
        }, 3000)
    }

    private fun showError(title: String, message: String) {
        feedback.warning()
        AlertDialog.Builder(requireContext())
            .setTitle("❌ $title")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    // ── Створення комірки ──────────────────────────────────────────────────

    private fun showCreateCellDialog() {
        val input = EditText(requireContext())
        input.hint = "Назва комірки (наприклад A1, KIDS 1)"
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS

        AlertDialog.Builder(requireContext())
            .setTitle("➕ Нова комірка")
            .setView(input)
            .setPositiveButton("Створити") { _, _ ->
                val cellId = input.text.toString().trim()
                val ctx = requireContext()
                when {
                    cellId.isEmpty() -> ctx.toast("Введіть назву комірки")
                    !isValidCellId(cellId) -> ctx.toast(INVALID_CELL_ID_MESSAGE, long = true)
                    CellStore.snapshot?.cellIgnoreCase(cellId) != null -> ctx.toast("Комірка \"$cellId\" вже існує")
                    else -> CellStore.createCell(cellId) { ok ->
                        context?.toast(if (ok) "✓ Комірку \"$cellId\" створено" else "Помилка створення комірки")
                    }
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    // ── Режим вибору ───────────────────────────────────────────────────────

    private fun startSelectionMode() {
        isSelectionMode = true
        selectionPanel.visibility = View.VISIBLE
        adapter.isSelectionMode = true
        adapter.notifyDataSetChanged()
        backCallback.isEnabled = true
    }

    private fun exitSelectionMode() {
        isSelectionMode = false
        selectedCells.clear()
        selectionPanel.visibility = View.GONE
        adapter.isSelectionMode = false
        adapter.notifyDataSetChanged()
        backCallback.isEnabled = filterArticle != null
    }

    private fun showGroupMenu(row: Row.Header) {
        val hasComment = CellStore.groupComments[row.name].orEmpty().isNotEmpty()
        val options = arrayOf(
            if (hasComment) "💬 Змінити коментар до папки" else "💬 Коментар до папки",
            "☑ Вибрати всі комірки папки"
        )
        AlertDialog.Builder(requireContext())
            .setTitle("Папка ${row.name}")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showGroupCommentDialog(row.name)
                    1 -> {
                        startSelectionMode()
                        toggleGroupSelection(row.cells)
                    }
                }
            }
            .show()
    }

    private fun showGroupCommentDialog(group: String) {
        val current = CellStore.groupComments[group].orEmpty()
        val input = EditText(requireContext()).apply {
            setText(current)
            hint = "Коментар до папки"
            setSelection(text.length)
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Коментар до папки $group")
            .setMessage("Коментар стосується папки, а не окремих комірок")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                CellStore.setGroupComment(group, input.text.toString().trim().replace('\n', ' '))
            }
            .setNegativeButton("Скасувати", null)
            .apply { if (current.isNotEmpty()) setNeutralButton("Видалити") { _, _ -> CellStore.setGroupComment(group, "") } }
            .show()
    }

    private fun toggleGroup(name: String) {
        if (adapter.expandAll) return
        if (!expandedGroups.remove(name)) expandedGroups.add(name)
        adapter.rebuild()
    }

    private fun toggleGroupSelection(cells: List<CellStore.Cell>) {
        val ids = cells.map { it.id }
        if (selectedCells.containsAll(ids)) selectedCells.removeAll(ids.toSet()) else selectedCells.addAll(ids)
        updateSelectionCount()
        adapter.notifyDataSetChanged()
    }

    private fun toggleCellSelection(cellId: String) {
        if (!selectedCells.remove(cellId)) selectedCells.add(cellId)
        updateSelectionCount()
        adapter.notifyDataSetChanged()
    }

    private fun updateSelectionCount() {
        selectionCountText.text = "Обрано: ${selectedCells.size}"
    }

    private fun showAddCommentDialog() {
        if (selectedCells.isEmpty()) {
            requireContext().toast("Оберіть комірки")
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
                    CellStore.setCellComments(selectedCells.toList(), comment) { ok ->
                        context?.toast(if (ok) "✓ Коментар додано" else "Помилка збереження")
                        exitSelectionMode()
                    }
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showDeleteSelectedDialog() {
        if (selectedCells.isEmpty()) {
            requireContext().toast("Оберіть комірки")
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle("⚠️ Видалити комірки?")
            .setMessage("Ви впевнені, що хочете видалити ${selectedCells.size} комірок з усіма артикулами?\n\nЦю дію не можна скасувати!")
            .setPositiveButton("Так, видалити") { _, _ ->
                val count = selectedCells.size
                CellStore.deleteCells(selectedCells.toList()) { ok ->
                    context?.toast(if (ok) "✓ Видалено $count комірок" else "Помилка видалення")
                    exitSelectionMode()
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    // ── Адаптер ────────────────────────────────────────────────────────────

    private sealed class Row {
        class Header(val name: String, val cells: List<CellStore.Cell>) : Row()
        class Item(val cell: CellStore.Cell, val grouped: Boolean) : Row()
    }

    private class CellListAdapter(
        private val context: Context,
        private val selectedCells: Set<String>,
        private val expandedGroups: Set<String>
    ) : BaseAdapter() {

        private var cells: List<CellStore.Cell> = emptyList()
        private var cellsWithDuplicates: Set<String> = emptySet()
        private var snap: CellStore.Snapshot? = null
        private var rows: List<Row> = emptyList()

        var isSelectionMode = false
        var highlightedCellId: String? = null
        var expandAll = false

        fun update(newCells: List<CellStore.Cell>, duplicates: Set<String>) {
            cells = newCells
            cellsWithDuplicates = duplicates
            snap = CellStore.snapshot
            rebuild()
        }

        /** Збирає плоский список: заголовок групи, а під ним її комірки, якщо група розгорнута. */
        fun rebuild() {
            val groups = LinkedHashMap<String, MutableList<CellStore.Cell>>()
            cells.forEach { groups.getOrPut(Text.cellGroup(it.id)) { mutableListOf() }.add(it) }
            val out = ArrayList<Row>(cells.size + groups.size)
            // Групи за алфавітом; комірка, що одна в своїй групі, показується окремим рядком без папки
            for (name in groups.keys.sortedWith(Text.naturalOrder)) {
                val list = groups.getValue(name).sortedWith { a, b -> Text.naturalOrder.compare(a.id, b.id) }
                if (list.size == 1) {
                    out.add(Row.Item(list[0], grouped = false))
                    continue
                }
                out.add(Row.Header(name, list))
                if (expandAll || name in expandedGroups) list.forEach { out.add(Row.Item(it, grouped = true)) }
            }
            rows = out
            notifyDataSetChanged()
        }

        fun rowAt(position: Int): Row? = rows.getOrNull(position)

        fun positionOfCell(cellId: String) = rows.indexOfFirst { it is Row.Item && it.cell.id == cellId }

        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 0 else 1

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            when (val row = rows[position]) {
                is Row.Header -> headerView(row, convertView, parent)
                is Row.Item -> itemView(row.cell, row.grouped, convertView, parent)
            }

        private fun headerView(row: Row.Header, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_cell_group, parent, false)
            val open = expandAll || row.name in expandedGroups
            val selected = row.cells.count { it.id in selectedCells }
            val hasDuplicates = row.cells.any { it.id in cellsWithDuplicates }

            view.findViewById<TextView>(R.id.groupArrowTextView)?.text = if (open) "▾" else "▸"
            view.findViewById<TextView>(R.id.groupNameTextView)?.text = row.name
            view.findViewById<TextView>(R.id.groupCommentTextView)?.apply {
                val comment = CellStore.groupComments[row.name].orEmpty()
                text = comment
                visibility = if (comment.isEmpty()) View.GONE else View.VISIBLE
            }
            view.findViewById<TextView>(R.id.groupCountTextView)?.text = buildString {
                append(row.cells.size)
                if (selected > 0) append("  ✓ ").append(selected)
                if (hasDuplicates) append("  ⚠")
            }
            return view
        }

        /** Інші комірки, де лежать дублі артикулів цієї комірки. */
        private fun otherCellsOf(cell: CellStore.Cell): List<String> {
            val s = snap ?: return emptyList()
            return cell.articles.asSequence()
                .flatMap { s.cellsFor(it).asSequence() }
                .filter { it != cell.id }
                .distinct()
                .toList()
        }

        private fun itemView(cell: CellStore.Cell, grouped: Boolean, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_cell, parent, false)

            val d = context.resources.displayMetrics.density
            view.setPadding((if (grouped) 28 else 12).times(d).toInt(), view.paddingTop, view.paddingRight, view.paddingBottom)
            view.findViewById<CheckBox>(R.id.cellCheckBox)?.apply {
                visibility = if (isSelectionMode) View.VISIBLE else View.GONE
                isChecked = cell.id in selectedCells
            }
            view.findViewById<TextView>(R.id.cellNameTextView)?.text = cell.id
            view.findViewById<TextView>(R.id.cellCommentTextView)?.text = cell.comment
            view.findViewById<TextView>(R.id.cellDuplicateTextView)?.apply {
                val others = if (cell.id in cellsWithDuplicates) otherCellsOf(cell) else emptyList()
                text = if (others.size > 3) others.take(3).joinToString(", ") + " …" else others.joinToString(", ")
                visibility = if (others.isEmpty()) View.GONE else View.VISIBLE
            }

            view.setBackgroundColor(
                when {
                    highlightedCellId == cell.id -> Color.parseColor("#A5D6A7")
                    cell.id in cellsWithDuplicates -> Color.parseColor("#FFCDD2")
                    cell.id in selectedCells -> Color.parseColor("#BBDEFB")
                    else -> Color.TRANSPARENT
                }
            )
            return view
        }
    }
}
