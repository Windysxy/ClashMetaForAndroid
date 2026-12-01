package config

import (
	_ "embed"
	"encoding/json"
	"fmt"
	"sort"
	"strings"
	"sync"

	"github.com/metacubex/mihomo/config"
	"github.com/metacubex/mihomo/log"
)

//go:embed default_rules.yaml
var builtinDefaultRulesYAML []byte

var (
	builtinDefaultOnce sync.Once
	builtinDefaultCfg  *config.RawConfig
	builtinDefaultErr  error
)

type cfaBuiltinRulesOverride struct {
	ClashForAndroid struct {
		UseBuiltinRules *bool `json:"use-builtin-rules"`
	} `json:"clash-for-android"`
}

func getBuiltinDefaultConfig() (*config.RawConfig, error) {
	builtinDefaultOnce.Do(func() {
		builtinDefaultCfg, builtinDefaultErr = config.UnmarshalRawConfig(builtinDefaultRulesYAML)
	})
	return builtinDefaultCfg, builtinDefaultErr
}

func shouldUseBuiltinRules() bool {
	enabled := true

	for _, slot := range []OverrideSlot{OverrideSlotPersist, OverrideSlotSession} {
		var extra cfaBuiltinRulesOverride
		if err := json.NewDecoder(strings.NewReader(ReadOverride(slot))).Decode(&extra); err != nil {
			continue
		}
		if extra.ClashForAndroid.UseBuiltinRules != nil {
			enabled = *extra.ClashForAndroid.UseBuiltinRules
		}
	}

	return enabled
}

func hasProxyTarget(cfg *config.RawConfig, target string) bool {
	for _, p := range cfg.Proxy {
		if name, ok := p["name"].(string); ok && name == target {
			return true
		}
	}
	for _, g := range cfg.ProxyGroup {
		if name, ok := g["name"].(string); ok && name == target {
			return true
		}
	}
	return false
}

func ensureDefaultProxyGroup(cfg *config.RawConfig) {
	if hasProxyTarget(cfg, "PROXY") {
		return
	}

	proxyNames := make([]any, 0, len(cfg.Proxy))
	for _, p := range cfg.Proxy {
		if name, ok := p["name"].(string); ok && name != "" {
			proxyNames = append(proxyNames, name)
		}
	}

	providerNames := make([]any, 0, len(cfg.ProxyProvider))
	if len(cfg.ProxyProvider) > 0 {
		keys := make([]string, 0, len(cfg.ProxyProvider))
		for name := range cfg.ProxyProvider {
			keys = append(keys, name)
		}
		sort.Strings(keys)
		for _, k := range keys {
			providerNames = append(providerNames, k)
		}
	}

	proxyGroup := map[string]any{
		"name": "PROXY",
		"type": "select",
	}

	if len(proxyNames) > 0 {
		proxyGroup["proxies"] = proxyNames
	}
	if len(providerNames) > 0 {
		proxyGroup["use"] = providerNames
	}
	if len(proxyNames) == 0 && len(providerNames) == 0 {
		proxyGroup["proxies"] = []any{"DIRECT"}
	}

	cfg.ProxyGroup = append([]map[string]any{proxyGroup}, cfg.ProxyGroup...)
}

func patchDefaultRules(cfg *config.RawConfig, _ string) error {
	if !shouldUseBuiltinRules() {
		return nil
	}

	builtinCfg, err := getBuiltinDefaultConfig()
	if err != nil {
		return fmt.Errorf("load built-in default rules: %w", err)
	}

	ensureDefaultProxyGroup(cfg)

	cfg.Rule = append([]string(nil), builtinCfg.Rule...)

	if len(builtinCfg.Hosts) > 0 {
		if cfg.Hosts == nil {
			cfg.Hosts = make(map[string]any, len(builtinCfg.Hosts))
		}
		for k, v := range builtinCfg.Hosts {
			if _, exists := cfg.Hosts[k]; !exists {
				cfg.Hosts[k] = v
			}
		}
	}

	log.Infoln("Applied built-in default routing rules (%d rules)", len(cfg.Rule))

	return nil
}
