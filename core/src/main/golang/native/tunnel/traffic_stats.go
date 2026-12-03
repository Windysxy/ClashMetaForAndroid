package tunnel

import (
	"context"
	"io"
	"net"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"cfa/native/app"

	"github.com/metacubex/mihomo/adapter"
	"github.com/metacubex/mihomo/common/buf"
	N "github.com/metacubex/mihomo/common/net"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/constant/provider"
	T "github.com/metacubex/mihomo/tunnel"
)

type countedCtxKey struct{}

const maxBufferedDomainKeys = 2000

type SplitTrafficSnapshot struct {
	ProxyUpNow      int64 `json:"proxyUpNow"`
	ProxyDownNow    int64 `json:"proxyDownNow"`
	DirectUpNow     int64 `json:"directUpNow"`
	DirectDownNow   int64 `json:"directDownNow"`
	ProxyUpTotal    int64 `json:"proxyUpTotal"`
	ProxyDownTotal  int64 `json:"proxyDownTotal"`
	DirectUpTotal   int64 `json:"directUpTotal"`
	DirectDownTotal int64 `json:"directDownTotal"`
}

type UidTrafficEntry struct {
	Uid      int    `json:"uid"`
	Host     string `json:"host"`
	Rule     string `json:"rule"`
	Node     string `json:"node"`
	Upload   int64  `json:"upload"`
	Download int64  `json:"download"`
}

type uidDomainKey struct {
	uid  int
	host string
}

type uidDomainCounter struct {
	upload   int64
	download int64
	rule     string
	node     string
}

type splitTrafficManager struct {
	proxyUploadTemp    atomic.Int64
	proxyDownloadTemp  atomic.Int64
	proxyUploadBlip    atomic.Int64
	proxyDownloadBlip  atomic.Int64
	proxyUploadTotal   atomic.Int64
	proxyDownloadTotal atomic.Int64

	directUploadTemp    atomic.Int64
	directDownloadTemp  atomic.Int64
	directUploadBlip    atomic.Int64
	directDownloadBlip  atomic.Int64
	directUploadTotal   atomic.Int64
	directDownloadTotal atomic.Int64

	uidMu    sync.Mutex
	uidDelta map[uidDomainKey]*uidDomainCounter
}

var defaultSplitTraffic = newSplitTrafficManager()

func newSplitTrafficManager() *splitTrafficManager {
	m := &splitTrafficManager{
		uidDelta: make(map[uidDomainKey]*uidDomainCounter),
	}
	go m.handle()
	return m
}

func (m *splitTrafficManager) handle() {
	ticker := time.NewTicker(time.Second)
	for range ticker.C {
		m.proxyUploadBlip.Store(m.proxyUploadTemp.Swap(0))
		m.proxyDownloadBlip.Store(m.proxyDownloadTemp.Swap(0))
		m.directUploadBlip.Store(m.directUploadTemp.Swap(0))
		m.directDownloadBlip.Store(m.directDownloadTemp.Swap(0))
	}
}

func (m *splitTrafficManager) reset() {
	m.proxyUploadTemp.Store(0)
	m.proxyDownloadTemp.Store(0)
	m.proxyUploadBlip.Store(0)
	m.proxyDownloadBlip.Store(0)
	m.proxyUploadTotal.Store(0)
	m.proxyDownloadTotal.Store(0)

	m.directUploadTemp.Store(0)
	m.directDownloadTemp.Store(0)
	m.directUploadBlip.Store(0)
	m.directDownloadBlip.Store(0)
	m.directUploadTotal.Store(0)
	m.directDownloadTotal.Store(0)

	m.uidMu.Lock()
	m.uidDelta = make(map[uidDomainKey]*uidDomainCounter)
	m.uidMu.Unlock()
}

func (m *splitTrafficManager) pushDirectUpload(n int64) {
	if n <= 0 {
		return
	}
	m.directUploadTemp.Add(n)
	m.directUploadTotal.Add(n)
}

func (m *splitTrafficManager) pushDirectDownload(n int64) {
	if n <= 0 {
		return
	}
	m.directDownloadTemp.Add(n)
	m.directDownloadTotal.Add(n)
}

func (m *splitTrafficManager) getOrCreateCounterLocked(uid int, host, rule, node string) *uidDomainCounter {
	if host == "" {
		host = "unknown"
	}
	key := uidDomainKey{uid: uid, host: host}
	c, ok := m.uidDelta[key]
	if !ok {
		if len(m.uidDelta) >= maxBufferedDomainKeys {
			key = uidDomainKey{uid: uid, host: "other"}
			c, ok = m.uidDelta[key]
		}
		if !ok {
			c = &uidDomainCounter{
				rule: rule,
				node: node,
			}
			m.uidDelta[key] = c
			return c
		}
	}
	if rule != "" {
		c.rule = rule
	}
	if node != "" {
		c.node = node
	}
	return c
}

func (m *splitTrafficManager) pushProxyUpload(uid int, host, rule, node string, n int64) {
	if n <= 0 {
		return
	}
	m.proxyUploadTemp.Add(n)
	m.proxyUploadTotal.Add(n)

	m.uidMu.Lock()
	c := m.getOrCreateCounterLocked(uid, host, rule, node)
	c.upload += n
	m.uidMu.Unlock()
}

func (m *splitTrafficManager) pushProxyDownload(uid int, host, rule, node string, n int64) {
	if n <= 0 {
		return
	}
	m.proxyDownloadTemp.Add(n)
	m.proxyDownloadTotal.Add(n)

	m.uidMu.Lock()
	c := m.getOrCreateCounterLocked(uid, host, rule, node)
	c.download += n
	m.uidMu.Unlock()
}

func ResetSplitStatistic() {
	defaultSplitTraffic.reset()
}

func ProxyNow() (up, down int64) {
	return defaultSplitTraffic.proxyUploadBlip.Load(), defaultSplitTraffic.proxyDownloadBlip.Load()
}

func ProxyTotal() (up, down int64) {
	return defaultSplitTraffic.proxyUploadTotal.Load(), defaultSplitTraffic.proxyDownloadTotal.Load()
}

func SnapshotSplitTraffic() SplitTrafficSnapshot {
	return SplitTrafficSnapshot{
		ProxyUpNow:      defaultSplitTraffic.proxyUploadBlip.Load(),
		ProxyDownNow:    defaultSplitTraffic.proxyDownloadBlip.Load(),
		DirectUpNow:     defaultSplitTraffic.directUploadBlip.Load(),
		DirectDownNow:   defaultSplitTraffic.directDownloadBlip.Load(),
		ProxyUpTotal:    defaultSplitTraffic.proxyUploadTotal.Load(),
		ProxyDownTotal:  defaultSplitTraffic.proxyDownloadTotal.Load(),
		DirectUpTotal:   defaultSplitTraffic.directUploadTotal.Load(),
		DirectDownTotal: defaultSplitTraffic.directDownloadTotal.Load(),
	}
}

func DrainUidProxyTraffic() []UidTrafficEntry {
	defaultSplitTraffic.uidMu.Lock()
	old := defaultSplitTraffic.uidDelta
	defaultSplitTraffic.uidDelta = make(map[uidDomainKey]*uidDomainCounter)
	defaultSplitTraffic.uidMu.Unlock()

	if len(old) == 0 {
		return []UidTrafficEntry{}
	}

	entries := make([]UidTrafficEntry, 0, len(old))
	for key, c := range old {
		if c.upload > 0 || c.download > 0 {
			entries = append(entries, UidTrafficEntry{
				Uid:      key.uid,
				Host:     key.host,
				Rule:     c.rule,
				Node:     c.node,
				Upload:   c.upload,
				Download: c.download,
			})
		}
	}
	return entries
}

func shouldTrackMetadata(metadata *C.Metadata) bool {
	if metadata == nil {
		return false
	}
	if metadata.Type == C.INNER {
		return false
	}
	return metadata.SrcIP.IsValid()
}

func resolveProxyUid(metadata *C.Metadata) int {
	if metadata == nil {
		return -1
	}
	if metadata.RawSrcAddr != nil && metadata.RawDstAddr != nil {
		return app.QuerySocketUid(metadata.RawSrcAddr, metadata.RawDstAddr)
	}
	return -1
}

func resolveProxyHost(metadata *C.Metadata) string {
	if metadata == nil {
		return "unknown"
	}
	host := strings.TrimSpace(metadata.RuleHost())
	if host == "" {
		host = strings.TrimSpace(metadata.Host)
	}
	if host != "" {
		host = strings.ToLower(strings.TrimSuffix(host, "."))
		if host != "" {
			return host
		}
	}
	if metadata.DstIP.IsValid() {
		return metadata.DstIP.Unmap().String()
	}
	return "unknown"
}

func resolveProxyRule(metadata *C.Metadata) string {
	if metadata == nil {
		return ""
	}
	switch T.Mode() {
	case T.Global:
		return "GLOBAL"
	case T.Direct:
		return "DIRECT"
	}
	rules := T.Rules()
	proxies := T.Proxies()
	helper := C.RuleMatchHelper{}
	for _, r := range rules {
		if r == nil {
			continue
		}
		matched, ada := r.Match(metadata, helper)
		if !matched {
			continue
		}
		if p, ok := proxies[ada]; ok && p != nil {
			t := p.Type()
			if t == C.Pass || t == C.PassRule {
				continue
			}
		}
		rt := r.RuleType().String()
		payload := strings.TrimSpace(r.Payload())
		if payload != "" {
			return rt + "," + payload
		}
		return rt
	}
	return "Match"
}

func isLeafTrackableAdapter(t C.AdapterType) (trackable bool, isDirect bool) {
	switch t {
	case C.Direct:
		return true, true
	case C.Reject, C.RejectDrop, C.Compatible, C.Pass, C.PassRule, C.Rematch, C.Dns,
		C.Relay, C.Selector, C.Fallback, C.URLTest, C.LoadBalance:
		return false, false
	default:
		return true, false
	}
}

func wrapProxyInstance(p C.Proxy) {
	ap, ok := p.(*adapter.Proxy)
	if !ok || ap == nil || ap.ProxyAdapter == nil {
		return
	}
	if _, already := ap.ProxyAdapter.(*trafficCountingAdapter); already {
		return
	}
	trackable, isDirect := isLeafTrackableAdapter(ap.ProxyAdapter.Type())
	if !trackable {
		return
	}
	ap.ProxyAdapter = &trafficCountingAdapter{
		ProxyAdapter: ap.ProxyAdapter,
		isDirect:     isDirect,
	}
}

// InstrumentProxies wraps all leaf outbound proxies in-place to split direct vs proxy traffic
// and attribute proxied traffic to Android UIDs without modifying the mihomo core submodule.
func InstrumentProxies(proxies map[string]C.Proxy, providers map[string]provider.ProxyProvider) {
	for _, p := range proxies {
		wrapProxyInstance(p)
	}
	for _, prov := range providers {
		if prov == nil {
			continue
		}
		for _, p := range prov.Proxies() {
			wrapProxyInstance(p)
		}
	}
}

type trafficCountingAdapter struct {
	C.ProxyAdapter
	isDirect bool
}

func (a *trafficCountingAdapter) DialContext(ctx context.Context, metadata *C.Metadata) (C.Conn, error) {
	if ctx.Value(countedCtxKey{}) != nil || !shouldTrackMetadata(metadata) {
		return a.ProxyAdapter.DialContext(ctx, metadata)
	}

	nextCtx := context.WithValue(ctx, countedCtxKey{}, true)
	conn, err := a.ProxyAdapter.DialContext(nextCtx, metadata)
	if err != nil {
		return nil, err
	}

	uid := -1
	var host, rule, node string
	if !a.isDirect {
		uid = resolveProxyUid(metadata)
		host = resolveProxyHost(metadata)
		rule = resolveProxyRule(metadata)
		node = strings.TrimSpace(a.ProxyAdapter.Name())
	}

	return &trafficCountingConn{
		Conn:     conn,
		isDirect: a.isDirect,
		uid:      uid,
		host:     host,
		rule:     rule,
		node:     node,
	}, nil
}

func (a *trafficCountingAdapter) ListenPacketContext(ctx context.Context, metadata *C.Metadata) (C.PacketConn, error) {
	if ctx.Value(countedCtxKey{}) != nil || !shouldTrackMetadata(metadata) {
		return a.ProxyAdapter.ListenPacketContext(ctx, metadata)
	}

	nextCtx := context.WithValue(ctx, countedCtxKey{}, true)
	pc, err := a.ProxyAdapter.ListenPacketContext(nextCtx, metadata)
	if err != nil {
		return nil, err
	}

	uid := -1
	var host, rule, node string
	if !a.isDirect {
		uid = resolveProxyUid(metadata)
		host = resolveProxyHost(metadata)
		rule = resolveProxyRule(metadata)
		node = strings.TrimSpace(a.ProxyAdapter.Name())
	}

	return &trafficCountingPacketConn{
		PacketConn: pc,
		isDirect:   a.isDirect,
		uid:        uid,
		host:       host,
		rule:       rule,
		node:       node,
	}, nil
}

type trafficCountingConn struct {
	C.Conn
	isDirect bool
	uid      int
	host     string
	rule     string
	node     string
}

func (c *trafficCountingConn) recordDownload(n int64) {
	if n <= 0 {
		return
	}
	if c.isDirect {
		defaultSplitTraffic.pushDirectDownload(n)
	} else {
		defaultSplitTraffic.pushProxyDownload(c.uid, c.host, c.rule, c.node, n)
	}
}

func (c *trafficCountingConn) recordUpload(n int64) {
	if n <= 0 {
		return
	}
	if c.isDirect {
		defaultSplitTraffic.pushDirectUpload(n)
	} else {
		defaultSplitTraffic.pushProxyUpload(c.uid, c.host, c.rule, c.node, n)
	}
}

func (c *trafficCountingConn) Read(b []byte) (int, error) {
	n, err := c.Conn.Read(b)
	c.recordDownload(int64(n))
	return n, err
}

func (c *trafficCountingConn) ReadBuffer(buffer *buf.Buffer) error {
	err := c.Conn.ReadBuffer(buffer)
	c.recordDownload(int64(buffer.Len()))
	return err
}

func (c *trafficCountingConn) UnwrapReader() (io.Reader, []N.CountFunc) {
	return c.Conn, []N.CountFunc{func(n int64) {
		c.recordDownload(n)
	}}
}

func (c *trafficCountingConn) Write(b []byte) (int, error) {
	n, err := c.Conn.Write(b)
	c.recordUpload(int64(n))
	return n, err
}

func (c *trafficCountingConn) WriteBuffer(buffer *buf.Buffer) error {
	n := int64(buffer.Len())
	err := c.Conn.WriteBuffer(buffer)
	c.recordUpload(n)
	return err
}

func (c *trafficCountingConn) UnwrapWriter() (io.Writer, []N.CountFunc) {
	return c.Conn, []N.CountFunc{func(n int64) {
		c.recordUpload(n)
	}}
}

func (c *trafficCountingConn) Upstream() any {
	return c.Conn
}

type trafficCountingPacketConn struct {
	C.PacketConn
	isDirect bool
	uid      int
	host     string
	rule     string
	node     string
}

func (pc *trafficCountingPacketConn) recordDownload(n int64) {
	if n <= 0 {
		return
	}
	if pc.isDirect {
		defaultSplitTraffic.pushDirectDownload(n)
	} else {
		defaultSplitTraffic.pushProxyDownload(pc.uid, pc.host, pc.rule, pc.node, n)
	}
}

func (pc *trafficCountingPacketConn) recordUpload(n int64) {
	if n <= 0 {
		return
	}
	if pc.isDirect {
		defaultSplitTraffic.pushDirectUpload(n)
	} else {
		defaultSplitTraffic.pushProxyUpload(pc.uid, pc.host, pc.rule, pc.node, n)
	}
}

func (pc *trafficCountingPacketConn) ReadFrom(b []byte) (int, net.Addr, error) {
	n, addr, err := pc.PacketConn.ReadFrom(b)
	pc.recordDownload(int64(n))
	return n, addr, err
}

func (pc *trafficCountingPacketConn) WaitReadFrom() (data []byte, put func(), addr net.Addr, err error) {
	data, put, addr, err = pc.PacketConn.WaitReadFrom()
	pc.recordDownload(int64(len(data)))
	return
}

func (pc *trafficCountingPacketConn) WriteTo(b []byte, addr net.Addr) (int, error) {
	n, err := pc.PacketConn.WriteTo(b, addr)
	pc.recordUpload(int64(n))
	return n, err
}

func (pc *trafficCountingPacketConn) Upstream() any {
	return pc.PacketConn
}
