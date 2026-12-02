package com.github.kr328.clash.service.clash.module

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.constants.Components
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.util.ticker
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.service.R
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class FloatingTrafficModule(service: Service) : Module<Unit>(service) {
    private val store = ServiceStore(service)
    private val windowManager = service.getSystemService<WindowManager>()!!

    private var rootView: View? = null
    private var speedTextView: TextView? = null
    private var totalTextView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            service.resources.displayMetrics,
        ).toInt()

    private fun canShowOverlay(): Boolean {
        if (!store.floatingTrafficWindow) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(service)
    }

    private fun formatCompactSpeed(bytesPerSec: Long): String {
        val safe = bytesPerSec.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L ->
                String.format(Locale.US, "%.1fG", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L ->
                String.format(Locale.US, "%.1fM", safe / (1024.0 * 1024.0))
            safe >= 1024L ->
                String.format(Locale.US, "%.1fK", safe / 1024.0)
            else -> "${safe}B"
        }
    }

    private fun buildSpeedText(upBytesPerSec: Long, downBytesPerSec: Long): CharSequence {
        val upStr = "↑${formatCompactSpeed(upBytesPerSec)}"
        val downStr = "↓${formatCompactSpeed(downBytesPerSec)}"
        return SpannableStringBuilder().apply {
            val upStart = length
            append(upStr)
            setSpan(
                ForegroundColorSpan(Color.parseColor("#7DD3FC")),
                upStart,
                upStart + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            append("  ")
            val downStart = length
            append(downStr)
            setSpan(
                ForegroundColorSpan(Color.parseColor("#6EE7B7")),
                downStart,
                downStart + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private suspend fun attachIfNeeded() {
        if (!canShowOverlay()) {
            detach()
            return
        }
        if (rootView != null) return

        withContext(Dispatchers.Main) {
            if (rootView != null) return@withContext

            val container = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(14f).toFloat()
                    setColor(Color.parseColor("#D9181B22"))
                    setStroke(dp(1f).coerceAtLeast(1), Color.parseColor("#38FFFFFF"))
                }
                elevation = dp(6f).toFloat()
            }

            val topRow = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val dot = View(service).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#4ADE80"))
                }
                layoutParams = LinearLayout.LayoutParams(dp(6f), dp(6f)).apply {
                    marginEnd = dp(6f)
                }
            }

            val speedTv = TextView(service).apply {
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                maxLines = 1
                text = buildSpeedText(0L, 0L)
            }

            topRow.addView(dot)
            topRow.addView(speedTv)

            val totalTv = TextView(service).apply {
                setTextColor(Color.parseColor("#CCF1F5F9"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp(2f)
                }
                text = service.getString(R.string.clash_floating_proxy_total, formatTrafficBytes(0L))
            }

            container.addView(topRow)
            container.addView(totalTv)

            val metrics = service.resources.displayMetrics
            val defaultX = (metrics.widthPixels - dp(148f)).coerceAtLeast(dp(12f))
            val defaultY = dp(84f)
            val savedX = store.floatingWindowX.takeIf { it >= 0 } ?: defaultX
            val savedY = store.floatingWindowY.takeIf { it >= 0 } ?: defaultY

            val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = savedX.coerceIn(0, (metrics.widthPixels - dp(60f)).coerceAtLeast(0))
                y = savedY.coerceIn(0, (metrics.heightPixels - dp(60f)).coerceAtLeast(0))
            }

            val touchSlop = ViewConfiguration.get(service).scaledTouchSlop
            var downRawX = 0f
            var downRawY = 0f
            var startX = 0
            var startY = 0
            var dragging = false

            container.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = params.x
                        startY = params.y
                        dragging = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - downRawX).toInt()
                        val dy = (event.rawY - downRawY).toInt()
                        if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            dragging = true
                        }
                        if (dragging) {
                            val dm = service.resources.displayMetrics
                            val maxX = (dm.widthPixels - v.width).coerceAtLeast(0)
                            val maxY = (dm.heightPixels - v.height).coerceAtLeast(0)
                            params.x = (startX + dx).coerceIn(0, maxX)
                            params.y = (startY + dy).coerceIn(0, maxY)
                            runCatching { windowManager.updateViewLayout(v, params) }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (dragging) {
                            store.floatingWindowX = params.x
                            store.floatingWindowY = params.y
                        } else {
                            openCurrentSessionDetail()
                        }
                        true
                    }
                    else -> false
                }
            }

            runCatching {
                windowManager.addView(container, params)
                rootView = container
                speedTextView = speedTv
                totalTextView = totalTv
                layoutParams = params
            }.onFailure { e ->
                Log.w("FloatingTrafficModule addView failed: ${e.message}", e)
            }
        }
    }

    private fun openCurrentSessionDetail() {
        runCatching {
            val intent = Intent()
                .setComponent(Components.TRAFFIC_STATS_ACTIVITY)
                .putExtra(Intents.EXTRA_OPEN_CURRENT_SESSION, true)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            service.startActivity(intent)
        }.onFailure { e ->
            Log.w("FloatingTrafficModule startActivity failed: ${e.message}", e)
        }
    }

    private suspend fun detach() {
        withContext(NonCancellable + Dispatchers.Main) {
            val view = rootView ?: return@withContext
            rootView = null
            speedTextView = null
            totalTextView = null
            layoutParams = null
            runCatching {
                windowManager.removeViewImmediate(view)
            }.onFailure {
                runCatching { windowManager.removeView(view) }
            }
        }
    }

    private suspend fun updateTraffic() {
        if (rootView == null) return
        val split = Clash.querySplitTraffic()
        val speedCharSeq = buildSpeedText(split.proxyUpNow, split.proxyDownNow)
        val totalText = service.getString(
            R.string.clash_floating_proxy_total,
            formatTrafficBytes(split.proxyTotal),
        )
        withContext(Dispatchers.Main) {
            speedTextView?.text = speedCharSeq
            totalTextView?.text = totalText
        }
    }

    override suspend fun run() = coroutineScope {
        var interactive = service.getSystemService<PowerManager>()?.isInteractive ?: true

        val screenToggle = receiveBroadcast(false, Channel.CONFLATED) {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }

        val configChanged = receiveBroadcast(capacity = Channel.CONFLATED) {
            addAction(Intents.ACTION_FLOATING_WINDOW_CHANGED)
        }

        val ticker = ticker(TimeUnit.SECONDS.toMillis(1))

        try {
            if (interactive) {
                attachIfNeeded()
                updateTraffic()
            }

            while (true) {
                select<Unit> {
                    screenToggle.onReceive {
                        when (it.action) {
                            Intent.ACTION_SCREEN_ON -> {
                                interactive = true
                                attachIfNeeded()
                                updateTraffic()
                            }
                            Intent.ACTION_SCREEN_OFF -> {
                                interactive = false
                            }
                        }
                    }
                    configChanged.onReceive {
                        if (interactive) {
                            attachIfNeeded()
                            updateTraffic()
                        } else if (!canShowOverlay()) {
                            detach()
                        }
                    }
                    if (interactive) {
                        ticker.onReceive {
                            if (rootView == null && canShowOverlay()) {
                                attachIfNeeded()
                            } else if (rootView != null && !canShowOverlay()) {
                                detach()
                            }
                            updateTraffic()
                        }
                    }
                }
            }
        } finally {
            detach()
        }
    }
}
