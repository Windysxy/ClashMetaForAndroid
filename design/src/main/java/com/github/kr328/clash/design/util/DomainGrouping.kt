package com.github.kr328.clash.design.util

import com.github.kr328.clash.service.model.AppDomainProxyTrafficRecord

data class DomainTrafficDisplayItem(
    val displayHost: String,
    val rule: String,
    val node: String,
    val upload: Long,
    val download: Long,
    val subdomainCount: Int = 1,
) {
    val total: Long
        get() = upload + download
}

object DomainGrouping {
    private val multiPartSuffixes = setOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk",
        "com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn",
        "com.hk", "net.hk", "org.hk", "edu.hk",
        "com.tw", "net.tw", "org.tw", "edu.tw",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "com.sg", "com.au", "net.au", "org.au",
        "co.kr", "or.kr", "go.kr",
        "com.br", "co.in", "co.nz", "com.tr", "com.mx", "com.my",
        "eu.org",
    )

    private val ipv4Regex = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    fun extractRootDomain(rawHost: String): String {
        val host = rawHost.trim().lowercase().trimEnd('.')
        if (host.isEmpty() || host == "unknown" || host == "other") return host
        // Preserve IPv4 & IPv6 literals
        if (host.contains(':') || ipv4Regex.matches(host)) return host

        val parts = host.split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return host

        val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
        return if (lastTwo in multiPartSuffixes && parts.size >= 3) {
            "${parts[parts.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    fun aggregate(
        items: List<AppDomainProxyTrafficRecord>,
        groupByRoot: Boolean,
    ): List<DomainTrafficDisplayItem> {
        if (items.isEmpty()) return emptyList()
        if (!groupByRoot) {
            return items
                .map {
                    DomainTrafficDisplayItem(
                        displayHost = it.host,
                        rule = it.rule,
                        node = it.node,
                        upload = it.upload,
                        download = it.download,
                        subdomainCount = 1,
                    )
                }
                .sortedByDescending { it.total }
        }

        class MutableGroup(
            val rootHost: String,
            var topRule: String,
            var topNode: String,
            var topSubTotal: Long,
            var upload: Long,
            var download: Long,
            var count: Int,
        )

        val map = LinkedHashMap<String, MutableGroup>()
        for (item in items) {
            val root = extractRootDomain(item.host)
            val subTotal = item.total
            val existing = map[root]
            if (existing == null) {
                map[root] = MutableGroup(
                    rootHost = root,
                    topRule = item.rule,
                    topNode = item.node,
                    topSubTotal = subTotal,
                    upload = item.upload,
                    download = item.download,
                    count = 1,
                )
            } else {
                existing.upload += item.upload
                existing.download += item.download
                existing.count += 1
                if (subTotal > existing.topSubTotal) {
                    existing.topSubTotal = subTotal
                    if (item.rule.isNotBlank()) existing.topRule = item.rule
                    if (item.node.isNotBlank()) existing.topNode = item.node
                } else {
                    if (existing.topRule.isBlank() && item.rule.isNotBlank()) existing.topRule = item.rule
                    if (existing.topNode.isBlank() && item.node.isNotBlank()) existing.topNode = item.node
                }
            }
        }

        return map.values
            .map {
                DomainTrafficDisplayItem(
                    displayHost = it.rootHost,
                    rule = it.topRule,
                    node = it.topNode,
                    upload = it.upload,
                    download = it.download,
                    subdomainCount = it.count,
                )
            }
            .sortedByDescending { it.total }
    }
}
