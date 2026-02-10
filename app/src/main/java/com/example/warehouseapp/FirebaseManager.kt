package com.example.warehouseapp

import android.content.Context
import com.google.firebase.database.*
import android.util.Log

object FirebaseManager {

    private const val TAG = "FirebaseManager"

    private val database: DatabaseReference = FirebaseDatabase.getInstance(
        "https://cells-4-0-default-rtdb.europe-west1.firebasedatabase.app/"
    ).reference

    private var warehouseCode: String = ""

    val cellsRef: DatabaseReference
        get() = database.child("warehouses").child(warehouseCode).child("cells")

    private val barcodeMappingRef: DatabaseReference
        get() = database.child("warehouses").child(warehouseCode).child("barcode_mapping")

    private val cellListeners = mutableMapOf<String, ValueEventListener>()

    fun init(context: Context) {
        val prefs = context.getSharedPreferences("WarehousePrefs", Context.MODE_PRIVATE)
        warehouseCode = prefs.getString("warehouse_code", "") ?: ""
        Log.d(TAG, "Initialized with warehouse: $warehouseCode")
    }

    fun getWarehouseCode(): String {
        return warehouseCode
    }

    fun uploadBarcodeMapping(mapping: Map<String, String>, onComplete: (Boolean) -> Unit) {
        barcodeMappingRef.setValue(mapping)
            .addOnSuccessListener {
                Log.d(TAG, "Barcode mapping uploaded: ${mapping.size} items")
                onComplete(true)
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to upload barcode mapping", e)
                onComplete(false)
            }
    }

    fun getArticleByBarcode(barcode: String, callback: (String?) -> Unit) {
        barcodeMappingRef.child(barcode).get()
            .addOnSuccessListener { snapshot ->
                val article = snapshot.getValue(String::class.java)
                Log.d(TAG, "Barcode $barcode -> Article: $article")
                callback(article)
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to get article for barcode $barcode", e)
                callback(null)
            }
    }

    fun getAllBarcodeMapping(callback: (Map<String, String>) -> Unit) {
        barcodeMappingRef.get()
            .addOnSuccessListener { snapshot ->
                val mapping = mutableMapOf<String, String>()
                snapshot.children.forEach { child ->
                    val barcode = child.key
                    val article = child.getValue(String::class.java)
                    if (barcode != null && article != null) {
                        mapping[barcode] = article
                    }
                }
                Log.d(TAG, "Retrieved ${mapping.size} barcode mappings")
                callback(mapping)
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to get barcode mapping", e)
                callback(emptyMap())
            }
    }

    fun getCellArticles(cellId: String, callback: (List<String>) -> Unit) {
        cellsRef.child(cellId).child("articles").get()
            .addOnSuccessListener { snapshot ->
                val articles = mutableListOf<String>()
                snapshot.children.forEach { child ->
                    child.getValue(String::class.java)?.let { articles.add(it) }
                }
                Log.d(TAG, "Cell $cellId has ${articles.size} articles")
                callback(articles)
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to get articles for cell $cellId", e)
                callback(emptyList())
            }
    }

    fun listenToCellArticles(cellId: String, callback: (List<String>) -> Unit) {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val articles = mutableListOf<String>()
                snapshot.children.forEach { child ->
                    child.getValue(String::class.java)?.let { articles.add(it) }
                }
                callback(articles)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.e(TAG, "Listen cancelled for cell $cellId", error.toException())
                callback(emptyList())
            }
        }

        cellsRef.child(cellId).child("articles").addValueEventListener(listener)
        cellListeners[cellId] = listener
    }

    fun stopListeningToCell(cellId: String) {
        cellListeners[cellId]?.let { listener ->
            cellsRef.child(cellId).child("articles").removeEventListener(listener)
            cellListeners.remove(cellId)
            Log.d(TAG, "Stopped listening to cell $cellId")
        }
    }

    fun addArticleToCell(cellId: String, article: String, onComplete: (Boolean) -> Unit) {
        val articlesRef = cellsRef.child(cellId).child("articles")

        articlesRef.get().addOnSuccessListener { snapshot ->
            val articles = mutableListOf<String>()
            snapshot.children.forEach { child ->
                child.getValue(String::class.java)?.let { articles.add(it) }
            }

            articles.add(article)

            articlesRef.setValue(articles)
                .addOnSuccessListener {
                    Log.d(TAG, "Added article $article to cell $cellId")
                    onComplete(true)
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Failed to add article", e)
                    onComplete(false)
                }
        }
    }

    fun removeArticleFromCell(cellId: String, index: Int, onComplete: (Boolean) -> Unit) {
        val articlesRef = cellsRef.child(cellId).child("articles")

        articlesRef.get().addOnSuccessListener { snapshot ->
            val articles = mutableListOf<String>()
            snapshot.children.forEach { child ->
                child.getValue(String::class.java)?.let { articles.add(it) }
            }

            if (index in articles.indices) {
                articles.removeAt(index)
                articlesRef.setValue(articles)
                    .addOnSuccessListener {
                        Log.d(TAG, "Removed article at index $index from cell $cellId")
                        onComplete(true)
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "Failed to remove article", e)
                        onComplete(false)
                    }
            } else {
                onComplete(false)
            }
        }
    }

    fun updateArticleInCell(cellId: String, index: Int, newArticle: String, onComplete: (Boolean) -> Unit) {
        val articlesRef = cellsRef.child(cellId).child("articles")

        articlesRef.get().addOnSuccessListener { snapshot ->
            val articles = mutableListOf<String>()
            snapshot.children.forEach { child ->
                child.getValue(String::class.java)?.let { articles.add(it) }
            }

            if (index in articles.indices) {
                articles[index] = newArticle
                articlesRef.setValue(articles)
                    .addOnSuccessListener {
                        Log.d(TAG, "Updated article at index $index in cell $cellId")
                        onComplete(true)
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "Failed to update article", e)
                        onComplete(false)
                    }
            } else {
                onComplete(false)
            }
        }
    }

    fun findCellsWithArticle(article: String, callback: (Map<String, Int>) -> Unit) {
        cellsRef.get().addOnSuccessListener { snapshot ->
            val cellsWithArticle = mutableMapOf<String, Int>()

            snapshot.children.forEach { cellSnapshot ->
                val cellId = cellSnapshot.key ?: return@forEach
                val articles = mutableListOf<String>()

                cellSnapshot.child("articles").children.forEach { articleSnapshot ->
                    articleSnapshot.getValue(String::class.java)?.let { articles.add(it) }
                }

                val count = articles.count { it == article }
                if (count > 0) {
                    cellsWithArticle[cellId] = count
                }
            }

            Log.d(TAG, "Article $article found in ${cellsWithArticle.size} cells")
            callback(cellsWithArticle)
        }.addOnFailureListener { e ->
            Log.e(TAG, "Failed to search for article", e)
            callback(emptyMap())
        }
    }

    fun getAllCells(callback: (List<String>) -> Unit) {
        cellsRef.get().addOnSuccessListener { snapshot ->
            val cells = mutableListOf<String>()
            snapshot.children.forEach { child ->
                child.key?.let { cells.add(it) }
            }
            Log.d(TAG, "Found ${cells.size} cells")
            callback(cells.sorted())
        }.addOnFailureListener { e ->
            Log.e(TAG, "Failed to get all cells", e)
            callback(emptyList())
        }
    }
}