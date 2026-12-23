package com.example.warehouseapp

import android.content.Context
import android.util.Log
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import java.util.concurrent.Executor

/**
 * Доступ до Firebase Realtime Database.
 * Дані комірок читає [CellStore] (один постійний слухач), штрихкоди — [Catalog].
 */
object FirebaseManager {

    private const val TAG = "FirebaseManager"
    private const val DB_URL = "https://cells-4-0-default-rtdb.europe-west1.firebasedatabase.app/"

    // Дисковий кеш: комірки з'являються одразу після запуску, а записи не губляться без зв'язку.
    private val db: FirebaseDatabase = FirebaseDatabase.getInstance(DB_URL).also {
        try {
            it.setPersistenceEnabled(true)
        } catch (e: Exception) {
            Log.w(TAG, "Persistence already configured", e)
        }
    }

    var warehouseCode: String = ""
        private set

    private val warehouseRef: DatabaseReference
        get() = db.reference.child("warehouses").child(warehouseCode)

    val cellsRef: DatabaseReference
        get() = warehouseRef.child("cells")

    /** Коментарі до папок (груп комірок): ім'я групи → текст. */
    val groupCommentsRef: DatabaseReference
        get() = warehouseRef.child("group_comments")

    private val barcodeMappingRef: DatabaseReference
        get() = warehouseRef.child("barcode_mapping")

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(LoginActivity.PREFS_NAME, Context.MODE_PRIVATE)
        warehouseCode = prefs.getString(LoginActivity.WAREHOUSE_CODE, "") ?: ""
    }

    /**
     * Завантажує всю таблицю barcode_mapping одним запитом.
     * [onResult] викликається у потоці [executor]; null — якщо запит не вдався.
     */
    fun fetchBarcodeMapping(executor: Executor, onResult: (Map<String, String>?) -> Unit) {
        barcodeMappingRef.get()
            .addOnSuccessListener(executor) { snapshot ->
                val mapping = HashMap<String, String>(snapshot.childrenCount.toInt() * 2)
                for (child in snapshot.children) {
                    val barcode = child.key ?: continue
                    val article = child.value?.toString() ?: continue
                    mapping[barcode] = article
                }
                onResult(mapping)
            }
            .addOnFailureListener(executor) { e ->
                Log.e(TAG, "Failed to load barcode mapping", e)
                onResult(null)
            }
    }
}
