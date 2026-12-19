package com.example.warehouseapp

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class SubsortActivity : AppCompatActivity() {

    private lateinit var statusTextView: TextView
    private lateinit var subsortListView: ListView

    private val items = mutableListOf<SubsortStore.Item>()
    private lateinit var adapter: SubsortAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_subsort)

        statusTextView = findViewById(R.id.statusTextView)
        subsortListView = findViewById(R.id.subsortListView)

        adapter = SubsortAdapter(this)
        subsortListView.adapter = adapter

        findViewById<ImageButton>(R.id.backButton).setOnClickListener {
            save()
            finish()
        }
        findViewById<ImageButton>(R.id.clearButton).setOnClickListener { showClearConfirmDialog() }
        findViewById<ImageButton>(R.id.saveButton).setOnClickListener {
            sort()
            save()
            adapter.notifyDataSetChanged()
            toast("✓ Збережено та відсортовано")
        }

        subsortListView.setOnItemClickListener { _, _, position, _ -> showEditDialog(position) }
        subsortListView.setOnItemLongClickListener { _, _, position, _ ->
            showItemOptionsDialog(position)
            true
        }
    }

    override fun onResume() {
        super.onResume()
        // Список міг змінитися з екрана розмірної сітки, поки цей екран був у тлі
        items.clear()
        items.addAll(SubsortStore.load(this))
        sort()
        refreshUi()
        fillEmptyCells()
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    private fun save() = SubsortStore.save(this, items)

    private fun refreshUi() {
        statusTextView.text = "Позицій: ${items.size} | Виконано: ${items.count { it.isDone }}"
        adapter.notifyDataSetChanged()
    }

    private fun sort() {
        items.sortWith(compareBy<SubsortStore.Item> { it.isDone }.thenBy { Text.routeKey(it.cell) })
    }

    /** Комірки для позицій без комірки беруться з живого індексу — без запиту до бази. */
    private fun fillEmptyCells() {
        if (items.none { it.cell.isEmpty() }) return
        CellStore.whenReady {
            val snap = CellStore.snapshot ?: return@whenReady
            var changed = false
            for (i in items.indices) {
                val item = items[i]
                if (item.cell.isNotEmpty()) continue // вручну заповнену комірку не чіпаємо
                val cell = snap.cellsForFuzzy(item.article).firstOrNull() ?: continue
                items[i] = item.copy(cell = cell)
                changed = true
            }
            if (changed) {
                save()
                sort()
                refreshUi()
            }
        }
    }

    // ── Діалоги ────────────────────────────────────────────────────────────

    private fun showClearConfirmDialog() {
        if (items.isEmpty()) {
            toast("Список вже порожній")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("⚠️ Очистити список?")
            .setMessage("Ви впевнені, що хочете очистити весь список підсорту?\n\nЦю дію не можна скасувати!")
            .setPositiveButton("Так, очистити") { _, _ ->
                items.clear()
                save()
                refreshUi()
                toast("✓ Список очищено")
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showEditDialog(position: Int) {
        val item = items.getOrNull(position) ?: return
        AlertDialog.Builder(this)
            .setTitle("${item.article} (${item.size})")
            .setItems(arrayOf("✏️ Змінити кількість", "🗑️ Видалити")) { _, which ->
                when (which) {
                    0 -> showEditQuantityDialog(item)
                    1 -> showDeleteConfirmDialog(item)
                }
            }
            .show()
    }

    private fun showEditQuantityDialog(item: SubsortStore.Item) {
        val input = EditText(this).apply {
            setText(item.quantity.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        AlertDialog.Builder(this)
            .setTitle("Змінити кількість")
            .setMessage("Артикул: ${item.article}\nРозмір: ${item.size}")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                val quantity = input.text.toString().toIntOrNull() ?: 1
                val index = items.indexOf(item)
                if (quantity > 0 && index >= 0) {
                    items[index] = item.copy(quantity = quantity)
                    save()
                    adapter.notifyDataSetChanged()
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showDeleteConfirmDialog(item: SubsortStore.Item) {
        AlertDialog.Builder(this)
            .setTitle("⚠️ Видалити?")
            .setMessage("Видалити ${item.article} (${item.size})?")
            .setPositiveButton("Так") { _, _ ->
                items.remove(item)
                save()
                refreshUi()
                toast("✓ Видалено")
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showItemOptionsDialog(position: Int) {
        val item = items.getOrNull(position) ?: return
        val options = arrayOf("📋 Скопіювати артикул", "💬 Коментар", "📦 Знайти комірку", "📐 Розмірна сітка", "🌐 Знайти в інтернеті")
        AlertDialog.Builder(this)
            .setTitle(item.article)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> copyArticle(item.article)
                    1 -> showCommentDialog(item)
                    2 -> findCell(item)
                    3 -> openSizeGrid(item.article)
                    4 -> searchInInternet(item.article)
                }
            }
            .show()
    }

    private fun showCommentDialog(item: SubsortStore.Item) {
        val input = EditText(this).apply {
            setText(item.comment)
            hint = "Коментар"
        }
        AlertDialog.Builder(this)
            .setTitle("Коментар")
            .setMessage("Артикул: ${item.article}")
            .setView(input)
            .setPositiveButton("Зберегти") { _, _ ->
                val index = items.indexOf(item)
                if (index >= 0) {
                    items[index] = item.copy(comment = input.text.toString().trim())
                    save()
                    adapter.notifyDataSetChanged()
                    toast("✓ Коментар збережено")
                }
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun showEditCellDialog(item: SubsortStore.Item) {
        val input = EditText(this).apply {
            setText(item.cell)
            hint = "Комірка"
            imeOptions = EditorInfo.IME_ACTION_DONE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        val dialog = AlertDialog.Builder(this).setView(input).create()
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                val index = items.indexOf(item)
                if (index >= 0) {
                    items[index] = item.copy(cell = input.text.toString().trim().uppercase())
                    save()
                    sort()
                    adapter.notifyDataSetChanged()
                }
                dialog.dismiss()
                true
            } else false
        }
        dialog.show()
    }

    private fun findCell(item: SubsortStore.Item) {
        val cell = item.cell.ifEmpty {
            CellStore.snapshot?.cellsForFuzzy(item.article)?.firstOrNull().orEmpty()
        }
        if (cell.isEmpty()) toast("Комірку не знайдено") else openCell(cell, item.article)
    }

    // ── Адаптер ────────────────────────────────────────────────────────────

    private inner class SubsortAdapter(private val context: Context) : BaseAdapter() {

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_subsort, parent, false)
            val item = items[position]

            val articleText = view.findViewById<TextView>(R.id.articleTextView)
            val sizeText = view.findViewById<TextView>(R.id.sizeTextView)
            val quantityText = view.findViewById<TextView>(R.id.quantityTextView)
            val cellText = view.findViewById<TextView>(R.id.cellTextView)
            val commentText = view.findViewById<TextView>(R.id.commentTextView)
            val doneBox = view.findViewById<CheckBox>(R.id.doneCheckBox)

            view.findViewById<TextView>(R.id.numberTextView).text = (position + 1).toString()
            articleText.text = item.article
            sizeText.text = item.size
            quantityText.text = item.quantity.toString()
            cellText.text = item.cell.ifEmpty { "—" }
            cellText.setOnClickListener { showEditCellDialog(item) }

            if (item.comment.isNotEmpty()) {
                commentText.text = item.comment
                commentText.visibility = View.VISIBLE
            } else {
                commentText.visibility = View.GONE
            }

            doneBox.setOnCheckedChangeListener(null)
            doneBox.isChecked = item.isDone
            doneBox.setOnCheckedChangeListener { _, isChecked ->
                val index = items.indexOf(item)
                if (index >= 0) {
                    items[index] = item.copy(isDone = isChecked)
                    save()
                    sort()
                    refreshUi()
                }
            }

            if (item.isDone) {
                view.setBackgroundColor(Color.parseColor("#E0E0E0"))
                val gray = Color.parseColor("#888888")
                articleText.setTextColor(gray)
                sizeText.setTextColor(gray)
                quantityText.setTextColor(gray)
                cellText.setTextColor(gray)
            } else {
                view.setBackgroundColor(Color.WHITE)
                articleText.setTextColor(Color.BLACK)
                sizeText.setTextColor(Color.parseColor("#333333"))
                quantityText.setTextColor(Color.parseColor("#333333"))
                cellText.setTextColor(Color.parseColor("#1976D2"))
            }
            return view
        }
    }
}
