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
    val network: String = "", // "", tcp, ws, grpc
    val wsPath: String = "",
    val wsHost: String = "",
    val flow: String = "", // vless flow e.g. xtls-rprx-vision
    val fingerprint: String = "", // client-fingerprint
    val realityPublicKey: String = "",
    val realityShortId: String = "",
    val obfs: String = "", // hysteria2 obfs
    val obfsPassword: String = "", // hysteria2 obfs-password
    val rawYaml: String = "", // extra YAML fields or full proxy YAML when type == "raw"
) {
    fun summary(): String {
        if (type == "raw") {
            return "YAML 片段"
        }
        val base = "$server:$port"
        val tags = buildList {
            if (tls || type == "trojan" || type == "hysteria2") add("TLS")
            if (realityPublicKey.isNotBlank()) add("Reality")
            if (network.isNotBlank() && network != "tcp") add(network.uppercase())
        }
        return if (tags.isEmpty()) base else "$base · ${tags.joinToString("/")}"
    }

    fun protocolBadge(): String = when (type.lowercase()) {
        "ss" -> "SS"
        "vmess" -> "VMESS"
        "vless" -> "VLESS"
        "trojan" -> "TROJAN"
        "hysteria2" -> "HY2"
        "socks5" -> "SOCKS5"
        "http" -> "HTTP"
        "raw" -> "YAML"
        else -> type.uppercase()
    }
}
