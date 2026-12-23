package com.dnsguard.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * 拦截率环形图。
 */
class DonutView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var blocked = 0
    private var total = 0

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#E8EBF0")
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#F04438")
        strokeCap = Paint.Cap.ROUND
    }
    private val bigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#101828")
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#98A2B3")
        textAlign = Paint.Align.CENTER
    }

    private fun sp(v: Float) = v * resources.displayMetrics.scaledDensity

    fun setData(total: Int, blocked: Int) {
        this.total = total
        this.blocked = blocked
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val stroke = width * 0.11f
        bgPaint.strokeWidth = stroke
        arcPaint.strokeWidth = stroke
        bigPaint.textSize = width * 0.20f
        smallPaint.textSize = sp(10f)

        val inset = stroke / 2f + 1f
        val oval = RectF(inset, inset, width - inset, height - inset)

        canvas.drawArc(oval, 0f, 360f, false, bgPaint)
        if (total > 0 && blocked > 0) {
            val sweep = 360f * blocked / total
            canvas.drawArc(oval, -90f, sweep.coerceAtLeast(3f), false, arcPaint)
        }

        val rate = if (total > 0) blocked * 100f / total else 0f
        val text = if (rate >= 100f) "100%" else String.format("%.0f%%", rate)
        val cy = height / 2f
        canvas.drawText(text, width / 2f, cy + bigPaint.textSize * 0.34f, bigPaint)
        canvas.drawText("拦截率", width / 2f, cy + bigPaint.textSize * 0.34f + sp(15f), smallPaint)
    }
}
