package com.github.kr328.clash.design.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.design.util.resolveThemedColor

class VpsTrafficChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    data class Bucket(
        val label: String,
        val bytes: Long,
    )

    private var buckets: List<Bucket> = emptyList()

    private val primaryColor = context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)
    private val textColor = context.resolveThemedColor(android.R.attr.textColorPrimary)

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = primaryColor
    }

    private val barBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ColorUtils.setAlphaComponent(primaryColor, 28)
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * 0.8f
        color = ColorUtils.setAlphaComponent(textColor, 32)
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            10.5f,
            resources.displayMetrics,
        )
        color = ColorUtils.setAlphaComponent(textColor, 155)
    }

    private val barRect = RectF()

    fun setBuckets(items: List<Bucket>) {
        buckets = items
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || buckets.isEmpty()) return

        val dp = resources.displayMetrics.density
        val topPad = 18f * dp
        val bottomPad = 22f * dp
        val sidePad = 4f * dp
        val chartTop = topPad
        val chartBottom = (h - bottomPad).coerceAtLeast(chartTop + 20f)
        val chartHeight = chartBottom - chartTop
        val chartWidth = (w - sidePad * 2f).coerceAtLeast(20f)

        val maxVal = buckets.maxOfOrNull { it.bytes }?.coerceAtLeast(1L) ?: 1L

        // Horizontal guide lines (top, mid, baseline)
        canvas.drawLine(sidePad, chartTop, w - sidePad, chartTop, gridPaint)
        canvas.drawLine(sidePad, chartTop + chartHeight * 0.5f, w - sidePad, chartTop + chartHeight * 0.5f, gridPaint)
        canvas.drawLine(sidePad, chartBottom, w - sidePad, chartBottom, gridPaint)

        // Peak label at top-right
        val peakText = "Peak ${formatTrafficBytes(maxVal)}"
        labelPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(peakText, w - sidePad, topPad - 5f * dp, labelPaint)

        // Draw bars
        val count = buckets.size
        val slotW = chartWidth / count.toFloat()
        val gap = (slotW * 0.24f).coerceIn(1.5f * dp, 6f * dp)
        val barW = (slotW - gap).coerceAtLeast(2f * dp)
        val radius = (barW * 0.35f).coerceAtMost(4f * dp)

        for (i in 0 until count) {
            val b = buckets[i]
            val left = sidePad + i * slotW + gap * 0.5f
            val right = left + barW

            // Subtle track
            barRect.set(left, chartTop, right, chartBottom)
            canvas.drawRoundRect(barRect, radius, radius, barBgPaint)

            if (b.bytes > 0L) {
                val ratio = (b.bytes.toDouble() / maxVal.toDouble()).toFloat().coerceIn(0.03f, 1f)
                val barTop = chartBottom - chartHeight * ratio
                barRect.set(left, barTop, right, chartBottom)
                canvas.drawRoundRect(barRect, radius, radius, barPaint)
            }
        }

        // Bottom time labels (start, middle, end)
        val labelY = h - 5f * dp
        labelPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(buckets.first().label, sidePad, labelY, labelPaint)

        if (count >= 3) {
            labelPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(buckets[count / 2].label, w * 0.5f, labelY, labelPaint)
        }

        if (count >= 2) {
            labelPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(buckets.last().label, w - sidePad, labelY, labelPaint)
        }
    }
}
