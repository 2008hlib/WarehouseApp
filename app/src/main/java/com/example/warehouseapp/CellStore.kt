package com.example.warehouseapp

import android.util.Log
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Живий знімок усіх комірок склада в пам'яті.
 *
 * Один постійний слухач Firebase замінює десятки окремих запитів: пошук комірки за артикулом,
 * перевірка дублів, список комірок і коментарі тепер читаються з пам'яті миттєво.
 * Слухачі [addListener] і [whenReady] викликаються в UI-потоці.
 */
object CellStore {

    private const val TAG = "CellStore"

    class Cell(
        val id: String,
        val comment: String,
        val articles: List<String>,
        /** Коментарі до артикулів; довжина збігається з [articles]. */
        val articleComments: List<String>
    )

    class Snapshot(val cells: List<Cell>) {
        val byId: Map<String, Cell> = cells.associateBy { it.id }
        private val byIdLower: Map<String, Cell>

        /** Артикул → комірки, де він є (без повторів, у порядку списку комірок). */
        private val articleCells = LinkedHashMap<String, MutableList<String>>()

        /** Артикули, що зустрічаються більше одного разу в усьому складі. */
        val duplicates: Set<String>
        val cellsWithDuplicates: Set<String>

        private val names: Array<String>
        private val namesLower: Array<String>
        private val namesBaseLower: Array<String>

        init {
            val lowerMap = HashMap<String, Cell>(cells.size * 2)
            val counts = HashMap<String, Int>()
            for (cell in cells) {
                lowerMap.putIfAbsent(cell.id.lowercase(), cell)
                for (article in cell.articles) {
                    counts[article] = (counts[article] ?: 0) + 1
                    val list = articleCells.getOrPut(article) { ArrayList(1) }
                    if (list.isEmpty() || list[list.size - 1] != cell.id) list.add(cell.id)
                }
            }
            byIdLower = lowerMap

            val dup = HashSet<String>()
            for ((article, count) in counts) if (count > 1) dup.add(article)
            duplicates = dup

            val dupCells = HashSet<String>()
            if (dup.isNotEmpty()) {
                for (cell in cells) if (cell.articles.any { it in dup }) dupCells.add(cell.id)
            }
            cellsWithDuplicates = dupCells

            names = articleCells.keys.toTypedArray()
            namesLower = Array(names.size) { names[it].lowercase() }
            namesBaseLower = Array(names.size) { Text.articleBase(names[it]).lowercase() }
        }

        fun cellIgnoreCase(id: String): Cell? = byIdLower[id.lowercase()]

        /** Комірки, де лежить точно цей артикул. */
        fun cellsFor(article: String): List<String> = articleCells[article] ?: emptyList()

        /** Точний артикул, артикул без суфікса кольору або перший, що містить запит. */
        fun cellsForFuzzy(article: String): List<String> {
            articleCells[article]?.let { return it }
            val base = Text.articleBase(article)
            if (base != article) articleCells[base]?.let { return it }
            val q = base.lowercase()
            for (i in names.indices) {
                if (namesLower[i].contains(q) || namesBaseLower[i].contains(q)) {
                    return articleCells[names[i]] ?: emptyList()
                }
            }
            return emptyList()
        }

        /** Усі артикули складу, що містять запит. */
        fun articlesContaining(query: String): List<String> {
            val q = query.lowercase()
            val result = ArrayList<String>()
            for (i in names.indices) if (namesLower[i].contains(q)) result.add(names[i])
            return result
        }
    }

    // ── Стан ───────────────────────────────────────────────────────────────

    @Volatile var snapshot: Snapshot? = null
        private set

    private val listeners = mutableListOf<() -> Unit>()
    private val readyCallbacks = mutableListOf<() -> Unit>()

    /** Коментарі до папок: ім'я групи → текст. Оновлюється власним слухачем. */
    @Volatile var groupComments: Map<String, String> = emptyMap()
        private set

    private var groupRef: DatabaseReference? = null
    private var groupListener: ValueEventListener? = null

    private var registeredCode: String? = null
    private var registeredRef: DatabaseReference? = null
    private var valueListener: ValueEventListener? = null

    // Знімок збирається в одному фоновому потоці; зайві перебудови під час серії змін пропускаються
    private val builder = Executors.newSingleThreadExecutor()
    private val pending = AtomicReference<DataSnapshot?>(null)

    /** Підписується на комірки поточного складу. Повторний виклик з тим самим кодом нічого не робить. */
    fun start() {
        val code = FirebaseManager.warehouseCode
        if (code == registeredCode) return
        stop()
        registeredCode = code
        snapshot = null

        val ref = FirebaseManager.cellsRef
        val listener = object : ValueEventListener {
            override fun onDataChange(data: DataSnapshot) {
                pending.set(data)
                builder.execute {
                    val latest = pending.getAndSet(null) ?: return@execute
                    val built = build(latest)
                    Bg.ui { publish(built, code) }
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.e(TAG, "Cells listener cancelled", error.toException())
            }
        }
        registeredRef = ref
        valueListener = listener
        ref.addValueEventListener(listener)

        val gRef = FirebaseManager.groupCommentsRef
        val gListener = object : ValueEventListener {
            override fun onDataChange(data: DataSnapshot) {
                val map = HashMap<String, String>()
                for (child in data.children) {
                    val key = child.key ?: continue
                    val text = child.value?.toString().orEmpty()
                    if (text.isNotEmpty()) map[key] = text
                }
                groupComments = map
                Bg.ui { if (code == registeredCode) listeners.toList().forEach { it() } }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.e(TAG, "Group comments listener cancelled", error.toException())
            }
        }
        groupRef = gRef
        groupListener = gListener
        gRef.addValueEventListener(gListener)
    }

    /** Коментар до папки; порожній текст видаляє коментар. */
    fun setGroupComment(group: String, comment: String) {
        val key = group.replace(Regex("[.$#\\[\\]/]"), "_")
        val ref = FirebaseManager.groupCommentsRef.child(key)
        if (comment.isEmpty()) ref.removeValue() else ref.setValue(comment)
    }

    private fun stop() {
        val ref = registeredRef
        val listener = valueListener
        if (ref != null && listener != null) ref.removeEventListener(listener)
        groupRef?.let { r -> groupListener?.let { r.removeEventListener(it) } }
        groupRef = null
        groupListener = null
        groupComments = emptyMap()
        registeredRef = null
        valueListener = null
        registeredCode = null
    }

    private fun publish(built: Snapshot, code: String) {
        if (code != registeredCode) return
        snapshot = built
        val ready = readyCallbacks.toList()
        readyCallbacks.clear()
        ready.forEach { it() }
        listeners.toList().forEach { it() }
    }

    private fun build(data: DataSnapshot): Snapshot {
        val keyed = ArrayList<Pair<CellKey, Cell>>()
        for (cellData in data.children) {
            val id = cellData.key ?: continue
            val comment = cellData.child("comment").value?.toString() ?: ""
            val commentsNode = cellData.child("article_comments")
            val articles = ArrayList<String>()
            val comments = ArrayList<String>()
            for (articleData in cellData.child("articles").children) {
                val key = articleData.key ?: continue
                val article = articleData.value?.toString() ?: continue
                articles.add(article)
                comments.add(commentsNode.child(key).value?.toString() ?: "")
            }
            keyed.add(Pair(Text.cellKey(id), Cell(id, comment, articles, comments)))
        }
        keyed.sortBy { it.first }
        return Snapshot(keyed.map { it.second })
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    /** Викликає [callback] в UI-потоці, коли знімок комірок готовий (або одразу, якщо вже готовий). */
    fun whenReady(callback: () -> Unit) {
        if (snapshot != null) callback() else readyCallbacks.add(callback)
    }

    // ── Запис ──────────────────────────────────────────────────────────────

    fun createCell(id: String, onDone: (Boolean) -> Unit) {
        FirebaseManager.cellsRef.child(id).child("comment").setValue("")
            .addOnCompleteListener { onDone(it.isSuccessful) }
    }

    fun deleteCells(ids: Collection<String>, onDone: (Boolean) -> Unit) {
        val updates = HashMap<String, Any?>()
        ids.forEach { updates[it] = null }
        FirebaseManager.cellsRef.updateChildren(updates).addOnCompleteListener { onDone(it.isSuccessful) }
    }

    fun setCellComment(id: String, comment: String) {
        FirebaseManager.cellsRef.child(id).child("comment").setValue(comment)
    }

    fun setCellComments(ids: Collection<String>, comment: String, onDone: (Boolean) -> Unit) {
        val updates = HashMap<String, Any?>()
        ids.forEach { updates["$it/comment"] = comment }
        FirebaseManager.cellsRef.updateChildren(updates).addOnCompleteListener { onDone(it.isSuccessful) }
    }

    /** Перейменування однією атомарною операцією. Якщо нова назва вже зайнята — повертає false. */
    fun renameCell(oldId: String, newId: String, onDone: (Boolean) -> Unit) {
        if (snapshot?.byId?.containsKey(newId) == true) {
            onDone(false)
            return
        }
        val ref = FirebaseManager.cellsRef
        ref.child(oldId).get().addOnSuccessListener { data ->
            val updates = HashMap<String, Any?>()
            updates[newId] = data.value
            updates[oldId] = null
            ref.updateChildren(updates).addOnCompleteListener { onDone(it.isSuccessful) }
        }.addOnFailureListener { onDone(false) }
    }

    fun setArticleComment(cellId: String, index: Int, comment: String, onDone: (Boolean) -> Unit) {
        FirebaseManager.cellsRef.child(cellId).child("article_comments").child(index.toString())
            .setValue(comment).addOnCompleteListener { onDone(it.isSuccessful) }
    }

    fun addArticle(cellId: String, article: String, onDone: (Boolean) -> Unit) {
        modifyCell(cellId, onDone) { articles, comments ->
            articles.add(article)
            comments.add("")
            true
        }
    }

    /** [expected] — артикул, який користувач бачить на цій позиції; захищає від зсуву списку. */
    fun updateArticle(cellId: String, index: Int, expected: String, newArticle: String, onDone: (Boolean) -> Unit) {
        modifyCell(cellId, onDone) { articles, _ ->
            if (index in articles.indices && articles[index] == expected) {
                articles[index] = newArticle
                true
            } else false
        }
    }

    /** Видаляє артикул разом з його коментарем. Якщо артикулів не лишилось — видаляє всю комірку. */
    fun removeArticle(cellId: String, index: Int, expected: String, onDone: (Boolean) -> Unit) {
        modifyCell(cellId, onDone) { articles, comments ->
            if (index in articles.indices && articles[index] == expected) {
                articles.removeAt(index)
                comments.removeAt(index)
                true
            } else false
        }
    }

    /** Спочатку додає в нову комірку, потім прибирає зі старої: при збої буде дубль, а не втрата. */
    fun moveArticle(article: String, fromCell: String, toCell: String, onDone: (Boolean) -> Unit) {
        addArticle(toCell, article) { added ->
            if (!added) {
                onDone(false)
                return@addArticle
            }
            modifyCell(fromCell, onDone) { articles, comments ->
                val index = articles.indexOf(article)
                if (index >= 0) {
                    articles.removeAt(index)
                    comments.removeAt(index)
                    true
                } else false
            }
        }
    }

    /**
     * Атомарна зміна списку артикулів і коментарів комірки (транзакція Firebase).
     * Два пристрої, що змінюють одну комірку одночасно, більше не затирають зміни одне одного.
     */
    private fun modifyCell(
        cellId: String,
        onDone: (Boolean) -> Unit,
        mutate: (articles: MutableList<String>, comments: MutableList<String>) -> Boolean
    ) {
        FirebaseManager.cellsRef.child(cellId).runTransaction(object : Transaction.Handler {
            override fun doTransaction(data: MutableData): Transaction.Result {
                val articles = ArrayList<String>()
                val comments = ArrayList<String>()
                val commentsNode = data.child("article_comments")
                for (articleData in data.child("articles").children) {
                    val key = articleData.key ?: continue
                    val article = articleData.value?.toString() ?: continue
                    articles.add(article)
                    comments.add(commentsNode.child(key).value?.toString() ?: "")
                }

                if (!mutate(articles, comments)) return Transaction.abort()

                if (articles.isEmpty()) {
                    data.value = null
                } else {
                    data.child("articles").value = articles
                    val trimmed = comments.dropLastWhile { it.isEmpty() }
                    data.child("article_comments").value = if (trimmed.isEmpty()) null else trimmed
                }
                return Transaction.success(data)
            }

            override fun onComplete(error: DatabaseError?, committed: Boolean, currentData: DataSnapshot?) {
                if (error != null) Log.e(TAG, "Transaction failed for cell $cellId", error.toException())
                onDone(error == null && committed)
            }
        })
    }
}
