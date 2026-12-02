package com.github.kr328.clash.service.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class ProxyNode(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: String, // ss, vmess, vless, trojan, hysteria2, socks5, http, raw
    val server: String = "",
    val port: Int = 443,
    val password: String = "", // password or uuid
    val username: String = "", // socks5/http username
    val cipher: String = "", // ss cipher or vmess cipher (auto)
    val tls: Boolean = false,
    val sni: String = "",
    val skipCertVerify: Boolean = false,
    val udp: Boolean = true,
    val network: String = "", // "", tcp, ws, grpc, h2, xhttp
    val wsPath: String = "",
    val wsHost: String = "",
    val xhttpMode: String = "", // xhttp mode: auto, packet-up, stream-up, stream-one
    val flow: String = "", // vless flow e.g. xtls-rprx-vision
    val fingerprint: String = "", // client-fingerprint
    val realityPublicKey: String = "",
    val realityShortId: String = "",
    val obfs: String = "", // hysteria2 obfs
    val obfsPassword: String = "", // hysteria2 obfs-password
    val rawYaml: String = "", // extra YAML fields or full proxy YAML when type == "raw"
    val rawProtocol: String = "", // original Clash proxy type when imported as raw YAML
    val sourceUrl: String = "", // subscription URL if imported from subscription
) {
    fun summary(): String {
        if (type == "raw" && server.isBlank()) {
            return if (sourceUrl.isNotBlank()) "订阅节点 (YAML)" else "YAML 片段"
        }
        val base = if (server.isNotBlank()) "$server:$port" else ""
        val tags = buildList {
            if (tls || type == "trojan" || type == "hysteria2") add("TLS")
            if (realityPublicKey.isNotBlank()) add("Reality")
            if (network.isNotBlank() && network != "tcp") add(network.uppercase())
            if (sourceUrl.isNotBlank()) add("订阅")
        }
        return when {
            base.isNotBlank() && tags.isNotEmpty() -> "$base · ${tags.joinToString("/")}"
            base.isNotBlank() -> base
            tags.isNotEmpty() -> tags.joinToString("/")
            else -> "YAML"
        }
    }

    fun protocolBadge(): String {
        val effective = if (type == "raw" && rawProtocol.isNotBlank()) rawProtocol else type
        return when (effective.lowercase()) {
            "ss" -> "SS"
            "ssr" -> "SSR"
            "vmess" -> "VMESS"
            "vless" -> "VLESS"
            "trojan" -> "TROJAN"
            "hysteria2", "hy2" -> "HY2"
            "hysteria" -> "HY"
            "tuic" -> "TUIC"
            "anytls" -> "ANYTLS"
            "wireguard", "wg" -> "WG"
            "socks5" -> "SOCKS5"
            "http" -> "HTTP"
            "raw" -> "YAML"
            else -> effective.uppercase().take(6)
        }
    }
}
