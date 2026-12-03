# Clash Meta for Android（个人增强版）

基于 [MetaCubeX/ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid) 的 [Mihomo (Clash.Meta)](https://github.com/MetaCubeX/mihomo) Android 图形化客户端个人迭代分支。在保留完整内核能力的基础上，重点增强了开箱即用的分流规则、节点管理、细粒度流量统计、多尺寸桌面小组件、小米超级岛通知与 Android TV 适配。

---

## 新增与增强特性

### 1. 内置分流规则与路由优化
- **内置优化分流规则**：默认内置 Shadowrocket 风格分流规则，导入节点后即可自动合并使用，开箱即用。
- **专项路由修复**：优化 Android 常见场景规则，修复 Google Play Store（GGC CDN）下载问题，内置 TV 流媒体分流规则，并针对 WebRTC STUN/TURN 等直连场景进行优化。

### 2. 独立节点管理（Nodes）
- **集中式节点配置页**：支持导入单节点 URI 与 HTTP/HTTPS 订阅链接，支持一键刷新订阅，自动与内置默认分流规则合并生成生效配置。
- **直接切换节点**：可在节点列表页直接选择并切换当前生效的代理节点。
- **协议扩展**：支持 **VLESS XHTTP** 传输协议解析与 YAML 配置生成。

### 3. 精细化流量统计与归因
- **代理流量优先展示**：通知栏、首页与小组件优先展示代理实时速率与本次代理总量；全局流量单位统一为 `KB` / `MB` / `GB` / `TB`（保留 1 位小数）。
- **多维度应用与会话统计**：支持按天 / 月 / 年查看各应用代理流量排行，并记录每次开启代理的历史会话（代理流量、直连流量及占比）。
- **单应用域名级流量归因**：点击任意应用或会话记录中的单应用，可下钻查看域名级代理流量明细，支持按主域名汇总 / 完整域名切换，展示命中的分流规则与出口节点，并支持点击复制域名。
- **实时流量悬浮窗**：提供可拖拽的悬浮流量窗口，实时显示代理速率与用量，点击直达本次会话流量详情。

### 4. 多尺寸自适应桌面小组件
- **三种规格全覆盖**：提供 **4×2 流量卡片**、**4×1 精简流量条** 与 **1×1 / 2×2 快捷方卡**，自动适配手机与平板多尺寸布局，支持在应用设置中自定义刷新间隔（1s / 2s / 3s / 5s / 10s）。
- **深度适配小米 HyperOS**：补充 MIWidget 元数据、曝光刷新与预览布局，运行态所有小组件统一展示红色「关闭」操作按钮。
- **后台直启与顺畅返回**：支持在 App 未打开时直接通过桌面小组件一键开启/关闭代理；运行中点击小组件流量区直达本次会话详情，点击返回自动回到主界面。

### 5. 小米超级岛 / Android Live Updates 适配
- **常驻实时更新**：适配 Android 16+ Live Updates（`PROMOTED_ONGOING`）与小米 HyperOS 超级岛焦点通知。
- **两种展示模式实时切换**（入口：`设置 → 应用 → 超级岛展示内容`）：
  - **仅展示图标（默认）**：状态栏胶囊仅显示简洁图标，避免显示过长配置标题；下拉通知栏仍可查看完整流量详情。
  - **本次代理流量**：胶囊显示图标与本次会话代理流量（如 `14.7 MB`）。

### 6. Android TV / 索尼 Bravia 适配
- **大屏交互优化**：针对 Android TV 与遥控器焦点导航优化界面展示。
- **局域网扫码传订阅**：支持在电视端开启局域网导入页，手机扫描二维码即可直接向电视推送订阅链接或节点链接。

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

   如果 `app/src/main/assets` 下已存在最新 Geo 数据文件，可跳过重复下载加速本地增量编译：

   ```bash
   ./gradlew :app:assembleAlphaRelease -x downloadGeoFiles
   ```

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

## 上游项目与同步

- 上游项目：[MetaCubeX/ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid)
- 内核项目：[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)
- 开源协议：遵循原项目 [GPL-3.0](LICENSE) 许可协议。
