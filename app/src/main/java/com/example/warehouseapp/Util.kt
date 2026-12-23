package com.example.warehouseapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import java.util.concurrent.Executors

/** Фонові задачі та повернення результату в UI-потік. */
object Bg {
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun io(work: () -> Unit) {
        pool.execute(work)
    }

    fun ui(work: () -> Unit) {
        main.post(work)
    }
}

/** Ключ для сортування комірок: спочатку група, потім літери, потім число. */
data class CellKey(val group: Int, val letters: String, val number: Int) : Comparable<CellKey> {
    override fun compareTo(other: CellKey): Int {
        var c = group.compareTo(other.group)
        if (c != 0) return c
        c = letters.compareTo(other.letters)
        if (c != 0) return c
        return number.compareTo(other.number)
    }
}

/** Нормалізація штрихкодів, артикулів та ключів сортування. Усі Regex створюються один раз. */
object Text {
    private val COLOR_SUFFIX = Regex("^[A-Z]{1,3}$")
    private val SIMPLE_CELL = Regex("^([A-Za-z])(\\d+)$")
    private val COMPLEX_CELL = Regex("^([A-Za-zА-Яа-яЁёІіЇїЄє ]+)(\\d+)$")

    /** Прибирає хвіст ".0" та один ведучий нуль. */
    fun barcode(raw: String): String {
        var b = raw.trim()
        if (b.endsWith(".0")) b = b.dropLast(2)
        if (b.length > 1 && b[0] == '0') b = b.substring(1)
        return b
    }

    private val NUMERIC_DOT_ZERO = Regex("^\\d+\\.0$")

    /** Числовий артикул з Excel приходить як "12345.0" — прибираємо ".0". */
    fun cleanArticle(raw: String): String {
        val t = raw.trim()
        return if (NUMERIC_DOT_ZERO.matches(t)) t.dropLast(2) else t
    }

    /** Прибирає суфікс кольору/варіанту (1–3 великі літери) з артикулу виду A.B.C.XX. */
    fun articleBase(article: String): String {
        if (article.indexOf('.') < 0) return article
        val parts = article.split('.')
        return if (parts.size > 3 && COLOR_SUFFIX.matches(parts.last()))
            parts.dropLast(1).joinToString(".") else article
    }

    fun sizeOrder(size: String): Double = when (size.uppercase()) {
        "XXS" -> 1.0; "XS" -> 2.0; "S" -> 3.0; "M" -> 4.0
        "L" -> 5.0; "XL" -> 6.0; "XXL" -> 7.0; "XXXL" -> 8.0
        else -> size.toDoubleOrNull()?.let { it + 1000.0 } ?: 9999.0
    }

    /** Сортування списку комірок: A1, A2, …, KIDS 1, …, решта. */
    fun cellKey(id: String): CellKey {
        val t = id.trim()
        SIMPLE_CELL.find(t)?.let {
            return CellKey(0, it.groupValues[1].uppercase(), it.groupValues[2].toIntOrNull() ?: Int.MAX_VALUE)
        }
        COMPLEX_CELL.find(t)?.let {
            return CellKey(1, it.groupValues[1].uppercase(), it.groupValues[2].toIntOrNull() ?: Int.MAX_VALUE)
        }
        return CellKey(2, t.uppercase(), 0)
    }

    /**
     * Назва групи комірки: B1, B2, B12 → "B"; F3,5 → "F"; KIDS 1 → "KIDS".
     * Якщо назва не починається з літери, групою є сама назва (така комірка в списку стоїть окремо).
     */
    fun cellGroup(id: String): String {
        val key = cellKey(id)
        if (key.group != 2) return key.letters.trim()
        val t = id.trim()
        return if (t.isNotEmpty() && t[0].isLetter()) t[0].uppercase() else t
    }

    /** Природне порівняння назв: A2 < A10, F3 < F3,5 < F4. */
    val naturalOrder: Comparator<String> = Comparator { x, y ->
        var i = 0
        var j = 0
        while (i < x.length && j < y.length) {
            if (x[i].isDigit() && y[j].isDigit()) {
                var ie = i; while (ie < x.length && x[ie].isDigit()) ie++
                var je = j; while (je < y.length && y[je].isDigit()) je++
                val nx = x.substring(i, ie).trimStart('0')
                val ny = y.substring(j, je).trimStart('0')
                if (nx.length != ny.length) return@Comparator nx.length - ny.length
                val c = nx.compareTo(ny)
                if (c != 0) return@Comparator c
                i = ie; j = je
            } else {
                val c = x[i].uppercaseChar().compareTo(y[j].uppercaseChar())
                if (c != 0) return@Comparator c
                i++; j++
            }
        }
        (x.length - i) - (y.length - j)
    }

    /** Сортування маршруту збору (підсорт, продажі): літери комірки, потім число. */
    fun routeKey(cellId: String): CellKey =
        CellKey(0, cellId.filter { it.isLetter() }.uppercase(), cellId.filter { it.isDigit() }.toIntOrNull() ?: 0)
}

// ── Спільні дії ────────────────────────────────────────────────────────────

/** Firebase не дозволяє у ключах символи . $ # [ ] / */
fun isValidCellId(id: String): Boolean = id.isNotEmpty() && id.none { it in ".$#[]/" }

const val INVALID_CELL_ID_MESSAGE = "Назва не може містити символи . $ # [ ] /"

fun Context.toast(message: String, long: Boolean = false) {
    Toast.makeText(this, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
}

fun Context.openCell(cellId: String, highlightArticle: String? = null) {
    startActivity(Intent(this, CellActivity::class.java).apply {
        putExtra(CellActivity.CELL_ID, cellId)
        highlightArticle?.let { putExtra(CellActivity.HIGHLIGHT_ARTICLE, it) }
    })
}

fun Context.openSizeGrid(article: String) {
    startActivity(Intent(this, MainActivity::class.java).apply {
        putExtra(MainActivity.OPEN_SIZE_GRID, true)
        putExtra(MainActivity.SEARCH_ARTICLE, article)
    })
}

fun Context.searchInInternet(article: String) {
    val query = Uri.encode(Text.articleBase(article))
    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$query")))
}

fun Context.copyArticle(article: String) {
    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("article", article))
    toast("✓ Скопійовано: $article")
}

// ── Клавіатура для полів сканера ───────────────────────────────────────────
// Поле сканера за замовчуванням не показує екранну клавіатуру.

/** Клавіатура не відкривається сама; відкривається тільки дотиком до поля (або кнопкою). */
@android.annotation.SuppressLint("ClickableViewAccessibility")
fun EditText.lockSoftKeyboard() {
    showSoftInputOnFocus = false
    setOnTouchListener { v, event ->
        if (event.action == android.view.MotionEvent.ACTION_UP) {
            (v as EditText).showKeyboard()
            v.performClick()
        }
        false
    }
    requestFocus()
}

fun EditText.hideKeyboard() {
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    imm.hideSoftInputFromWindow(windowToken, 0)
    showSoftInputOnFocus = false
}

fun EditText.showKeyboard() {
    showSoftInputOnFocus = true
    requestFocus()
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
}

fun EditText.toggleKeyboard() {
    if (showSoftInputOnFocus) hideKeyboard() else showKeyboard()
}

// ── Звук і вібрація ────────────────────────────────────────────────────────

/**
 * Звук і вібрація додатка.
 *
 * Сигнали ставляться в чергу: кожен починається після попереднього, з невеликою паузою,
 * тому вони не змішуються. Перший сигнал стартує із затримкою [LEAD_MS], щоб не накладатися
 * на власний писк сканера, який лунає в момент зчитування штрихкоду.
 */
class Feedback(context: Context) {

    companion object {
        /** Пауза між зчитуванням штрихкоду і першим сигналом додатка. */
        const val LEAD_MS = 250L

        /** Пауза між сигналами в черзі. */
        const val GAP_MS = 120L
    }

    private val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    private val handler = Handler(Looper.getMainLooper())
    private var busyUntil = 0L
    private var released = false

    fun success() = play(150) { tone.startTone(ToneGenerator.TONE_PROP_ACK, 150) }

    /** Чіткий двотональний сигнал, не схожий на звичайний скан: «цей артикул уже сканували раніше». */
    fun returning() = play(350) {
        tone.startTone(ToneGenerator.TONE_CDMA_ALERT_NETWORK_LITE, 350)
        vibrate(80)
    }

    fun beep() = play(100) { tone.startTone(ToneGenerator.TONE_PROP_BEEP, 100) }

    fun warning() = play(200) {
        tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 200)
        vibrate(200)
    }

    fun error() = play(300) {
        tone.startTone(ToneGenerator.TONE_CDMA_ABBR_ALERT, 300)
        vibrate(300)
    }

    fun release() {
        released = true
        handler.removeCallbacksAndMessages(null)
        tone.release()
    }

    /** Ставить сигнал у чергу: не раніше ніж через [LEAD_MS] і не раніше завершення попереднього. */
    private fun play(durationMs: Long, action: () -> Unit) {
        val now = SystemClock.uptimeMillis()
        val start = maxOf(now + LEAD_MS, busyUntil)
        busyUntil = start + durationMs + GAP_MS
        handler.postAtTime({ if (!released) action() }, start)
    }

    private fun vibrate(ms: Long) {
        vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
