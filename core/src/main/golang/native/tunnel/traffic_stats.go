package tunnel

import (
	"context"
	"io"
	"net"
	"sync"
	"sync/atomic"
	"time"

	"cfa/native/app"

	"github.com/metacubex/mihomo/adapter"
	"github.com/metacubex/mihomo/common/buf"
	N "github.com/metacubex/mihomo/common/net"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/constant/provider"
)

type countedCtxKey struct{}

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
	Uid      int   `json:"uid"`
	Upload   int64 `json:"upload"`
	Download int64 `json:"download"`
}

type uidCounter struct {
	upload   int64
	download int64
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
	uidDelta map[int]*uidCounter
}

var defaultSplitTraffic = newSplitTrafficManager()

func newSplitTrafficManager() *splitTrafficManager {
	m := &splitTrafficManager{
		uidDelta: make(map[int]*uidCounter),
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
	m.uidDelta = make(map[int]*uidCounter)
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

func (m *splitTrafficManager) pushProxyUpload(uid int, n int64) {
	if n <= 0 {
		return
	}
	m.proxyUploadTemp.Add(n)
	m.proxyUploadTotal.Add(n)

	m.uidMu.Lock()
	c, ok := m.uidDelta[uid]
	if !ok {
		c = &uidCounter{}
		m.uidDelta[uid] = c
	}
	c.upload += n
	m.uidMu.Unlock()
}

func (m *splitTrafficManager) pushProxyDownload(uid int, n int64) {
	if n <= 0 {
		return
	}
	m.proxyDownloadTemp.Add(n)
	m.proxyDownloadTotal.Add(n)

	m.uidMu.Lock()
	c, ok := m.uidDelta[uid]
	if !ok {
		c = &uidCounter{}
		m.uidDelta[uid] = c
	}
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
	defaultSplitTraffic.uidDelta = make(map[int]*uidCounter)
	defaultSplitTraffic.uidMu.Unlock()

	if len(old) == 0 {
		return []UidTrafficEntry{}
	}

	entries := make([]UidTrafficEntry, 0, len(old))
	for uid, c := range old {
		if c.upload > 0 || c.download > 0 {
			entries = append(entries, UidTrafficEntry{
				Uid:      uid,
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
	if !a.isDirect {
		uid = resolveProxyUid(metadata)
	}

	return &trafficCountingConn{
		Conn:     conn,
		isDirect: a.isDirect,
		uid:      uid,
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
	if !a.isDirect {
		uid = resolveProxyUid(metadata)
	}

	return &trafficCountingPacketConn{
		PacketConn: pc,
		isDirect:   a.isDirect,
		uid:        uid,
	}, nil
}

type trafficCountingConn struct {
	C.Conn
	isDirect bool
	uid      int
}

func (c *trafficCountingConn) recordDownload(n int64) {
	if n <= 0 {
		return
	}
	if c.isDirect {
		defaultSplitTraffic.pushDirectDownload(n)
	} else {
		defaultSplitTraffic.pushProxyDownload(c.uid, n)
	}
}

func (c *trafficCountingConn) recordUpload(n int64) {
	if n <= 0 {
		return
	}
	if c.isDirect {
		defaultSplitTraffic.pushDirectUpload(n)
	} else {
		defaultSplitTraffic.pushProxyUpload(c.uid, n)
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
}

func (pc *trafficCountingPacketConn) recordDownload(n int64) {
	if n <= 0 {
		return
	}
	if pc.isDirect {
		defaultSplitTraffic.pushDirectDownload(n)
	} else {
		defaultSplitTraffic.pushProxyDownload(pc.uid, n)
	}
}

func (pc *trafficCountingPacketConn) recordUpload(n int64) {
	if n <= 0 {
		return
	}
	if pc.isDirect {
		defaultSplitTraffic.pushDirectUpload(n)
	} else {
		defaultSplitTraffic.pushProxyUpload(pc.uid, n)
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
