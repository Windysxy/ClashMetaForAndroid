package com.github.kr328.clash.design

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.github.kr328.clash.design.adapter.NodeAdapter
import com.github.kr328.clash.design.databinding.DesignNodesBinding
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.applyLinearAdapter
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.patchDataSet
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.service.model.ProxyNode
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.resume

class NodesDesign(context: Context) : Design<NodesDesign.Request>(context) {
    sealed class Request {
        object Add : Request()
        object ImportUri : Request()
        object ImportFromLanQr : Request()
        object SyncSubscriptions : Request()
        object PreviewYaml : Request()
        data class Select(val node: ProxyNode) : Request()
        data class Edit(val node: ProxyNode) : Request()
        data class Duplicate(val node: ProxyNode) : Request()
        data class Delete(val node: ProxyNode) : Request()
    }

    private val binding = DesignNodesBinding
        .inflate(context.layoutInflater, context.root, false)

    private val adapter = NodeAdapter(
        context = context,
        onClicked = { requests.trySend(Request.Select(it)) },
        onMenuClicked = { showNodeMenu(it) },
    )

    override val root: View
        get() = binding.root

    init {
        binding.self = this
        binding.empty = true
        binding.hasSubscriptions = false

        binding.activityBarLayout.applyFrom(context)

        binding.mainList.recyclerList.also {
            it.bindAppBarElevation(binding.activityBarLayout)
            it.applyLinearAdapter(context, adapter)
        }
    }

    suspend fun patchNodes(nodes: List<ProxyNode>, selectedNodeId: String?, hasSubscriptions: Boolean) {
        withContext(Dispatchers.Main) {
            adapter.update(nodes, selectedNodeId)
            binding.empty = nodes.isEmpty()
            binding.hasSubscriptions = hasSubscriptions
        }
    }

    fun requestAdd() {
        requests.trySend(Request.Add)
    }

    fun requestImportUri() {
        requests.trySend(Request.ImportUri)
    }

    fun requestLanQrImport() {
        requests.trySend(Request.ImportFromLanQr)
    }

    fun requestSyncSubscriptions() {
        requests.trySend(Request.SyncSubscriptions)
    }

    fun requestPreview() {
        requests.trySend(Request.PreviewYaml)
    }

    private fun showNodeMenu(node: ProxyNode) {
        val items = arrayOf(
            context.getString(R.string.edit),
            context.getString(R.string.duplicate),
            context.getString(R.string.delete),
        )
        MaterialAlertDialogBuilder(context)
            .setTitle(node.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> requests.trySend(Request.Edit(node))
                    1 -> requests.trySend(Request.Duplicate(node))
                    2 -> requests.trySend(Request.Delete(node))
                }
            }
            .show()
    }

    suspend fun showImportUriDialog(): String? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val dp = context.resources.displayMetrics.density
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
            }

            val hintView = TextView(context).apply {
                text = context.getString(R.string.nodes_import_uri_hint)
                textSize = 12f
                setPadding(0, 0, 0, (8 * dp).toInt())
            }
            val editText = EditText(context).apply {
                minLines = 4
                maxLines = 10
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                hint = "http://... / https://... / ss://... / vmess://... / vless://..."
            }

            container.addView(hintView)
            container.addView(editText)

            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(R.string.nodes_import_uri)
                .setView(container)
                .setNeutralButton(R.string.nodes_paste_clipboard, null)
                .setNegativeButton(R.string.cancel) { _, _ ->
                    if (cont.isActive) cont.resume(null)
                }
                .setPositiveButton(R.string.ok) { _, _ ->
                    if (cont.isActive) cont.resume(editText.text?.toString())
                }
                .setOnDismissListener {
                    if (cont.isActive) cont.resume(null)
                }
                .create()

            dialog.setOnShowListener {
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    if (clip.isNotBlank()) {
                        editText.setText(clip)
                        editText.setSelection(clip.length)
                    }
                }
            }

            dialog.show()
            cont.invokeOnCancellation { dialog.dismiss() }
        }
    }

    suspend fun showLanQrImportDialog(
        url: String,
        received: CompletableDeferred<String>,
    ): String? {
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

                val tipsView = TextView(context).apply {
                    text = context.getString(R.string.nodes_lan_qr_tips)
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, (14 * dp).toInt())
                }
                container.addView(tipsView)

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

                val urlView = TextView(context).apply {
                    text = url
                    typeface = Typeface.MONOSPACE
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextIsSelectable(true)
                    setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
                }
                container.addView(urlView)

                val dialog = MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.nodes_lan_qr_title)
                    .setView(container)
                    .setNegativeButton(R.string.cancel) { _, _ ->
                        if (cont.isActive) cont.resume(null)
                    }
                    .setOnDismissListener {
                        if (cont.isActive) cont.resume(null)
                    }
                    .create()

                val completionHandle = received.invokeOnCompletion { err ->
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
                    completionHandle.dispose()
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

    suspend fun showNodeEditor(existing: ProxyNode?): ProxyNode? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val dp = context.resources.displayMetrics.density
            val protocols = listOf("ss", "vless", "vmess", "trojan", "hysteria2", "socks5", "http", "raw")
            val protocolLabels = listOf(
                "Shadowsocks (ss)",
                "VLESS (vless)",
                "VMess (vmess)",
                "Trojan (trojan)",
                "Hysteria2 (hysteria2)",
                "SOCKS5 (socks5)",
                "HTTP (http)",
                "Raw YAML",
            )
            val networks = listOf("", "ws", "grpc", "h2", "xhttp")
            val networkLabels = listOf("TCP (default)", "WebSocket (ws)", "gRPC (grpc)", "HTTP/2 (h2)", "XHTTP (xhttp)")

            val scroll = ScrollView(context)
            val form = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (8 * dp).toInt())
            }
            scroll.addView(form)

            fun addLabel(text: String): TextView {
                return TextView(context).apply {
                    this.text = text
                    textSize = 12f
                    setPadding(0, (8 * dp).toInt(), 0, (2 * dp).toInt())
                    form.addView(this)
                }
            }

            fun addEdit(hintText: String, initial: String, inputType: Int = InputType.TYPE_CLASS_TEXT): EditText {
                return EditText(context).apply {
                    hint = hintText
                    setText(initial)
                    this.inputType = inputType
                    form.addView(this)
                }
            }

            addLabel(context.getString(R.string.nodes_field_type))
            val typeSpinner = Spinner(context).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, protocolLabels)
                val idx = protocols.indexOf(existing?.type?.lowercase() ?: "ss").coerceAtLeast(0)
                setSelection(idx)
            }
            form.addView(typeSpinner)

            val nameLabel = addLabel(context.getString(R.string.nodes_field_name))
            val nameEdit = addEdit("e.g. HK-01", existing?.name.orEmpty())

            val serverLabel = addLabel(context.getString(R.string.nodes_field_server))
            val serverEdit = addEdit("e.g. example.com", existing?.server.orEmpty())

            val portLabel = addLabel(context.getString(R.string.nodes_field_port))
            val portEdit = addEdit("443", (existing?.port ?: 443).toString(), InputType.TYPE_CLASS_NUMBER)

            val usernameLabel = addLabel(context.getString(R.string.nodes_field_username))
            val usernameEdit = addEdit("Optional", existing?.username.orEmpty())

            val passwordLabel = addLabel(context.getString(R.string.nodes_field_password))
            val passwordEdit = addEdit("Password / UUID", existing?.password.orEmpty())

            val cipherLabel = addLabel(context.getString(R.string.nodes_field_cipher))
            val cipherEdit = addEdit("aes-256-gcm / auto", existing?.cipher.orEmpty())

            val tlsCheck = CheckBox(context).apply {
                text = "TLS"
                isChecked = existing?.tls ?: false
            }
            form.addView(tlsCheck)

            val sniLabel = addLabel("SNI / ServerName")
            val sniEdit = addEdit("Optional", existing?.sni.orEmpty())

            val skipCertCheck = CheckBox(context).apply {
                text = "skip-cert-verify"
                isChecked = existing?.skipCertVerify ?: false
            }
            form.addView(skipCertCheck)

            val udpCheck = CheckBox(context).apply {
                text = "UDP"
                isChecked = existing?.udp ?: true
            }
            form.addView(udpCheck)

            val flowLabel = addLabel("Flow (VLESS)")
            val flowEdit = addEdit("e.g. xtls-rprx-vision", existing?.flow.orEmpty())

            val fpLabel = addLabel("client-fingerprint")
            val fpEdit = addEdit("e.g. chrome", existing?.fingerprint.orEmpty())

            val pbkLabel = addLabel("Reality public-key (VLESS)")
            val pbkEdit = addEdit("Optional", existing?.realityPublicKey.orEmpty())

            val sidLabel = addLabel("Reality short-id (VLESS)")
            val sidEdit = addEdit("Optional", existing?.realityShortId.orEmpty())

            val obfsLabel = addLabel("Obfs (Hysteria2)")
            val obfsEdit = addEdit("e.g. salamander", existing?.obfs.orEmpty())

            val obfsPassLabel = addLabel("Obfs Password (Hysteria2)")
            val obfsPassEdit = addEdit("Optional", existing?.obfsPassword.orEmpty())

            val netLabel = addLabel(context.getString(R.string.nodes_field_network))
            val netSpinner = Spinner(context).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, networkLabels)
                val idx = networks.indexOf(existing?.network?.lowercase() ?: "").coerceAtLeast(0)
                setSelection(idx)
            }
            form.addView(netSpinner)

            val wsPathLabel = addLabel("WS Path / gRPC ServiceName")
            val wsPathEdit = addEdit("e.g. /ws", existing?.wsPath.orEmpty())

            val wsHostLabel = addLabel("WS / H2 Host")
            val wsHostEdit = addEdit("Optional", existing?.wsHost.orEmpty())

            val rawLabel = addLabel(context.getString(R.string.nodes_field_extra_yaml))
            val rawEdit = addEdit(
                "Optional extra YAML lines",
                existing?.rawYaml.orEmpty(),
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            ).apply {
                minLines = 2
                typeface = Typeface.MONOSPACE
            }

            fun setVis(visible: Boolean, vararg views: View) {
                val v = if (visible) View.VISIBLE else View.GONE
                views.forEach { it.visibility = v }
            }

            fun updateFieldVisibility(proto: String) {
                val isRaw = proto == "raw"
                setVis(!isRaw, serverLabel, serverEdit, portLabel, portEdit, udpCheck)
                setVis(proto == "socks5" || proto == "http", usernameLabel, usernameEdit)
                setVis(!isRaw, passwordLabel, passwordEdit)
                passwordLabel.text = if (proto == "vmess" || proto == "vless") "UUID" else context.getString(R.string.nodes_field_password)
                setVis(proto == "ss" || proto == "vmess", cipherLabel, cipherEdit)
                setVis(proto in listOf("vmess", "vless", "socks5", "http"), tlsCheck)
                setVis(proto in listOf("vmess", "vless", "trojan", "hysteria2", "http"), sniLabel, sniEdit, skipCertCheck)
                setVis(proto == "vless", flowLabel, flowEdit, pbkLabel, pbkEdit, sidLabel, sidEdit)
                setVis(proto in listOf("vmess", "vless", "trojan"), fpLabel, fpEdit, netLabel, netSpinner, wsPathLabel, wsPathEdit, wsHostLabel, wsHostEdit)
                setVis(proto == "hysteria2", obfsLabel, obfsEdit, obfsPassLabel, obfsPassEdit)
                rawLabel.text = if (isRaw) "Proxy YAML" else context.getString(R.string.nodes_field_extra_yaml)
                rawEdit.minLines = if (isRaw) 6 else 2
            }

            typeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    updateFieldVisibility(protocols[position])
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
            updateFieldVisibility(protocols[typeSpinner.selectedItemPosition])

            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(if (existing == null) R.string.nodes_add else R.string.nodes_edit)
                .setView(scroll)
                .setNegativeButton(R.string.cancel) { _, _ ->
                    if (cont.isActive) cont.resume(null)
                }
                .setPositiveButton(R.string.save) { _, _ ->
                    val proto = protocols[typeSpinner.selectedItemPosition]
                    val server = serverEdit.text?.toString()?.trim().orEmpty()
                    val port = portEdit.text?.toString()?.trim()?.toIntOrNull() ?: 443
                    val rawYaml = rawEdit.text?.toString()?.trim().orEmpty()

                    var name = nameEdit.text?.toString()?.trim().orEmpty()
                    if (name.isBlank() && proto == "raw") {
                        val nameMatch = Regex("""(?m)^\s*-?\s*name\s*:\s*["']?([^"'\n]+)["']?""").find(rawYaml)
                        name = nameMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    }
                    if (name.isBlank()) {
                        name = if (proto == "raw") "Custom-YAML" else "${proto.uppercase()}-$server:$port"
                    }

                    val result = ProxyNode(
                        id = existing?.id ?: UUID.randomUUID().toString(),
                        name = name,
                        type = proto,
                        server = server,
                        port = port,
                        username = usernameEdit.text?.toString()?.trim().orEmpty(),
                        password = passwordEdit.text?.toString()?.trim().orEmpty(),
                        cipher = cipherEdit.text?.toString()?.trim().orEmpty(),
                        tls = tlsCheck.isChecked || proto == "trojan" || proto == "hysteria2",
                        sni = sniEdit.text?.toString()?.trim().orEmpty(),
                        skipCertVerify = skipCertCheck.isChecked,
                        udp = udpCheck.isChecked,
                        network = networks[netSpinner.selectedItemPosition],
                        wsPath = wsPathEdit.text?.toString()?.trim().orEmpty(),
                        wsHost = wsHostEdit.text?.toString()?.trim().orEmpty(),
                        xhttpMode = existing?.xhttpMode.orEmpty(),
                        flow = flowEdit.text?.toString()?.trim().orEmpty(),
                        fingerprint = fpEdit.text?.toString()?.trim().orEmpty(),
                        realityPublicKey = pbkEdit.text?.toString()?.trim().orEmpty(),
                        realityShortId = sidEdit.text?.toString()?.trim().orEmpty(),
                        obfs = obfsEdit.text?.toString()?.trim().orEmpty(),
                        obfsPassword = obfsPassEdit.text?.toString()?.trim().orEmpty(),
                        rawYaml = rawYaml,
                    )
                    if (cont.isActive) cont.resume(result)
                }
                .setOnDismissListener {
                    if (cont.isActive) cont.resume(null)
                }
                .show()

            cont.invokeOnCancellation { dialog.dismiss() }
        }
    }

    suspend fun showMergedYamlPreview(yaml: String, nodeCount: Int) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine<Unit> { cont ->
            val dp = context.resources.displayMetrics.density
            val scroll = ScrollView(context)
            val tv = TextView(context).apply {
                text = yaml
                typeface = Typeface.MONOSPACE
                textSize = 11f
                setTextIsSelectable(true)
                setPadding((16 * dp).toInt(), (12 * dp).toInt(), (16 * dp).toInt(), (12 * dp).toInt())
            }
            scroll.addView(tv)

            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.nodes_preview_title, nodeCount))
                .setView(scroll)
                .setPositiveButton(R.string.close) { _, _ -> }
                .setOnDismissListener {
                    if (cont.isActive) cont.resume(Unit)
                }
                .show()

            cont.invokeOnCancellation { dialog.dismiss() }
        }
    }

    suspend fun <T> withProgressDialog(message: String, block: suspend () -> T): T {
        val dialog = withContext(Dispatchers.Main) {
            val dp = context.resources.displayMetrics.density
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding((20 * dp).toInt(), (18 * dp).toInt(), (20 * dp).toInt(), (18 * dp).toInt())
                addView(ProgressBar(context))
                addView(TextView(context).apply {
                    text = message
                    setPadding((16 * dp).toInt(), 0, 0, 0)
                })
            }
            MaterialAlertDialogBuilder(context)
                .setView(row)
                .setCancelable(false)
                .show()
        }
        return try {
            block()
        } finally {
            withContext(Dispatchers.Main) {
                runCatching { dialog.dismiss() }
            }
        }
    }

    suspend fun showErrorDialog(message: String) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine<Unit> { cont ->
            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(R.string.nodes_merge_failed)
                .setMessage(message)
                .setPositiveButton(R.string.ok) { _, _ -> }
                .setOnDismissListener {
                    if (cont.isActive) cont.resume(Unit)
                }
                .show()

            cont.invokeOnCancellation { dialog.dismiss() }
        }
    }
}
