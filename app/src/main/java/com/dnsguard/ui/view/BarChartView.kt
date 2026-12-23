package com.dnsguard.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.dnsguard.data.DayStat

/**
 * 近 7 天查询柱状图：浅色柱=总查询，红色段=被拦截。
 */
class BarChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var data: List<DayStat> = emptyList()

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blockPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#98A2B3")
        textSize = sp(10f)
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#667085")
        textSize = sp(10f)
        textAlign = Paint.Align.CENTER
    }

    private fun sp(v: Float) = v * resources.displayMetrics.scaledDensity

    fun setData(list: List<DayStat>) {
        data = list
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val n = data.size
        if (n == 0) return

        val padBottom = sp(20f)
        val padTop = sp(16f)
        val chartH = height - padBottom - padTop
        if (chartH <= 0) return

        val max = (data.maxOfOrNull { it.total } ?: 0).coerceAtLeast(1)
        val slot = width.toFloat() / n
        val barW = slot * 0.46f
        val radius = barW / 2.6f

        barPaint.color = Color.parseColor("#E8EBF0")
        blockPaint.color = Color.parseColor("#F04438")

        data.forEachIndexed { i, d ->
            val cx = slot * i + slot / 2f
            val left = cx - barW / 2f
            val right = cx + barW / 2f
            val totalH = chartH * (d.total.toFloat() / max)
            val blockH = if (d.total > 0) totalH * (d.blocked.toFloat() / d.total) else 0f

            // 总量柱
            val top = padTop + chartH - totalH
            if (totalH > 0.5f) {
                val r = RectF(left, top, right, padTop + chartH)
                canvas.drawRoundRect(r, radius, radius, barPaint)
            }
            // 拦截段（贴底）
            if (blockH > 0.5f) {
                val r = RectF(left, padTop + chartH - blockH, right, padTop + chartH)
                canvas.drawRoundRect(r, radius, radius, blockPaint)
                // 覆盖掉底部圆角造成的白边
                canvas.drawRect(left, padTop + chartH - blockH + radius, right, padTop + chartH, blockPaint)
            }

            // 数值
            if (totalH > 0.5f) {
                canvas.drawText(fmt(d.total), cx, top - sp(4f), valuePaint)
            }
            // 日期标签
            canvas.drawText(d.day, cx, height - sp(5f), labelPaint)
        }
    }

    private fun fmt(v: Int): String = when {
        v >= 10000 -> "${v / 10000}w"
        v >= 1000 -> "${v / 1000}k"
        else -> v.toString()
    }
}
