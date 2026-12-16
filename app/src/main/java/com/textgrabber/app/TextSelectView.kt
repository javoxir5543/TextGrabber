package com.textgrabber.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import android.view.View
import com.github.chrisbanes.photoview.PhotoView
import kotlin.math.hypot

class TextSelectView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a) {
    data class W(val text: String, val box: RectF, val line: Int)
    private companion object { const val OUTLINE_VIEWPORT_LIMIT = 400; const val TOUCH_SLOP_SCREEN_PX = 12f }

    var selectMode = false
        set(v) {
            field = v
            // Zoom rejimida bu panel touch'ni YUTMASLIGI kerak: ustida turgani
            // uchun aks holda PhotoView'ning zoom/pan'i butunlay ishlamaydi.
            // Warpgacha (v1.2) panel `isClickable = true` bilan yaratilardi va
            // `onTouchEvent` `!selectMode` da `false` qaytarsa ham, clickable
            // View ACTION_DOWN'ni o'zi "iste'mol qilgan" deb hisoblanadi va
            // PhotoView'ga yetkazmaydi -> "rasm bilan ishlash yaxshi emas".
            isClickable = v
            invalidate()
        }

    private var words = listOf<W>()
    private var pv: PhotoView? = null
    private val sel = mutableSetOf<Int>()
    private var lastX = 0f; private var lastY = 0f; private var removeMode = false
    private val fill = Paint().apply { color = 0x663399FF }
    private val outline = Paint().apply { style = Paint.Style.STROKE; color = 0xCC00FF00.toInt(); strokeWidth = 3f }
    private val inv = Matrix(); private var invValid = false
    private val scratch = RectF(); private val viewRect = RectF()
    private val drawMatrix = Matrix(); private val matrixValues = FloatArray(9); private val hitPoint = FloatArray(2)

    init { isClickable = false; isFocusable = false }

    fun setWords(list: List<W>, photoView: PhotoView) {
        pv = photoView; words = list; sel.clear(); removeMode = false
        // OCR baribir matn tartibida (yuqoridan pastga, chapdan o'ngga) so'z
        // qaytaradi, lekin ikki model aralashtirilganda tartib buzilishi mumkin.
        // Tartibga solamiz: belgilash (getTextFrom/getSelectionText) va butun
        // matn bir xil tartibda chiqadi -> "nusxa" to'g'ri bo'ladi.
        if (list.size > 1) {
            val sorted = list.sortedWith(compareBy({ it.line }, { it.box.left }))
            val renum = HashMap<Int, Int>()
            var next = 0
            words = sorted.map { w ->
                val nl = renum.getOrPut(w.line) { next++ }
                W(w.text, w.box, nl)
            }
        }
        photoView.setOnMatrixChangeListener { invValid = false; invalidate() }
        invValid = false
        val d = photoView.drawable
        val m = matrix(); m.getValues(matrixValues)
        Log.i("OCR-DIAG", "setWords: view=${width}x${height} drawable=${d?.intrinsicWidth}x${d?.intrinsicHeight} " +
            "matrix[sx=${matrixValues[0]} sy=${matrixValues[4]} tx=${matrixValues[2]} ty=${matrixValues[5]}] words=${list.size}")
        invalidate()
    }

    fun clearWords() { words = emptyList(); sel.clear(); invValid = false; invalidate() }
    fun setHighlightColor(color: Int) { fill.color = (color and 0x00FFFFFF) or 0x66000000; invalidate() }

    private fun matrix(): Matrix { drawMatrix.reset(); pv?.getDisplayMatrix(drawMatrix); return drawMatrix }
    private fun scaleOf(m: Matrix): Float {
        m.getValues(matrixValues)
        return hypot(matrixValues[Matrix.MSCALE_X], matrixValues[Matrix.MSKEW_Y]).coerceAtLeast(0.01f)
    }
    private fun inverseMatrix(): Matrix { if (!invValid) invValid = matrix().invert(inv); return inv }

    override fun onDraw(cv: Canvas) {
        if (!selectMode || pv == null || words.isEmpty()) return
        val m = matrix(); val scale = scaleOf(m)
        outline.strokeWidth = (2.5f / scale).coerceIn(0.4f, 3f)
        cv.save(); cv.concat(m)
        var cull = false
        if (sel.isNotEmpty() && words.size > OUTLINE_VIEWPORT_LIMIT) {
            viewRect.set(0f, 0f, width.toFloat(), height.toFloat())
            if (m.invert(inv)) { invValid = true; inv.mapRect(viewRect); cull = true }
        }
        for (w in words) { if (cull && !RectF.intersects(w.box, viewRect)) continue; cv.drawRect(w.box, outline) }
        for (i in sel) if (i in words.indices) cv.drawRect(words[i].box, fill)
        cv.restore()
    }

    private fun hit(x: Float, y: Float): Int {
        hitPoint[0] = x; hitPoint[1] = y
        inverseMatrix().mapPoints(hitPoint)
        val slop = (TOUCH_SLOP_SCREEN_PX / scaleOf(matrix())).coerceAtLeast(2f)
        // 1-bosqich: nuqta so'z chegarasi ICHIDA bo'lsa, shuni olamiz (eng kichik box ustun).
        // 2-bosqich: aks holda slop ichida eng yaqin markazli so'z.
        var best = -1; var bestArea = Float.MAX_VALUE
        for (i in words.indices) {
            val b = words[i].box
            if (b.contains(hitPoint[0], hitPoint[1])) {
                val area = b.width() * b.height()
                if (area < bestArea) { bestArea = area; best = i }
            }
        }
        if (best >= 0) return best
        var bestDist = Float.MAX_VALUE
        for (i in words.indices) {
            scratch.set(words[i].box); scratch.inset(-slop, -slop)
            if (scratch.contains(hitPoint[0], hitPoint[1])) {
                val dx = hitPoint[0] - scratch.centerX(); val dy = hitPoint[1] - scratch.centerY()
                val d = dx * dx + dy * dy
                if (d < bestDist) { bestDist = d; best = i }
            }
        }
        return best
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!selectMode) {
            // Belgilash rejimi o'chiq: bu panel barmoqni "yutmaydi" va o'zi
            // hech qanday harakatni tan olmaydi -> touch PhotoView'ga o'tadi.
            return false
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastX = e.x; lastY = e.y; invValid = false
                val first = hit(e.x, e.y)
                removeMode = first >= 0 && sel.contains(first)
                applyHit(first)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - lastX; val dy = e.y - lastY
                val steps = maxOf(1, (hypot(dx, dy) / 6f).toInt())
                for (st in 1..steps) { val t = st.toFloat() / steps; applyHit(hit(lastX + dx * t, lastY + dy * t)) }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP -> { parent?.requestDisallowInterceptTouchEvent(false); removeMode = false; performClick() }
            MotionEvent.ACTION_CANCEL -> { parent?.requestDisallowInterceptTouchEvent(false); removeMode = false }
        }
        invalidate(); return true
    }

    override fun performClick(): Boolean = super.performClick()
    private fun applyHit(i: Int) { if (i < 0) return; if (removeMode) sel.remove(i) else sel.add(i) }
    fun clearSelection() { sel.clear(); invalidate() }
    fun getSelectedStartIndex(): Int = sel.minOrNull() ?: -1

    fun getTextFrom(index: Int): String {
        if (index < 0 || index >= words.size) return ""
        val sb = StringBuilder(); var prev = -1
        for (i in index until words.size) { val w = words[i]
            if (prev != -1) sb.append(if (w.line != prev) '\n' else ' '); sb.append(w.text); prev = w.line }
        return sb.toString().trim()
    }

    fun getSelectionText(): String = getSelectedTextOnly()

    fun hasWords(): Boolean = words.isNotEmpty()

    /**
     * Butun matn — so'zlar tartibida, qator ko'chirishlari bilan.
     * Nusxalash uchun: belgilangan bo'lsa tanlangan qism, aks holda hammasi.
     */
    fun getAllText(): String = getTextFrom(0)

    fun getSelectedTextOnly(): String {
        if (sel.isEmpty()) return ""
        val sb = StringBuilder(); var prev = -1
        for (i in sel.sorted()) if (i in words.indices) { val w = words[i]
            if (prev != -1) sb.append(if (w.line != prev) '\n' else ' '); sb.append(w.text); prev = w.line }
        return sb.toString().trim()
    }
}
