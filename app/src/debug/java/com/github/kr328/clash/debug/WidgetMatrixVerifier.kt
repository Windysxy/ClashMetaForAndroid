package com.github.kr328.clash.debug

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.github.kr328.clash.service.R as ServiceR
import com.github.kr328.clash.service.vps.VpsAccountConfig
import com.github.kr328.clash.service.vps.VpsStatusSnapshot
import com.github.kr328.clash.service.widget.VpsWidgetRenderer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Debug-only automated widget matrix verifier.
 * Renders real RemoteViews across 12 representative form-factor slots (phone, foldable, tablet),
 * verifies layout invariants (no collapsed views, no child overflow, no vertical text clipping,
 * no critical metric ellipsis), and writes a labeled contact-sheet PNG for visual inspection.
 */
object WidgetMatrixVerifier {

    data class MatrixCase(
        val id: String,
        val label: String,
        val widthDp: Int,
        val heightDp: Int,
    )

    val DEFAULT_MATRIX = listOf(
        MatrixCase("phone_4x1_slim", "Phone 4x1 Slim (320x72dp)", 320, 72),
        MatrixCase("small_phone_4x2", "Small Phone 4x2 (280x115dp)", 280, 115),
        MatrixCase("phone_4x2", "Phone 4x2 (320x128dp)", 320, 128),
        MatrixCase("fold_outer_2x2", "Fold Outer 2x2 (165x165dp)", 165, 165),
        MatrixCase("fold_outer_3x3", "Fold Outer 3x3 (210x205dp)", 210, 205),
        MatrixCase("fold_inner_3x3", "Fold Inner 3x3 (250x240dp)", 250, 240),
        MatrixCase("tablet_2x1_slim", "Tablet 2x1 Slim (416x85dp)", 416, 85),
        MatrixCase("pad7u_2x1", "Pad 7 Ultra 2x1 (352x156dp)", 352, 156),
        MatrixCase("tablet_2x2_low", "Tablet 2x2 Low (416x194dp)", 416, 194),
        MatrixCase("pad7u_2x2", "Pad 7 Ultra 2x2 (352x340dp)", 352, 340),
        MatrixCase("tablet_4x2_low", "Tablet 4x2 Low (730x194dp)", 730, 194),
        MatrixCase("tablet_4x2_wide", "Tablet 4x2 Wide (856x230dp)", 856, 230),
    )

    private val CRITICAL_TEXT_IDS = setOf(
        ServiceR.id.vps_widget_bw_used,
        ServiceR.id.vps_widget_bw_total,
        ServiceR.id.vps_widget_bw_percent,
        ServiceR.id.vps_widget_remaining_value,
        ServiceR.id.vps_widget_load_value,
        ServiceR.id.vps_widget_disk_value,
        ServiceR.id.vps_widget_ram_value,
        ServiceR.id.vps_widget_reset_value,
        ServiceR.id.vps_widget_refresh_text,
    )

    fun run(baseContext: Context, arg: String?): JSONObject {
        val params = parseArgs(arg)
        val nightMode = when (params["theme"]?.lowercase()) {
            "light" -> Configuration.UI_MODE_NIGHT_NO
            "dark" -> Configuration.UI_MODE_NIGHT_YES
            else -> baseContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        }
        val themedContext = createThemedContext(baseContext, nightMode)
        val dm = themedContext.resources.displayMetrics
        val density = dm.density
        val isDark = nightMode == Configuration.UI_MODE_NIGHT_YES

        val account = VpsAccountConfig(
            id = "matrix-demo",
            label = "",
            veid = "1000001",
            apiKey = "placeholder",
        )
        val nowMs = System.currentTimeMillis()
        val snapshot = VpsStatusSnapshot(
            accountId = "matrix-demo",
            fetchedAtMs = nowMs,
            isLive = true,
            vmType = "kvm",
            hostname = "snappy-cube-1.localdomain",
            nodeAlias = "v1234",
            nodeLocation = "US, California",
            plan = "kvmv5-40g-2g-2t",
            os = "ubuntu-24.04-x86_64",
            ipAddresses = listOf("198.51.100.42"),
            usedBytes = 56_800_944_128L,
            totalBytes = 2_199_023_255_552L,
            multiplier = 1.0,
            nextResetEpochSec = nowMs / 1000L + 24L * 86400L,
            planRamBytes = 1_073_741_824L,
            memAvailableBytes = 810_549_248L,
            planSwapBytes = 268_435_456L,
            swapTotalBytes = 268_435_456L,
            swapAvailableBytes = 260_000_000L,
            planDiskBytes = 42_949_672_960L,
            usedDiskBytes = 2_576_980_377L,
            diskQuotaBytes = 42_949_672_960L,
            veStatus = "Running",
            loadAverage = "0.11/0.09/0.08",
            sshPort = 28412,
            isCpuThrottled = false,
            isDiskThrottled = false,
            suspended = false,
            policyViolation = false,
            nullroutedIps = emptyList(),
            totalAbusePoints = 0,
            maxAbusePoints = 1500,
        )

        val resultsJson = JSONArray()
        val renderedTiles = ArrayList<Pair<MatrixCase, Bitmap>>(DEFAULT_MATRIX.size)
        var passCount = 0
        var failCount = 0

        for (case in DEFAULT_MATRIX) {
            val wPx = (case.widthDp * density).roundToInt().coerceAtLeast(1)
            val hPx = (case.heightDp * density).roundToInt().coerceAtLeast(1)
            val tier = VpsWidgetRenderer.resolveTierForSize(case.widthDp, case.heightDp)

            val remoteViews = VpsWidgetRenderer.buildRemoteViewsForSize(
                context = themedContext,
                widthDp = case.widthDp,
                heightDp = case.heightDp,
                account = account,
                snapshot = snapshot,
                refreshing = false,
            )

            val host = FrameLayout(themedContext)
            val view = remoteViews.apply(themedContext, host)
            host.addView(view, FrameLayout.LayoutParams(wPx, hPx))

            val wSpec = View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY)
            host.measure(wSpec, hSpec)
            host.layout(0, 0, wPx, hPx)

            val violations = ArrayList<String>()
            auditViewTree(themedContext, view, violations)

            val passed = violations.isEmpty()
            if (passed) passCount++ else failCount++

            val tileBmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(tileBmp)
            host.draw(canvas)
            renderedTiles.add(case to tileBmp)

            resultsJson.put(
                JSONObject().apply {
                    put("id", case.id)
                    put("size_dp", "${case.widthDp}x${case.heightDp}")
                    put("tier", tier.name)
                    put("passed", passed)
                    put("violations", JSONArray(violations))
                }
            )
        }

        val themeTag = if (isDark) "dark" else "light"
        val outDir = baseContext.externalCacheDir ?: baseContext.cacheDir
        val outFile = File(outDir, "widget_matrix_${themeTag}_${dm.densityDpi}dpi.png")
        writeContactSheet(
            tiles = renderedTiles,
            results = resultsJson,
            density = density,
            densityDpi = dm.densityDpi,
            fontScale = themedContext.resources.configuration.fontScale,
            isDark = isDark,
            outFile = outFile,
        )
        renderedTiles.forEach { it.second.recycle() }

        return JSONObject().apply {
            put("ok", failCount == 0)
            put("theme", themeTag)
            put("density_dpi", dm.densityDpi)
            put("density", density.toDouble())
            put("font_scale", themedContext.resources.configuration.fontScale.toDouble())
            put("screen_dp", "${themedContext.resources.configuration.screenWidthDp}x${themedContext.resources.configuration.screenHeightDp}")
            put("total_cases", DEFAULT_MATRIX.size)
            put("passed_cases", passCount)
            put("failed_cases", failCount)
            put("contact_sheet", outFile.absolutePath)
            put("cases", resultsJson)
        }
    }

    private fun auditViewTree(context: Context, view: View, violations: MutableList<String>) {
        if (view.visibility != View.VISIBLE) return
        val name = resolveIdName(context, view.id)

        if (view.width <= 0 || view.height <= 0) {
            violations.add("COLLAPSED:$name(${view.width}x${view.height})")
            return
        }

        val parent = view.parent as? ViewGroup
        if (parent != null) {
            val parentInnerLeft = parent.paddingLeft
            val parentInnerTop = parent.paddingTop
            val parentInnerRight = parent.width - parent.paddingRight
            val parentInnerBottom = parent.height - parent.paddingBottom
            if (view.left < parentInnerLeft - 2) {
                violations.add("CLIP_LEFT_X:$name(left=${view.left}<pad=$parentInnerLeft)")
            }
            if (view.top < parentInnerTop - 2) {
                violations.add("CLIP_TOP_Y:$name(top=${view.top}<pad=$parentInnerTop)")
            }
            if (view.right > parentInnerRight + 2) {
                violations.add("OVERFLOW_X:$name(right=${view.right}>parent=$parentInnerRight)")
            }
            if (view.bottom > parentInnerBottom + 2) {
                violations.add("OVERFLOW_Y:$name(bottom=${view.bottom}>parent=$parentInnerBottom)")
            }
        }

        if (view is TextView) {
            val text = view.text?.toString().orEmpty()
            val layout = view.layout
            if (text.isNotEmpty() && layout != null) {
                val availHeight = view.height - view.paddingTop - view.paddingBottom
                val lastLine = (layout.lineCount - 1).coerceAtLeast(0)
                val lineBottom = layout.getLineBottom(lastLine)
                if (lineBottom > availHeight + 3) {
                    violations.add("CLIP_TEXT_Y:$name(text='$text',lineBottom=$lineBottom>avail=$availHeight)")
                }
                if (view.id in CRITICAL_TEXT_IDS) {
                    val ellip = layout.getEllipsisCount(lastLine)
                    if (ellip > 0) {
                        violations.add("ELLIPSIS:$name(text='$text',ellip=$ellip,w=${view.width},sz=${view.textSize.roundToInt()}px)")
                    }
                }
            }
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                auditViewTree(context, view.getChildAt(i), violations)
            }
        }
    }

    private fun writeContactSheet(
        tiles: List<Pair<MatrixCase, Bitmap>>,
        results: JSONArray,
        density: Float,
        densityDpi: Int,
        fontScale: Float,
        isDark: Boolean,
        outFile: File,
    ) {
        // Normalize preview scale so contact sheet stays crisp & reasonable size across 320-480dpi
        val previewScale = (1.6f / density).coerceIn(0.45f, 1.0f)
        val pad = 28
        val headerH = 64
        val labelH = 30
        val cols = 2

        val scaledDims = tiles.map { (_, bmp) ->
            (bmp.width * previewScale).roundToInt().coerceAtLeast(1) to
                (bmp.height * previewScale).roundToInt().coerceAtLeast(1)
        }

        // Group into 2-column rows; wide widgets (>600dp) span full row
        val rows = ArrayList<List<Int>>()
        var i = 0
        while (i < tiles.size) {
            if (tiles[i].first.widthDp >= 600) {
                rows.add(listOf(i))
                i++
            } else if (i + 1 < tiles.size && tiles[i + 1].first.widthDp < 600) {
                rows.add(listOf(i, i + 1))
                i += 2
            } else {
                rows.add(listOf(i))
                i++
            }
        }

        val colMinWidth = 520
        var sheetW = 900
        for (row in rows) {
            val rowW = pad + row.sumOf { idx -> max(scaledDims[idx].first, if (row.size > 1) colMinWidth else scaledDims[idx].first) + pad }
            sheetW = max(sheetW, rowW)
        }

        var sheetH = headerH + pad
        val rowHeights = rows.map { row ->
            labelH + row.maxOf { idx -> scaledDims[idx].second } + pad
        }
        sheetH += rowHeights.sum()

        val sheet = Bitmap.createBitmap(sheetW, sheetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(if (isDark) Color.parseColor("#0F172A") else Color.parseColor("#E2E8F0"))

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDark) Color.WHITE else Color.parseColor("#0F172A")
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 18f
            typeface = Typeface.MONOSPACE
        }
        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val passTotal = (0 until results.length()).count { results.getJSONObject(it).getBoolean("passed") }
        canvas.drawText(
            "VPS Widget Matrix · ${if (isDark) "Dark" else "Light"} · ${densityDpi}dpi · fontScale=${"%.2f".format(fontScale)} · PASS $passTotal/${results.length()}",
            pad.toFloat(),
            42f,
            titlePaint,
        )

        var y = headerH + pad / 2
        for (rIdx in rows.indices) {
            val row = rows[rIdx]
            var x = pad
            for (idx in row) {
                val (case, bmp) = tiles[idx]
                val (sw, sh) = scaledDims[idx]
                val obj = results.getJSONObject(idx)
                val ok = obj.getBoolean("passed")
                val tier = obj.getString("tier")
                labelPaint.color = when {
                    !ok -> Color.parseColor("#EF4444")
                    isDark -> Color.parseColor("#94A3B8")
                    else -> Color.parseColor("#334155")
                }
                val statusTag = if (ok) "PASS" else "FAIL"
                canvas.drawText(
                    "[$statusTag] ${case.label} -> $tier",
                    x.toFloat(),
                    (y + 20).toFloat(),
                    labelPaint,
                )
                val scaledBmp = Bitmap.createScaledBitmap(bmp, sw, sh, true)
                canvas.drawBitmap(scaledBmp, x.toFloat(), (y + labelH).toFloat(), imgPaint)
                scaledBmp.recycle()
                x += max(sw, if (row.size > 1) colMinWidth else sw) + pad
            }
            y += rowHeights[rIdx]
        }

        FileOutputStream(outFile).use { fos ->
            sheet.compress(Bitmap.CompressFormat.PNG, 92, fos)
        }
        sheet.recycle()
    }

    private fun createThemedContext(base: Context, nightMode: Int): Context {
        val cfg = Configuration(base.resources.configuration)
        cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
        return base.createConfigurationContext(cfg)
    }

    private fun resolveIdName(context: Context, id: Int): String {
        if (id == View.NO_ID) return "no_id"
        return runCatching { context.resources.getResourceEntryName(id) }.getOrDefault("0x${id.toString(16)}")
    }

    private fun parseArgs(arg: String?): Map<String, String> {
        if (arg.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in arg.split(",", "&", ";")) {
            val eq = part.indexOf('=')
            if (eq > 0) {
                out[part.substring(0, eq).trim()] = part.substring(eq + 1).trim()
            }
        }
        return out
    }
}
