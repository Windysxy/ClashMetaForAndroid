# Clash Meta for Android（个人增强版）

基于上游 [MetaCubeX/ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid) 维护的 [Mihomo (Clash.Meta)](https://github.com/MetaCubeX/mihomo) Android 客户端分支。在保留完整内核能力的基础上，围绕日常使用体验增加了内置分流规则、节点管理、细粒度流量统计、搬瓦工 VPS 流量监控、全形态自适应桌面小组件、小米超级岛与 Android TV / 局域网实时监控看板。

---

## 相比上游主干的新增特性

### 1. 内置分流规则与路由优化
- **开箱即用的内置规则**：内置 Shadowrocket 风格默认分流规则，导入节点后自动合并生效，无需手动维护完整配置文件。
- **Android 路由优化**：针对常见移动端与电视场景优化分流规则（涵盖 Google Play Store GGC CDN、TV 流媒体及 WebRTC 直连等）。

### 2. 独立节点管理（Nodes）
- **节点与订阅集中管理**：提供独立的节点配置页，支持导入单节点 URI 与 HTTP/HTTPS 订阅链接、一键刷新订阅，并自动与内置分流规则合并。
- **快速切换节点**：支持在节点列表页直接选择并切换当前生效的代理节点。
- **协议扩展**：支持 **VLESS XHTTP** 传输协议解析与配置生成。

### 3. 精细化代理流量统计与悬浮窗
- **代理流量概览**：通知栏与首页聚焦展示实时代理速率与本次会话代理用量。
- **应用与会话统计**：支持按天 / 月 / 年查看各应用代理流量排行，并记录每次开启代理的会话历史（代理流量、直连流量及占比）。
- **域名级流量归因**：支持下钻查看单应用的域名级代理流量明细，提供主域名汇总与完整域名两种视图，并展示命中规则与出口节点。
- **实时流量悬浮窗**：提供可拖拽的悬浮窗实时展示代理速率与用量，点击直达本次会话明细。

### 4. 全形态自适应桌面小组件
- **代理流量小组件**：提供 **4×2 流量卡片**、**4×1 精简流量条** 与 **1×1 / 2×2 快捷方卡** 三种代理小组件，自动适配手机与平板尺寸，支持一键开关代理与自定义刷新间隔（1s / 2s / 3s / 5s / 10s）。
- **独立 VPS 状态小组件**：新增独立响应式「VPS 状态」小组件，基于 4 档容器能力分级（`Slim` / `Horizontal` / `Square` / `Wide`）与 Android 原生 `autoSizeTextType="uniform"` 连续字号自适应，在手机、折叠屏内外屏与平板（含 2×1 / 2×2 / 4×2）及大字体模式下均可稳定展示月流量、剩余额度与实时负载。
- **HyperOS 适配**：适配小米 HyperOS 桌面小组件规范、预览展示与应用内一键固定入口（`设置 → 应用`）。

### 5. 小米超级岛 / Android Live Updates 适配
- **常驻实时通知**：适配 Android 16+ Live Updates（`PROMOTED_ONGOING`）与小米 HyperOS 超级岛通知。
- **可切换展示内容**：支持在 `设置 → 应用 → 超级岛展示内容` 中实时切换 **仅展示图标（默认）** 或 **本次代理流量**。

### 6. Android TV 大屏适配 & 局域网实时监控看板
- **大屏界面优化**：适配 Android TV / 索尼 Bravia 等大屏设备的布局与遥控器焦点导航。
- **局域网扫码导入**：支持在电视端开启局域网导入页，手机扫码即可直接推送订阅或节点链接。
- **局域网实时流量看板**：代理运行期间在局域网提供实时监控网页（端口 `19090`），可在手机浏览器实时查看速率与各应用代理用量；Android TV 默认开启，手机/平板支持在 `设置 → 应用 → 局域网实时流量看板` 实时热开关。

### 7. 原生搬瓦工（BandwagonHost）VPS 流量监控
- **KiwiVM REST API v1 原生接入**：支持直连 `api.64clouds.com` 拉取月流量用量（自动计算流量倍率）、重置倒计时、实时 CPU/内存/磁盘负载、限速告警以及 **24h / 7d / 30d** 流量趋势折线图。
- **多机管理与安全存储**：支持多台 VPS 快速切换与局域网手机扫码填 Key；凭据仅保存在本地私有配置并已从系统云端自动备份中排除。

---

## 运行要求

- Android 5.0+（最低要求）
- Android 7.0+（推荐；超级岛 / Live Updates 推荐 Android 16+ / HyperOS 3+）
- 支持架构：`arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`

---

## 本地构建

1. **拉取子模块**

   ```bash
   git submodule update --init --recursive
   ```

2. **准备构建环境**
   - 安装 **JDK 21**、**Android SDK**、**NDK / CMake** 与 **Golang**。

3. **配置 `local.properties`**

   在项目根目录创建 `local.properties`：

   ```properties
   sdk.dir=/path/to/android-sdk
   ```

   （可选）自定义应用包名：

   ```properties
   # 自定义 applicationId，默认 com.github.metacubex.clash
   custom.application.id=com.my.compile.clash
   # 移除构建后缀，默认 alpha 构建包名为 com.github.metacubex.clash.alpha
   remove.suffix=true
   ```

4. **配置签名 `signing.properties`**（如需自定义正式签名）

   ```properties
   keystore.path=/path/to/keystore/file
   keystore.password=<key store password>
   key.alias=<key alias>
   key.password=<key password>
   ```

5. **执行构建**

   ```bash
   ./gradlew :app:assembleAlphaRelease
   ```

   如果 `app/src/main/assets` 下已存在最新 Geo 数据文件，可跳过重复下载并指定单 ABI（如 `arm64-v8a`）以加速本地增量编译：

   ```bash
   ./gradlew :app:assembleAlphaRelease -PfastAbi=arm64-v8a -x downloadGeoFiles
   ```

6. **Debug 调试与小组件矩阵回归（仅 Debug 变体）**

   `app/src/debug/` 下提供 AI-Friendly 调试路由（`DebugRouterActivity`）、状态桥接（`DebugBridgeProvider`）及 12 形态桌面小组件自动布局断言工具（`WidgetMatrixVerifier`，详见 [`debug-map.json`](debug-map.json) 与 [`AGENTS.md`](AGENTS.md)）。上述调试组件严格隔离在 `debug` 源集内，不会打入 Release 正式包。

---

## 外部自动化控制

可通过 Intent 或 URL Scheme 配合 Tasker / 快捷指令等工具自动化控制（包名以实际安装的变体为准，如 `com.github.metacubex.clash.meta` 或 `com.github.metacubex.clash.alpha`）：

- **切换代理状态**：向 `com.github.kr328.clash.ExternalControlActivity` 发送 Action `com.github.metacubex.clash.meta.action.TOGGLE_CLASH`
- **开启代理**：发送 Action `com.github.metacubex.clash.meta.action.START_CLASH`
- **关闭代理**：发送 Action `com.github.metacubex.clash.meta.action.STOP_CLASH`
- **导入订阅配置**：使用 URL Scheme
  - `clash://install-config?url=<encoded URI>`
  - `clashmeta://install-config?url=<encoded URI>`

---

## 上游项目与协议

- 上游项目：[MetaCubeX/ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid)
- 内核项目：[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)
- 开源协议：遵循原项目 [GPL-3.0](LICENSE) 许可协议。
