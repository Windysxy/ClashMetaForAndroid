//go:build linux

package config

import (
	"net/netip"
	"os"
	"path/filepath"
	"testing"

	"github.com/metacubex/mihomo/config"
	C "github.com/metacubex/mihomo/constant"
)

func setupTestGeoHome(t *testing.T) {
	t.Helper()
	// Locate app/src/main/assets relative to core/src/main/golang/native/config
	wd, err := os.Getwd()
	if err != nil {
		t.Fatalf("getwd: %v", err)
	}
	assetsDir := filepath.Clean(filepath.Join(wd, "../../../../../../app/src/main/assets"))
	if _, err := os.Stat(filepath.Join(assetsDir, "geoip.metadb")); err == nil {
		C.SetHomeDir(assetsDir)
	} else {
		t.Skipf("geoip.metadb not found in %s; skipping full mihomo parse test", assetsDir)
	}
}

func matchRule(rules []C.Rule, host string, ip string) string {
	meta := &C.Metadata{
		Host: host,
	}
	if ip != "" {
		meta.DstIP = netip.MustParseAddr(ip)
	}
	for _, r := range rules {
		if matched, adapter := r.Match(meta, C.RuleMatchHelper{}); matched {
			return adapter
		}
	}
	return ""
}

func TestBuiltinDefaultRulesParseAndMatch(t *testing.T) {
	setupTestGeoHome(t)
	ClearOverride(OverrideSlotSession)

	rawCfg, err := config.UnmarshalRawConfig(builtinDefaultRulesYAML)
	if err != nil {
		t.Fatalf("unmarshal default_rules.yaml: %v", err)
	}

	if err := process(rawCfg, t.TempDir()); err != nil {
		t.Fatalf("process default_rules.yaml: %v", err)
	}

	cfg, err := Parse(rawCfg)
	if err != nil {
		t.Fatalf("Parse default_rules.yaml: %v", err)
	}

	if len(cfg.Rules) != 551 {
		t.Fatalf("expected 551 parsed rules, got %d", len(cfg.Rules))
	}

	if _, ok := cfg.Proxies["PROXY"]; !ok {
		t.Fatalf("expected PROXY group in parsed proxies")
	}

	cases := []struct {
		name   string
		host   string
		ip     string
		expect string
	}{
		{"NetEase 126 apex", "126.com", "", "DIRECT"},
		{"NetEase 126 subdomain", "mail.126.com", "", "DIRECT"},
		{"NetEase 163", "imap.163.com", "", "DIRECT"},
		{"Domestic DoH", "dns.alidns.com", "", "DIRECT"},
		{"Private LAN IPv4", "", "192.168.1.1", "DIRECT"},
		{"Private LAN IPv6", "", "fe80::1", "DIRECT"},
		{"Apple Private Relay override", "mask.apple-relay.apple.com", "", "PROXY"},
		{"Apple TV+ override", "tv.apple.com", "", "PROXY"},
		{"Apple TV+ HLS stream override", "hls.itunes.apple.com", "", "PROXY"},
		{"Apple standard direct", "www.apple.com", "", "DIRECT"},
		{"Sony China direct", "www.sony.com.cn", "", "DIRECT"},
		{"Disney+ proxy", "www.disneyplus.com", "", "PROXY"},
		{"Prime Video proxy", "www.primevideo.com", "", "PROXY"},
		{"Apple IPv4 CIDR direct", "", "17.253.144.10", "DIRECT"},
		{"Apple IPv6 CIDR direct", "", "2620:149:a44:200::1", "DIRECT"},
		{"Microsoft Copilot override", "copilot.microsoft.com", "", "PROXY"},
		{"Microsoft Bing override", "www.bing.com", "", "PROXY"},
		{"Microsoft direct", "www.microsoft.com", "", "DIRECT"},
		{"Steam Store override", "store.steampowered.com", "", "PROXY"},
		{"Steam CDN direct", "cache.steamcontent.com", "", "DIRECT"},
		{"Baidu direct", "www.baidu.com", "", "DIRECT"},
		{"Alibaba direct", "www.taobao.com", "", "DIRECT"},
		{"Tencent direct", "wx.qq.com", "", "DIRECT"},
		{"CN TLD direct", "example.cn", "", "DIRECT"},
		{"OpenAI proxy", "api.openai.com", "", "PROXY"},
		{"ChatGPT proxy", "chatgpt.com", "", "PROXY"},
		{"Claude proxy", "claude.ai", "", "PROXY"},
		{"Google proxy", "www.google.com", "", "PROXY"},
		{"YouTube proxy", "www.youtube.com", "", "PROXY"},
		{"GitHub proxy", "github.com", "", "PROXY"},
		{"Telegram IPv4 proxy", "", "91.108.4.1", "PROXY"},
		{"Telegram IPv6 proxy", "", "2001:b28:f23d::1", "PROXY"},
		{"China IP GeoIP direct", "", "223.5.5.5", "DIRECT"},
		{"Unknown overseas fallback", "unknown-overseas-example.org", "1.1.1.1", "PROXY"},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			got := matchRule(cfg.Rules, tc.host, tc.ip)
			if got != tc.expect {
				t.Errorf("host=%q ip=%q: expected %s, got %s", tc.host, tc.ip, tc.expect, got)
			}
		})
	}
}

func TestPatchDefaultRulesOnThirdPartyProfile(t *testing.T) {
	setupTestGeoHome(t)
	defer ClearOverride(OverrideSlotSession)

	thirdPartyYAML := []byte(`
proxies:
  - name: HK-Node-1
    type: direct
  - name: US-Node-2
    type: direct

proxy-groups:
  - name: CustomSelect
    type: select
    proxies:
      - HK-Node-1
      - US-Node-2

rules:
  - DOMAIN-SUFFIX,example.com,CustomSelect
  - MATCH,CustomSelect
`)

	// Default behavior: built-in rules enabled, PROXY group auto-created
	ClearOverride(OverrideSlotSession)
	rawCfg, err := config.UnmarshalRawConfig(thirdPartyYAML)
	if err != nil {
		t.Fatalf("unmarshal: %v", err)
	}
	if err := process(rawCfg, t.TempDir()); err != nil {
		t.Fatalf("process with builtin rules: %v", err)
	}
	cfg, err := Parse(rawCfg)
	if err != nil {
		t.Fatalf("Parse with builtin rules: %v", err)
	}
	if len(cfg.Rules) != 551 {
		t.Fatalf("expected 551 builtin rules applied, got %d", len(cfg.Rules))
	}
	if _, ok := cfg.Proxies["PROXY"]; !ok {
		t.Fatalf("expected auto-created PROXY group")
	}

	// Disabled via override: original profile rules preserved
	WriteOverride(OverrideSlotSession, `{"clash-for-android":{"use-builtin-rules":false}}`)
	rawCfg2, err := config.UnmarshalRawConfig(thirdPartyYAML)
	if err != nil {
		t.Fatalf("unmarshal 2: %v", err)
	}
	if err := process(rawCfg2, t.TempDir()); err != nil {
		t.Fatalf("process with builtin rules disabled: %v", err)
	}
	cfg2, err := Parse(rawCfg2)
	if err != nil {
		t.Fatalf("Parse with builtin rules disabled: %v", err)
	}
	if len(cfg2.Rules) != 2 {
		t.Fatalf("expected original 2 rules preserved when disabled, got %d", len(cfg2.Rules))
	}
}
