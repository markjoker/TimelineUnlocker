# Timeline Unlocker（LSPosed 模块）

**中文** | [English](README.en.md)

一个 LSPosed（Xposed）模块。它在 Google Play 服务和 Google 地图里伪装运营商国家/地区信息，让 SIM 卡注册在受限地区的设备也能开启 GMS 位置记录 / 时间轴。

本仓库 fork 自 [SherlockChiang/ReLocationReportEnabler](https://github.com/SherlockChiang/ReLocationReportEnabler)，在原版基础上新增了一个可选功能：**强制显示 Google 地图里的「您的时间轴」入口**，详见[本 fork 的修改](#本-fork-的修改)。

## 联系作者

有问题或建议，欢迎通过 Telegram 联系我：[@Jax65535](https://t.me/Jax65535)。模块设置页底部的「关于」里也有入口。

## 免责声明

在 Google Play 服务里伪装运营商信息，很可能违反 Google 服务条款，账号可能因此有风险。本模块仅供个人学习使用，**不提供任何担保**，风险自负。

## 本 fork 的修改

### 新增：强制显示地图时间轴入口（可选，默认关闭）

**解决的问题**：在部分设备上（例如国行 ROM 的小米手机），Google Play 服务已经在本机正常记录时间轴，Google 账号里时间轴也是「已开启」，但 Google 地图的头像菜单里就是没有「您的时间轴」。在地图设置里点「时间轴」，也会直接跳回地图首页。

**原因**：地图是否显示这个入口，取决于服务器下发的 `ClientParameters` 配置里的一个布尔开关。在中国大陆定位环境下，服务器可能不下发这个开关，地图就把入口隐藏了。

**做法**：模块设置页新增开关 **强制显示地图时间轴入口**。
- **默认关闭**。关闭时不安装任何 hook，模块行为和原版完全一样。
- 打开后，只在 Google 地图主进程里 hook 读取该配置对象的方法，在返回时把开关设为 `true`。
- 只改变地图界面。不改定位、不改记录、不改账号设置。如果本机时间轴本身是关闭的，打开这个开关也不会让 GMS 开始记录。

**使用方法**：
1. 在 LSPosed / Vector 里打开 Timeline Unlocker 的**模块设置**（模块列表里的设置图标或菜单项）。模块没有桌面图标。
2. 打开 **强制显示地图时间轴入口**。
3. 强行停止 Google 地图，再重新打开。设置只在地图启动时读取一次。
4. 点地图右上角头像，菜单里应该出现「您的时间轴」。

**适配说明**：开关和相关方法在地图里都是混淆名，每次地图更新几乎都会变（实测 25.44→26.48 配置类名 `ccwd`→`cfrl`→`cgcg`→`cgdd` 每版都不同）。模块用三层回退找签名，任一层命中即用：

1. **手动输入 / 导入**：设置页的「时间轴入口签名」框里粘贴的内容（见下）。
2. **内置表**：`xposed/src/main/resources/timeline_signatures.json`，随模块打包，支持的版本见下表。格式和设置页的 JSON 签名相同，每个版本一项。
3. 都没有匹配时日志输出 `force timeline entry: no matching signature`，不做任何 hook。

**内置支持的 Google 地图版本**：

<!-- signatures:start -->
<!-- 由 scripts/signatures_doc.py 根据 timeline_signatures.json 生成，请勿手改 -->

| Google 地图版本 | 签名（可直接粘贴到设置页） |
| :--- | :--- |
| 26.49.00.1032234246 | `cgfs\|J\|azbx.L,ncr.c` |
| 26.48.00.1027729593 | `cgdd\|J\|ayzf.L,nci.c` |
| 26.47.00.1022347503 | `cgcg\|J\|aywq.L,nbs.c` |
| 26.44.06.1006895251 | `cfrl\|J\|aylq.L,ngl.b` |
| 25.44.10.824313610 | `ccwd\|J\|axmz.getEnableFeatureParameters,mhm.b` |
<!-- signatures:end -->

表中是实测提取过的**完整版本号**。匹配时只看混淆名是否存在、类型是否对得上，不看版本号，所以：

- 不在表中的版本（包括同一主版本的其他小版本）也可能碰巧可用，但不保证。
- 地图点头像后没有「您的时间轴」，且 LSPosed 日志里出现 `force timeline entry: no matching signature`，说明当前版本不在表里，按下一节用脚本提取签名即可。
- 每个 Release 的发布说明里也会列出该版本内置的地图版本。

地图更新后内置表失效时，**不用等我发新版**，你自己用脚本提取签名、填进设置页即可（见下一节）。

### 用脚本提取新版地图的签名

`scripts/extract-signature.sh` 从地图安装包里**自动**算出签名，不依赖网络。它按不随混淆改变的 **proto 字段号 136** 定位配置类、布尔字段和 getter。指纹是：136 号字段是 BOOL，且相邻的 130/131/138/139 号字段也都是 BOOL；Java 字段名 = 类的 `dynamicMethod` 里 `objects[hasbits + 字段序号]`。

需要电脑上装 Android SDK 的 `build-tools`（提供 `dexdump`、`aapt2`）。

```bash
# base.apk 或 APKMirror 下载的 .apkm 都行
./scripts/extract-signature.sh ~/Downloads/com.google.android.apps.maps_xxx.apkm
```

输出形如：

```
cgcg|J|aywq.L,nbs.c
[{"maps":"26.47.00","config":"cgcg","field":"J","getters":["aywq.L","nbs.c"]}]
```

把其中**任意一行**复制，粘到模块设置页的「时间轴入口签名」框，保存，强行停止地图即可。紧凑行格式是 `配置类|字段|getter类1.方法1,getter类2.方法2`，JSON 格式方便同时存多个版本。两种都能直接粘。

想把新版本**固化进内置表**（自己重新打包或给仓库提交）时，加 `--write`：

```bash
./scripts/extract-signature.sh --write ~/Downloads/com.google.android.apps.maps_xxx.apkm
./gradlew :xposed:testDebugUnitTest :xposed:assembleRelease
```

`--write` 把结果追加到 `timeline_signatures.json`：签名已存在时不改动，同一地图版本已有不同签名时替换。写入后会自动刷新本文和英文 README 里的「内置支持的 Google 地图版本」表。要写到别的文件，用 `--table 路径`（这时不刷新 README）。手动改了 JSON 的话，运行 `python3 scripts/signatures_doc.py sync` 刷新版本表；单元测试 `SignatureDocsTest` 会检查两者是否一致。安装包可以放在仓库的 `maps_apks/` 目录，这个目录已在 `.gitignore` 里，不会被提交。

> 地图安装包从哪来：手机上用 `adb shell pm path com.google.android.apps.maps` 查路径，`adb pull` 拉出来（只读，不动手机）；或从 APKMirror 下对应版本。若脚本报「没找到配置类」，说明地图结构变化较大，需要人工分析，把 `base.apk` 发给维护者即可。

手动输入是最后兜底：即使脚本、内置表都失效，只要有人（你或社区）在某个版本上找出了签名，填进框里就能用，无需重装或等待发版。

不确定要不要填？直接打开设置页看「时间轴入口签名」下的状态。设置页会加载手机上已安装的地图，用和 hook 相同的逻辑检查签名：内置签名已匹配时显示「无需填写」并收起输入框；都不匹配时提示需要提取新签名。输入签名时，输入框下方也会实时显示它能否匹配当前地图。

**新增的文件**：

| 文件 | 作用 |
| :--- | :--- |
| `TimelineEntryTarget.java` | 加载内置签名表和匹配逻辑，不依赖 Xposed API，可单元测试 |
| `resources/timeline_signatures.json` | 内置签名表，每个地图版本一项 |
| `TimelineEntryHook.java` | 读取设置，开关打开时才安装 hook；按手动签名→内置表回退 |
| `SignatureTable.java` | 解析用户粘贴的签名（紧凑行或 JSON），无第三方依赖 |
| `SettingsActivity.java`、`ModuleSettings.java` | 模块设置页（开关 + 签名输入框）和共用配置键名 |
| `res/layout/activity_settings.xml`、`res/values-zh-rCN/strings.xml` | 设置页布局和中文文案 |
| `TimelineEntryTargetTest.java`、`SignatureTableTest.java` | 签名匹配与解析的单元测试 |
| `SignatureDocsTest.java` | 检查 README 版本表与内置签名表一致 |
| `scripts/extract-signature.sh`、`scripts/extract_signature.py` | 从地图安装包自动提取签名的脚本 |
| `scripts/signatures_doc.py` | 从内置签名表生成 README 版本表和 Release 说明 |

模块使用 [libxposed](https://github.com/libxposed/api) 现代 API（API 101）：入口、作用域和 API 版本声明在 `xposed/src/main/resources/META-INF/xposed/`。设置保存在框架的 Remote Preferences 里，设置页通过 `libxposed/service` 写入，hook 进程只读。设置页用 `de.robv.android.xposed.category.MODULE_SETTINGS` 注册，由框架打开，不在桌面显示图标。

> 从旧版（Legacy API、`XSharedPreferences`）升级后，原来的设置不会自动迁移，需要在设置页重新打开开关、重新填签名。

### 发布签名

本 fork 的 Release 安装包用的签名和原版不同。**装过原版 Timeline Unlocker 的，需要先卸载原版，再安装本 fork 的版本。**

## 作用范围

模块只在以下三个应用里加载：

- `com.google.android.gms`（Google Play 服务）
- `com.google.android.gsf`（Google 服务框架）
- `com.google.android.apps.maps`（Google 地图）

在这些进程里，以下接口返回伪造值：

- `TelephonyManager.getSimCountryIso{,ForPhone}` &rarr; `us`
- `TelephonyManager.getNetworkCountryIso{,ForPhone}` &rarr; `us`
- `TelephonyManager.getSimOperator{,Numeric,ForPhone}` &rarr; `310030`
- `TelephonyManager.getNetworkOperator{,Numeric,ForPhone}` &rarr; `310030`
- `SubscriptionInfo.getCountryIso()` &rarr; `US`（按该方法的系统约定返回大写）
- `SubscriptionInfo.getMcc{,String}()` &rarr; `310`
- `SubscriptionInfo.getMnc{,String}()` &rarr; `30` / `030`
- `SystemProperties.get(...)` 中的 `gsm.(sim.)?operator.(numeric|iso-country)`

其他系统属性原样返回。

三个应用的所有进程都会注入（包括 `com.google.android.gms.unstable` 这类 GMS 子进程），但 hook 本身只改上面列出的运营商相关读取。可选的时间轴入口开关只在地图主进程生效。

## 安装

1. 从 [Releases](../../releases) 下载 `TimelineUnlocker-<版本号>-release.apk`，用 `adb install` 或任意安装器安装。
2. 在 LSPosed / Vector 里启用 **Timeline Unlocker**。框架需要支持 libxposed API 101（例如 LSPosed v2.x）；不支持时模块不会出现在列表里或无法启用。
3. 确认作用域包含上面三个 Google 应用。
4. 强行停止 Google Play 服务、Google 地图和 Google 服务框架（或者直接重启）。打开地图 &rarr; 时间轴。
5. 如果时间轴已经在记录、但地图里找不到入口，按[本 fork 的修改](#本-fork-的修改)打开强制入口开关。

## 构建

```bash
./gradlew :xposed:assembleDebug
# 产物：xposed/build/outputs/apk/debug/TimelineUnlocker-<版本号>-debug.apk
# 本地构建（不是从标签构建）时版本号为 v1
```

Release 构建不会使用 Android 调试签名。要产出签名的 Release 安装包，需要配置以下四个环境变量：

```text
RELEASE_STORE_FILE
RELEASE_STORE_PASSWORD
RELEASE_KEY_ALIAS
RELEASE_KEY_PASSWORD
```

没有这些变量时，`assembleRelease` 产出的是未签名的安装包，只能用来验证构建。签名文件和密码不要提交进仓库。

推送 `v*` 标签会触发 GitHub 自动发布。先在仓库里配置这 5 个 Secrets：`RELEASE_KEYSTORE_BASE64`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`、`RELEASE_APK_CERT_SHA256`。缺任何一个，发布流程都会在构建前停止。

在 Windows 上，可以用下面的脚本生成新的签名文件，并交互式配置这 5 个 Secrets：

```powershell
.\scripts\setup-release-signing.ps1
```

脚本需要 `keytool`、已登录的 `gh` 命令行，以及指向 GitHub 的远程仓库 `origin`。它默认在用户目录下生成 PKCS12 格式的签名文件，不会把密码写进仓库。

在 macOS / Linux 上可以手动操作：

```bash
keytool -genkeypair -v -storetype PKCS12 \
  -keystore ~/timeline-unlocker-release.p12 \
  -alias release -keyalg RSA -keysize 4096 -validity 10000
base64 -i ~/timeline-unlocker-release.p12 | pbcopy   # RELEASE_KEYSTORE_BASE64
keytool -list -v -keystore ~/timeline-unlocker-release.p12 -alias release | grep SHA256
```

`RELEASE_APK_CERT_SHA256` 只填指纹本身（如 `6B:6D:...`），不要带 `SHA256: ` 前缀。PKCS12 格式的 `RELEASE_KEY_PASSWORD` 和 `RELEASE_STORE_PASSWORD` 相同。

## GCJ-02 坐标纠偏

在地图进程里把国家伪装成 `us` 后，地图不再做内置的 WGS-84 &rarr; GCJ-02 转换，蓝色定位点会和国内地图底图偏开几百米。

为此，模块在地图进程里额外 hook `Location.getLatitude()` / `Location.getLongitude()`。坐标落在中国大陆 GCJ-02 覆盖范围内时，套用公开的 WGS-84 &rarr; GCJ-02 转换公式。香港、澳门、台湾不需要这个纠偏，所以排除在外。这样定位点能和 GCJ-02 底图对齐，也不会在这些地区引入偏移。

### 地区边界数据

模块用简化过的 OpenStreetMap 行政边界多边形来排除香港、澳门和台湾，而不是用粗略的 GCJ-02 矩形范围。生成好的边界源码已经提交进仓库，构建时不需要联网。这是一个明确、可维护的排除策略，并不代表 Google 地图内部的底图覆盖范围严格按行政边界划分。

边界数据来源、ODbL 署名和固定的 OpenStreetMap relation ID 见 [`NOTICE`](NOTICE)。要更新生成的数据，需要 Node.js 18 或更高版本：

```bash
node scripts/generate-region-boundaries.mjs
git diff -- xposed/src/main/java/io/github/timeline_unlocker/xposed/RegionBoundary.java
```

提交前请检查边界的变动。生成脚本请求的几何精度简化到 `0.00005` 度（约 5 米），结果写入 `RegionBoundary.java`。

这个纠偏**只**装在 `com.google.android.apps.maps` 里。Google Play 服务和 Google 服务框架看到的仍然是原始 WGS-84 坐标，这也是位置记录上传所需要的。

对于时间轴的历史点，模块 hook 了 `PlaceCandidate$Point(int, int)`。这是地图通过 Binder 从 GMS 接收到访 / 活动数据、反序列化时用的 Parcelable 构造函数。读取时套用同样的转换，历史记录也能和底图对齐。

## 已知限制和风险

**地图进程里的 Location hook 作用于整个进程。** 地图里所有调用 `Location.getLatitude()` / `getLongitude()` 的地方拿到的都是 GCJ-02 坐标，包括不用于显示的场景：

- 分享给别人的位置是 GCJ-02 坐标，但标成了 WGS-84，对方看到的位置会有常见的几百米偏移。
- `Location.distanceBetween()`（静态方法）读的是内部原始值，不经过 hook，原始坐标和转换后坐标混用时，地图里的距离 / 方位计算可能略有偏差。

**地图根据 hook 后的坐标推导出、再保存或上传的数据，离开设备时都是标成 WGS-84 的 GCJ-02 坐标。** 预期的数据流是：GMS 用未经 hook 的 WGS-84 坐标记录时间轴，地图只负责*显示*这些数据。对开发时所用地图版本的 dex 分析支持这个模型：`PlaceCandidate$Point` 唯一的实际创建路径是 Parcelable 的 `CREATOR.createFromParcel`（GMS &rarr; 地图的进程间通信），加上渲染管线里的一张静态默认值表；序列化（`writeToParcel`）直接写入 int 字段，不会再次进入被 hook 的构造函数。但不同地图版本可能不同：任何上传地图侧坐标的流程（手动编辑地点、确认到访、本机时间轴同步、位置共享）都可能保存 GCJ-02 坐标。自行验证的方法：站在一个已知位置，手动创建 / 保存一条时间轴记录，同步或导出一轮后，检查保存的点是否和实际位置一致。

**GCJ-02 转换用的是公开的近似公式**，配合一个粗略的中国范围矩形。靠近矩形边缘时精度会下降（香港、澳门、台湾在矩形内，但不在校准良好的区域内）。如果国行 ROM 的定位服务本身已经输出 GCJ-02 坐标，纠偏会造成二次偏移。

强制时间轴入口开关只改地图界面上的一个显示开关，不影响上面这些坐标行为。

## 故障排查

1. 确认模块已在 LSPosed / Vector 中启用，作用域包含 `com.google.android.gms`、`com.google.android.gsf` 和 `com.google.android.apps.maps`。
2. 启用后强行停止这三个应用（或重启）。hook 在进程启动时安装。
3. 在 LSPosed 日志里，或用下面的命令查看 hook 是否安装：

   ```bash
   adb logcat | grep -i TimelineUnlocker
   ```

   每组 hook 成功后，每个进程会输出一次日志，例如 `hooked N overload(s) of TelephonyManager.getSimCountryIso -> us`。失败也会输出日志；出现 `not found` 通常是目标应用版本变了，请附上日志提 issue。
4. 打开强制时间轴入口开关后，地图进程会输出 `force timeline entry: installed N getter hook(s) for cgcg.J`；关闭时输出 `force timeline entry: disabled, skip`。如果已经打开开关却仍然看到 `disabled`，请确认设置页里开关可操作（模块已启用、框架服务已连接），再强行停止地图。
