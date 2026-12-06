package com.github.kr328.clash.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.design.databinding.DesignVpsStatusBinding
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.resolveThemedColor
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.design.view.VpsTrafficChartView
import com.github.kr328.clash.service.vps.KiwiVmConfigStore
import com.github.kr328.clash.service.vps.VpsAccountConfig
import com.github.kr328.clash.service.vps.VpsLanConfigPayload
import com.github.kr328.clash.service.vps.VpsStatusSnapshot
import com.github.kr328.clash.service.vps.VpsUsagePoint
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.ceil

class VpsStatusDesign(context: Context) : Design<VpsStatusDesign.Request>(context) {
    enum class TrendRange(val hours: Int, val bucketCount: Int) {
        Hours24(24, 24),
        Days7(24 * 7, 14),
        Days30(24 * 30, 30),
    }

    data class AccountFormResult(
        val existingId: String?,
        val label: String,
        val veid: String,
        val apiKey: String,
    )

    sealed class Request {
        object Refresh : Request()
        object AddAccount : Request()
        object EditCurrent : Request()
        object DeleteCurrent : Request()
        object QrSetup : Request()
        data class SelectAccount(val accountId: String) : Request()
    }

    private val binding = DesignVpsStatusBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    private var currentRange: TrendRange = TrendRange.Hours24
    private var lastUsagePoints: List<VpsUsagePoint> = emptyList()
    private var usageLoading: Boolean = false

    private val primaryColor = context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)
    private val greenColor = Color.parseColor("#10B981")
    private val amberColor = Color.parseColor("#F59E0B")
    private val redColor = Color.parseColor("#EF4444")

    init {
        binding.self = this
        binding.activityBarLayout.applyFrom(context)

        binding.trendRangeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val next = when (checkedId) {
                R.id.btn_range_7d -> TrendRange.Days7
                R.id.btn_range_30d -> TrendRange.Days30
                else -> TrendRange.Hours24
            }
            if (next != currentRange) {
                currentRange = next
                renderUsageChart()
            }
        }
    }

    fun requestRefresh() {
        requests.trySend(Request.Refresh)
    }

    fun requestAddAccount() {
        requests.trySend(Request.AddAccount)
    }

    fun requestEditCurrent() {
        requests.trySend(Request.EditCurrent)
    }

    fun requestDeleteCurrent() {
        requests.trySend(Request.DeleteCurrent)
    }

    fun requestQrSetup() {
        requests.trySend(Request.QrSetup)
    }

    suspend fun setLoading(loading: Boolean) = withContext(Dispatchers.Main) {
        binding.loading = loading
        if (loading) {
            binding.tvVpsUpdatedAt.text = context.getString(R.string.vps_updating)
        }
    }

    suspend fun setError(message: String?) = withContext(Dispatchers.Main) {
        if (message.isNullOrBlank()) {
            binding.vpsErrorCard.visibility = View.GONE
        } else {
            binding.tvVpsError.text = message
            binding.vpsErrorCard.visibility = View.VISIBLE
        }
    }

    suspend fun renderAccounts(
        accounts: List<VpsAccountConfig>,
        selected: VpsAccountConfig?,
        snapshot: VpsStatusSnapshot?,
    ) = withContext(Dispatchers.Main) {
        binding.hasAccount = selected != null
        if (selected == null) {
            binding.vpsAccountScroll.visibility = View.GONE
            binding.vpsErrorCard.visibility = View.GONE
            return@withContext
        }

        // Account switcher chips when multiple accounts exist
        if (accounts.size >= 2) {
            binding.vpsAccountScroll.visibility = View.VISIBLE
            binding.vpsAccountStrip.removeAllViews()
            val dp = context.resources.displayMetrics.density
            accounts.forEach { acc ->
                val isSelected = acc.id == selected.id
                val chip = MaterialButton(
                    context,
                    null,
                    if (isSelected) com.google.android.material.R.attr.materialButtonStyle
                    else com.google.android.material.R.attr.materialButtonOutlinedStyle,
                ).apply {
                    text = acc.displayName()
                    isAllCaps = false
                    textSize = 13f
                    insetTop = 0
                    insetBottom = 0
                    minHeight = (36 * dp).toInt()
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        (36 * dp).toInt(),
                    ).apply {
                        marginEnd = (8 * dp).toInt()
                    }
                    setOnClickListener {
                        if (!isSelected) {
                            requests.trySend(Request.SelectAccount(acc.id))
                        }
                    }
                }
                binding.vpsAccountStrip.addView(chip)
            }
        } else {
            binding.vpsAccountScroll.visibility = View.GONE
        }

        renderSnapshot(selected, snapshot)
    }

    suspend fun setUsageLoading(loading: Boolean) = withContext(Dispatchers.Main) {
        usageLoading = loading
        renderUsageChart()
    }

    suspend fun setUsageHistory(points: List<VpsUsagePoint>) = withContext(Dispatchers.Main) {
        lastUsagePoints = points
        usageLoading = false
        renderUsageChart()
    }

    private fun renderSnapshot(account: VpsAccountConfig, snap: VpsStatusSnapshot?) {
        binding.tvVpsName.text = account.displayName(snap?.hostname)

        if (snap == null) {
            binding.tvVpsSubtitle.text = "VEID ${account.veid}"
            styleBadge(binding.tvVpsStatusBadge, context.getString(R.string.vps_updating), primaryColor)
            binding.tvBwUsed.text = "--"
            binding.tvBwTotal.text = ""
            binding.tvBwPercent.text = ""
            binding.progressBw.progress = 0
            binding.tvBwRemaining.text = "--"
            binding.tvBwReset.text = "--"
            binding.tvBwMultiplier.text = "--"
            binding.vpsAlertCard.visibility = View.GONE
            binding.tvResLoad.text = "--"
            binding.tvResMem.text = "--"
            binding.progressMem.progress = 0
            binding.tvResDisk.text = "--"
            binding.progressDisk.progress = 0
            binding.rowResSwap.visibility = View.GONE
            binding.vpsDetailsList.removeAllViews()
            return
        }

        // Subtitle: location + plan + VEID
        val subtitleParts = listOfNotNull(
            snap.nodeLocation.takeIf { it.isNotEmpty() },
            snap.plan.takeIf { it.isNotEmpty() },
            "VEID ${account.veid}",
        )
        binding.tvVpsSubtitle.text = subtitleParts.joinToString(" · ")

        // Status badge
        val statusRaw = snap.veStatus.orEmpty()
        val (badgeLabel, badgeColor) = when {
            snap.suspended -> context.getString(R.string.vps_alert_suspended) to redColor
            statusRaw.equals("Running", ignoreCase = true) ->
                context.getString(R.string.vps_status_running) to greenColor
            statusRaw.equals("Stopped", ignoreCase = true) ->
                context.getString(R.string.vps_status_stopped) to redColor
            statusRaw.isNotEmpty() -> statusRaw to amberColor
            else -> context.getString(R.string.vps_status_unknown) to primaryColor
        }
        styleBadge(binding.tvVpsStatusBadge, badgeLabel, badgeColor)

        // Bandwidth Hero
        val pct = snap.usagePercent
        val bwColor = when {
            pct >= 90.0 -> redColor
            pct >= 75.0 -> amberColor
            else -> primaryColor
        }
        binding.tvBwUsed.text = formatTrafficBytes(snap.usedBytes)
        binding.tvBwUsed.setTextColor(bwColor)
        binding.tvBwTotal.text = context.getString(R.string.format_vps_quota_of, formatTrafficBytes(snap.totalBytes))
        binding.tvBwPercent.text = String.format(Locale.US, "%.1f%%", pct)
        binding.tvBwPercent.setTextColor(bwColor)
        binding.progressBw.setIndicatorColor(bwColor)
        binding.progressBw.progress = (pct * 10.0).toInt().coerceIn(0, 1000)

        binding.tvBwRemaining.text = formatTrafficBytes(snap.remainingBytes)
        binding.tvBwReset.text = formatResetCountdown(context, snap.nextResetEpochSec)
        binding.tvBwMultiplier.text = formatMultiplier(snap.multiplier)

        val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(snap.fetchedAtMs))
        val modeBadge = context.getString(if (snap.isLive) R.string.vps_badge_live else R.string.vps_badge_cached)
        binding.tvVpsUpdatedAt.text = "${context.getString(R.string.format_vps_updated_at, timeStr)} · $modeBadge"

        // Alerts
        if (snap.hasAnyAlert) {
            val alerts = ArrayList<String>()
            if (snap.suspended) alerts.add("• ${context.getString(R.string.vps_alert_suspended)}")
            if (snap.policyViolation) alerts.add("• ${context.getString(R.string.vps_alert_policy)}")
            if (snap.isCpuThrottled) alerts.add("• ${context.getString(R.string.vps_alert_cpu_throttled)}")
            if (snap.isDiskThrottled) alerts.add("• ${context.getString(R.string.vps_alert_disk_throttled)}")
            if (snap.nullroutedIps.isNotEmpty()) {
                alerts.add("• ${context.getString(R.string.vps_alert_nullroute)}: ${snap.nullroutedIps.joinToString(", ")}")
            }
            binding.tvVpsAlerts.text = alerts.joinToString("\n")
            binding.vpsAlertCard.visibility = View.VISIBLE
        } else {
            binding.vpsAlertCard.visibility = View.GONE
        }

        // Resources Card
        binding.tvResLoad.text = snap.loadAverage ?: "--"

        val memUsed = snap.memUsedBytes
        if (memUsed != null && snap.planRamBytes > 0L) {
            val memPct = (memUsed.toDouble() * 100.0 / snap.planRamBytes.toDouble()).coerceIn(0.0, 100.0)
            binding.tvResMem.text = "${formatTrafficBytes(memUsed)} / ${formatTrafficBytes(snap.planRamBytes)} (${memPct.toInt()}%)"
            binding.progressMem.progress = (memPct * 10.0).toInt().coerceIn(0, 1000)
        } else if (snap.planRamBytes > 0L) {
            binding.tvResMem.text = formatTrafficBytes(snap.planRamBytes)
            binding.progressMem.progress = 0
        } else {
            binding.tvResMem.text = "--"
            binding.progressMem.progress = 0
        }

        val diskTotal = snap.effectiveDiskTotalBytes
        val diskUsed = snap.usedDiskBytes
        if (diskUsed != null && diskTotal > 0L) {
            val diskPct = (diskUsed.toDouble() * 100.0 / diskTotal.toDouble()).coerceIn(0.0, 100.0)
            binding.tvResDisk.text = "${formatTrafficBytes(diskUsed)} / ${formatTrafficBytes(diskTotal)} (${diskPct.toInt()}%)"
            binding.progressDisk.progress = (diskPct * 10.0).toInt().coerceIn(0, 1000)
        } else if (diskTotal > 0L) {
            binding.tvResDisk.text = formatTrafficBytes(diskTotal)
            binding.progressDisk.progress = 0
        } else {
            binding.tvResDisk.text = "--"
            binding.progressDisk.progress = 0
        }

        val swapTotal = snap.swapTotalBytes?.takeIf { it > 0L } ?: snap.planSwapBytes.takeIf { it > 0L }
        val swapUsed = snap.swapUsedBytes
        if (swapTotal != null && swapTotal > 0L) {
            binding.rowResSwap.visibility = View.VISIBLE
            binding.tvResSwap.text = if (swapUsed != null) {
                "${formatTrafficBytes(swapUsed)} / ${formatTrafficBytes(swapTotal)}"
            } else {
                formatTrafficBytes(swapTotal)
            }
        } else {
            binding.rowResSwap.visibility = View.GONE
        }

        // Instance details rows
        binding.vpsDetailsList.removeAllViews()
        fun addDetailRow(label: String, value: String, copyable: Boolean = false) {
            if (value.isBlank()) return
            val dp = context.resources.displayMetrics.density
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (7 * dp).toInt(), 0, (7 * dp).toInt())
                if (copyable) {
                    setBackgroundResource(R.drawable.bg_tv_focus_highlight)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("vps_ip", value))
                        Toast.makeText(
                            context,
                            context.getString(R.string.format_vps_ip_copied, value),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
            val labelTv = TextView(context).apply {
                text = label
                alpha = 0.65f
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f)
            }
            val valTv = TextView(context).apply {
                text = value
                textSize = 13f
                gravity = Gravity.END
                if (copyable) {
                    typeface = Typeface.MONOSPACE
                    setTextColor(primaryColor)
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f)
            }
            row.addView(labelTv)
            row.addView(valTv)
            binding.vpsDetailsList.addView(row)
        }

        addDetailRow(context.getString(R.string.vps_detail_hostname), snap.hostname)
        addDetailRow(
            context.getString(R.string.vps_detail_location),
            listOf(snap.nodeLocation, snap.nodeAlias).filter { it.isNotEmpty() }.joinToString(" · "),
        )
        addDetailRow(context.getString(R.string.vps_detail_plan), snap.plan)
        addDetailRow(
            context.getString(R.string.vps_detail_os),
            listOf(snap.os, snap.vmType.uppercase(Locale.US)).filter { it.isNotEmpty() }.joinToString(" / "),
        )
        if (snap.ipAddresses.isNotEmpty()) {
            addDetailRow(
                context.getString(R.string.vps_detail_ip),
                snap.ipAddresses.first(),
                copyable = true,
            )
        }
        snap.sshPort?.let {
            addDetailRow(context.getString(R.string.vps_detail_ssh_port), it.toString())
        }
        addDetailRow(context.getString(R.string.vps_detail_veid), account.veid)
        if (snap.maxAbusePoints > 0) {
            addDetailRow(
                context.getString(R.string.vps_detail_abuse),
                "${snap.totalAbusePoints} / ${snap.maxAbusePoints}",
            )
        }
    }

    private fun renderUsageChart() {
        if (usageLoading && lastUsagePoints.isEmpty()) {
            binding.vpsTrafficChart.setBuckets(emptyList())
            binding.tvTrendPlaceholder.text = context.getString(R.string.vps_trend_loading)
            binding.tvTrendPlaceholder.visibility = View.VISIBLE
            binding.tvTrendSummary.text = ""
            return
        }

        if (lastUsagePoints.isEmpty()) {
            binding.vpsTrafficChart.setBuckets(emptyList())
            binding.tvTrendPlaceholder.text = context.getString(R.string.vps_trend_empty)
            binding.tvTrendPlaceholder.visibility = View.VISIBLE
            binding.tvTrendSummary.text = ""
            return
        }

        val nowSec = (lastUsagePoints.maxOfOrNull { it.timestampSec } ?: (System.currentTimeMillis() / 1000L))
        val windowSec = currentRange.hours.toLong() * 3600L
        val startSec = nowSec - windowSec
        val filtered = lastUsagePoints.filter { it.timestampSec >= startSec }

        if (filtered.isEmpty()) {
            binding.vpsTrafficChart.setBuckets(emptyList())
            binding.tvTrendPlaceholder.text = context.getString(R.string.vps_trend_empty)
            binding.tvTrendPlaceholder.visibility = View.VISIBLE
            binding.tvTrendSummary.text = ""
            return
        }

        val bucketCount = currentRange.bucketCount
        val bucketSec = (windowSec / bucketCount).coerceAtLeast(1L)
        val totals = LongArray(bucketCount)
        var sumIn = 0L
        var sumOut = 0L
        var peakCpu = 0

        for (pt in filtered) {
            val idx = ((pt.timestampSec - startSec) / bucketSec).toInt().coerceIn(0, bucketCount - 1)
            totals[idx] += pt.totalNetworkBytes
            sumIn += pt.networkInBytes
            sumOut += pt.networkOutBytes
            if (pt.cpuUsage > peakCpu) peakCpu = pt.cpuUsage
        }

        val fmt = SimpleDateFormat(
            if (currentRange == TrendRange.Hours24) "HH:mm" else "MM-dd",
            Locale.getDefault(),
        )
        val buckets = ArrayList<VpsTrafficChartView.Bucket>(bucketCount)
        for (i in 0 until bucketCount) {
            val tsMs = (startSec + i * bucketSec) * 1000L
            buckets.add(VpsTrafficChartView.Bucket(fmt.format(Date(tsMs)), totals[i]))
        }

        binding.tvTrendPlaceholder.visibility = View.GONE
        binding.vpsTrafficChart.setBuckets(buckets)
        binding.tvTrendSummary.text = context.getString(
            R.string.format_vps_trend_summary,
            formatTrafficBytes(sumIn + sumOut),
            formatTrafficBytes(sumIn),
            formatTrafficBytes(sumOut),
            peakCpu,
        )
    }

    private fun styleBadge(view: TextView, text: String, color: Int) {
        view.text = text
        view.setTextColor(color)
        val dp = context.resources.displayMetrics.density
        view.background = GradientDrawable().apply {
            cornerRadius = 99f * dp
            setColor(ColorUtils.setAlphaComponent(color, 34))
        }
    }

    suspend fun showAccountEditorDialog(existing: VpsAccountConfig?): AccountFormResult? =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val dp = context.resources.displayMetrics.density
                val scroll = ScrollView(context)
                val form = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((22 * dp).toInt(), (12 * dp).toInt(), (22 * dp).toInt(), (8 * dp).toInt())
                }
                scroll.addView(form)

                fun addFieldLabel(resId: Int) {
                    form.addView(TextView(context).apply {
                        setText(resId)
                        textSize = 13f
                        alpha = 0.78f
                        setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
                    })
                }

                addFieldLabel(R.string.vps_field_label)
                val labelEdit = EditText(context).apply {
                    setHint(R.string.vps_field_label_hint)
                    setText(existing?.label.orEmpty())
                    isSingleLine = true
                }
                form.addView(labelEdit)

                addFieldLabel(R.string.vps_field_veid)
                val veidEdit = EditText(context).apply {
                    setHint(R.string.vps_field_veid_hint)
                    setText(existing?.veid.orEmpty())
                    inputType = InputType.TYPE_CLASS_NUMBER
                    isSingleLine = true
                }
                form.addView(veidEdit)

                addFieldLabel(R.string.vps_field_api_key)
                val keyEdit = EditText(context).apply {
                    hint = if (existing != null) {
                        context.getString(
                            R.string.vps_field_api_key_keep_hint,
                            KiwiVmConfigStore.maskSecret(existing.apiKey),
                        )
                    } else {
                        context.getString(R.string.vps_field_api_key_hint)
                    }
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    typeface = Typeface.MONOSPACE
                    isSingleLine = true
                }
                form.addView(keyEdit)

                val dialog = MaterialAlertDialogBuilder(context)
                    .setTitle(if (existing == null) R.string.vps_dialog_add_title else R.string.vps_dialog_edit_title)
                    .setView(scroll)
                    .setPositiveButton(R.string.save, null)
                    .setNegativeButton(R.string.cancel) { _, _ ->
                        if (cont.isActive) cont.resume(null)
                    }
                    .setOnDismissListener {
                        if (cont.isActive) cont.resume(null)
                    }
                    .create()

                dialog.setOnShowListener {
                    dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                        val veid = veidEdit.text?.toString()?.trim().orEmpty()
                        val apiKey = keyEdit.text?.toString()?.trim().orEmpty()
                        val label = labelEdit.text?.toString()?.trim().orEmpty()

                        val validKey = apiKey.isNotEmpty() || existing != null
                        if (veid.isEmpty() || !validKey) {
                            Toast.makeText(context, R.string.vps_validation_missing, Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }

                        if (cont.isActive) {
                            cont.resume(
                                AccountFormResult(
                                    existingId = existing?.id,
                                    label = label,
                                    veid = veid,
                                    apiKey = apiKey,
                                )
                            )
                        }
                        dialog.dismiss()
                    }
                }

                dialog.show()
                cont.invokeOnCancellation { dialog.dismiss() }
            }
        }

    suspend fun confirmDeleteAccount(account: VpsAccountConfig): Boolean =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val dialog = MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.vps_delete_confirm_title)
                    .setMessage(
                        context.getString(
                            R.string.format_vps_delete_confirm_msg,
                            account.displayName(),
                            account.veid,
                        )
                    )
                    .setPositiveButton(R.string.vps_delete_account) { _, _ ->
                        if (cont.isActive) cont.resume(true)
                    }
                    .setNegativeButton(R.string.cancel) { _, _ ->
                        if (cont.isActive) cont.resume(false)
                    }
                    .setOnDismissListener {
                        if (cont.isActive) cont.resume(false)
                    }
                    .show()

                cont.invokeOnCancellation { dialog.dismiss() }
            }
        }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun showLanQrConfigDialog(
        url: String,
        received: CompletableDeferred<VpsLanConfigPayload>,
    ): VpsLanConfigPayload? {
        val qrBitmap = withContext(Dispatchers.Default) {
            generateQrBitmap(url, 520)
        }
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val dp = context.resources.displayMetrics.density
                val container = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding((24 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt(), (8 * dp).toInt())
                }

                container.addView(TextView(context).apply {
                    text = context.getString(R.string.vps_qr_tips)
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, (14 * dp).toInt())
                })

                if (qrBitmap != null) {
                    val qrSizePx = (220 * dp).toInt()
                    val qrFrame = FrameLayout(context).apply {
                        setBackgroundColor(Color.WHITE)
                        val pad = (10 * dp).toInt()
                        setPadding(pad, pad, pad, pad)
                    }
                    val imageView = ImageView(context).apply {
                        setImageBitmap(qrBitmap)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        layoutParams = FrameLayout.LayoutParams(qrSizePx, qrSizePx)
                    }
                    qrFrame.addView(imageView)
                    container.addView(
                        qrFrame,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ),
                    )
                }

                container.addView(TextView(context).apply {
                    text = url
                    typeface = Typeface.MONOSPACE
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextIsSelectable(true)
                    setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
                })

                val dialog = MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.vps_qr_title)
                    .setView(container)
                    .setNegativeButton(R.string.cancel) { _, _ ->
                        if (cont.isActive) cont.resume(null)
                    }
                    .setOnDismissListener {
                        if (cont.isActive) cont.resume(null)
                    }
                    .create()

                val handle = received.invokeOnCompletion { err ->
                    if (err == null && received.isCompleted) {
                        val payload = runCatching { received.getCompleted() }.getOrNull()
                        dialog.window?.decorView?.post {
                            if (cont.isActive) cont.resume(payload)
                            runCatching { dialog.dismiss() }
                        } ?: run {
                            if (cont.isActive) cont.resume(payload)
                        }
                    }
                }

                dialog.show()
                cont.invokeOnCancellation {
                    handle.dispose()
                    runCatching { dialog.dismiss() }
                }
            }
        }
    }

    private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
        val hints = mapOf(
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val offset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[offset + x] = if (bitMatrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        }
    }.getOrNull()

    companion object {
        fun formatResetCountdown(context: Context, nextResetEpochSec: Long): String {
            if (nextResetEpochSec <= 0L) return "--"
            val nowSec = System.currentTimeMillis() / 1000L
            val diffSec = nextResetEpochSec - nowSec
            val dateStr = SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(nextResetEpochSec * 1000L))
            val countdown = if (diffSec <= 0L) {
                context.getString(R.string.vps_reset_today)
            } else {
                val days = ceil(diffSec.toDouble() / 86400.0).toInt().coerceAtLeast(1)
                context.getString(R.string.format_vps_reset_days, days)
            }
            return "$countdown ($dateStr)"
        }

        fun formatHomeSummary(context: Context, snap: VpsStatusSnapshot): String {
            val nowSec = System.currentTimeMillis() / 1000L
            val diffSec = snap.nextResetEpochSec - nowSec
            val resetShort = when {
                snap.nextResetEpochSec <= 0L -> "--"
                diffSec <= 0L -> context.getString(R.string.vps_reset_today)
                else -> {
                    val days = ceil(diffSec.toDouble() / 86400.0).toInt().coerceAtLeast(1)
                    context.getString(R.string.format_vps_reset_days, days)
                }
            }
            val pctText = String.format(Locale.US, "%.1f%%", snap.usagePercent)
            return context.getString(
                R.string.format_vps_home_summary,
                formatTrafficBytes(snap.usedBytes),
                formatTrafficBytes(snap.totalBytes),
                pctText,
                resetShort,
            )
        }

        private fun formatMultiplier(multiplier: Double): String {
            val fmt = DecimalFormat("0.##")
            return "${fmt.format(multiplier)}×"
        }
    }
}
