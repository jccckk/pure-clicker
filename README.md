# 纯净连点器 (Pure Clicker)

[![Release](https://img.shields.io/badge/Release-v1.0.38-007AFF?style=flat-square)](https://github.com/jccckk/pure-clicker/releases/tag/v1.0.38)
[![Android](https://img.shields.io/badge/Android-7.0%2B%20(API%2024%20%E2%86%92%2035)-34C759?style=flat-square)](https://github.com/jccckk/pure-clicker/releases)
[![APK Size](https://img.shields.io/badge/APK-~231%20KB-5856D6?style=flat-square)](https://github.com/jccckk/pure-clicker/releases/tag/v1.0.38)
[![License](https://img.shields.io/badge/License-MIT-64748B?style=flat-square)](./LICENSE)

极简、纯净、零广告、零联网权限、零第三方依赖、零 `.so` 原生库的 Android 自动化连点与手势录制工具。基于纯 Kotlin + Android 原生 View / Canvas 编写，Release 签名包仅 **~231 KB**（`minSdk 24 / targetSdk 35`）。

> **下载最新版**：前往 [GitHub Releases · v1.0.38](https://github.com/jccckk/pure-clicker/releases/tag/v1.0.38) 下载 `纯净连点器_v1.0.38.apk` ｜ 完整历史记录见 [CHANGELOG.md](./CHANGELOG.md)

---

## 最新版本：`v1.0.38` (`versionCode = 39`)

- **APK 大小**：`236,381` 字节（约 `231 KB`）
- **SHA-256**：`f48b2ea4ae48dc40228f799932aa34ac161fccc5cacdc0c9a41522f773c5fc16`
- **本版重点更新**：
  - **暂停 / 恢复保留剩余等待时间**：暂停时精确快照等待阶段（启动倒计时 / 步前延迟 / 步间与轮末间隔）及剩余毫秒数，支持连续多次暂停精准续接，不再跳过轮末间隔或重算步前延迟。
  - **移除音量减急停 → 改为「息屏自动暂停」**：默认开启，监听系统息屏广播并在派发前校验亮屏状态，锁屏/息屏时自动暂停连点，亮屏后可按原进度手动继续；同时移除 `canRequestFilterKeyEvents` / `flagRequestFilterKeyEvents`，无障碍权限进一步收窄至**仅保留手势派发**。
  - **浮窗「快捷设置」保护混合间隔**：方案内各步间隔不同时显示 `各步不同（min–max ms）`，需显式开启「统一覆盖全部 N 步间隔」并预览影响范围后才会批量改写，杜绝误触预设覆盖独立步骤参数。
  - **统一间隔预设口径**：主设置与浮窗快捷设置统一采用真实间隔预设（`20ms / 50ms / 100ms / 200ms / 500ms`），并注明 `单次周期 = 按下时长 + 点击间隔（含随机延迟）`。
  - **全面交互防卡顿与通知精简**：触控反馈缓存系统动画设置、方案列表原地增量刷新、背景/启动球/悬浮条缓存 GPU Shader、按需懒创建全屏辅助图层，并清理打开/关闭浮窗等重复 Toast，操作更跟手、无遮挡。

> 注：相比早期版本（v1.0.24 之前），当前版本聚焦轻量与纯粹的核心连点体验，已精简定时启动（移除精确闹钟权限）、复制方案及 JSON 导入/导出分享入口。

---

## 软件页面介绍

### 1. 主页（连点控制台）
冰蓝空间光晕背景搭配 3D 液态玻璃启动球，支持弹性按压回弹与 `▶ ↔ ||` 平滑形变。顶部展示无障碍实时连接状态与「测试」快捷入口；右侧集中呈现当前生效方案、一键「新建方案」与「录制手势」；底部为三标签悬浮胶囊导航栏（连点 / 方案 / 设置）。

![主页（连点控制台）](./docs/screenshots/home.png)

---

### 2. Liquid Glass 悬浮控制条 & 矢量准星标点
点击启动球或启用方案即可弹出深色毛玻璃悬浮控制条，支持**竖屏纵向 / 横屏横向自动切换**、横屏自动折叠与零重排 GPU 丝滑展开/收起动画。工具条内置 **启动/暂停/停止、添加、删除（长按清空）、快捷设置、录制、隐藏标点、退出、折叠**；悬浮坐标点采用纯 Canvas 矢量准星绘制，支持自由拖动与点击精调参数。

![Liquid Glass 悬浮控制条与标点](./docs/screenshots/overlay_expanded.png)

---

### 3. 灵动岛手势录制浮窗
点击主页或悬浮条中的「录制手势」即弹出顶部灵动岛录制条，默认进入**待命穿透模式**（琥珀色边框），可先自由切到目标应用或游戏界面再点「开始」进入录制态（红色呼吸灯）。录制中支持随时暂停穿透、撤销上一步、整条拖动避让，完成后自动保存并载入悬浮窗；启用 Shizuku 时自动升级为零遮罩 `getevent` 无感穿透录制。

![手势录制灵动岛浮窗](./docs/screenshots/recorder.png)

---

### 4. 方案管理页
集中管理全部连点与手势录制方案，清晰标示「横屏 / 竖屏」基准方向与「当前 / 运行中 / 已暂停」状态。单击任意方案卡片即可切换当前方案并同步刷新悬浮窗键位，再次点击当前高亮卡片进入编辑；每张卡片提供 **启用 / 编辑 / 删除**（删除后支持底部浮动条一键撤销恢复），右上角「＋」可快速新建空白浮窗方案。

![方案管理页](./docs/screenshots/plans.png)

---

### 5. 方案精细编辑页
支持自定义方案名称、通过步进器或快捷芯片（`无限循环 (0)` / `1 轮` / `3 轮` / `10 轮`）配置方案循环轮数，并汇总每轮步数与总次数。步骤列表支持拖拽右侧手柄调整执行顺序、点击单步精细配置坐标/次数/间隔/按下时长/步前延迟，编辑期间自动临时隐藏空闲浮窗；底部「试运行」可一键跳转测试画布验证方案。

![方案精细编辑页](./docs/screenshots/editor.png)

---

### 6. 全局设置与 Shizuku 提权
采用 iOS 分组圆角卡片与 Bento 微卡片布局，清晰区隔 **Shizuku & 无障碍双开关**、**快捷点击间隔预设（`20ms–500ms`）**、**动作默认参数与防检测**、**运行与显示开关（含「息屏自动暂停连点」）**、**坐标点 24~64dp 实时预览滑块** 以及内置「使用说明」与版本指纹。主设置严格仅作用于新建方案与新步骤，不覆盖已有方案。

| 权限、Shizuku 与间隔预设 | 默认参数、防检测与息屏自动暂停 |
| :---: | :---: |
| ![全局设置页顶部](./docs/screenshots/settings.png) | ![全局设置页参数与开关](./docs/screenshots/settings_params.png) |

---

### 7. 暗夜点击测试观测台
内置独立暗色点阵观测画布，无需切出 App 即可实地检验连点频率、单次按压耗时、相邻间隔与滑动轨迹落点。顶部实时展示「已完成手势」与「实时频率（次/秒）」，支持一键切横/竖屏与按方案基准方向自动适配；底部悬浮控制胶囊可在高频率连点下稳定响应暂停与即时停止。

![暗夜点击测试观测台](./docs/screenshots/test.png)

---

## 核心特性

- **极简纯净 & 最小权限**
  - 无 `INTERNET` 联网权限、无广告 SDK、无统计埋点、无 `.so` 动态库。
  - 无障碍服务仅声明 `canPerformGestures="true"`，关闭窗口内容读取（`canRetrieveWindowContent="false"`）且不申请按键过滤权限，绝不读取任何屏幕文字或隐私内容。
- **8 种自动化动作原语**
  - 单击、双击、长按、区域随机点击、多指同步触控（支持 **2~6 指**调节）、滑动、全局返回、全局主页。
  - 支持随机坐标偏移、随机间隔延迟防检测、步前延迟、最长运行限时、息屏自动暂停（亮屏手动继续）以及跨分辨率比例适配。
- **Apple 原生交互动效体系**
  - 统一高响应弹簧曲线与 `cubic-bezier(0.32, 0.72, 0, 1)` 缓动，所有动画可随时打断、仅驱动 GPU 属性并尊重系统「移除动画」设置；全界面启用 32 位 `RGBA_8888` 真彩渲染消除渐变色带。
- **Shizuku 提权增强（可选）**
  - 授权后自动授予 `WRITE_SECURE_SETTINGS` 与无障碍服务（保留设备原有其他无障碍服务），被系统回收时打开主页可静默自愈。
  - 提权就绪后优先通过底层 `IInputManager.injectInputEvent` 派发触控，并在手势录制时启用零遮罩无感穿透监听。

---

## 快速上手

1. **开启权限**：打开 App，在首页或「设置」开启「无障碍服务」（若设备已运行 Shizuku，可一键开启并自动保活无障碍）。
2. **创建或录制方案**：点首页「＋ 新建方案」直接在浮窗中布点，或点「录制手势」切到目标页面直接录制操作轨迹。
3. **试运行校验**：进入右上角「测试」画布或编辑页「试运行」，确认点位坐标、循环轮数与实际频率符合预期。
4. **切到目标页面执行**：点击悬浮控制条绿色「启动」开始连点；随时可点暂停（保留剩余等待进度）、息屏自动暂停，或点退出关闭浮窗。

---

## 目录结构

```text
app/src/
├── main/
│   ├── aidl/com/pure/clicker/shizuku/      # Shizuku UserService AIDL 接口
│   ├── kotlin/com/pure/clicker/
│   │   ├── MainActivity.kt                 # 主页控制台、方案管理与权限监测
│   │   ├── SettingsActivity.kt             # 全局设置、Bento 参数卡、使用说明与 Shizuku 管理
│   │   ├── TaskEditorActivity.kt           # 方案步骤精细编辑器与一键试运行
│   │   ├── TestActivity.kt                 # 暗夜点击频率与手势测试观测页
│   │   ├── data/TaskStore.kt               # 本地 JSON 方案与全局配置持久化
│   │   ├── engine/
│   │   │   ├── GestureEngine.kt            # 调度状态机（暂停保留等待、越界/息屏保护、双通道派发）
│   │   │   └── GestureWait.kt              # 等待阶段与暂停剩余时长纯计算模型
│   │   ├── model/ClickModels.kt            # 任务、动作与全局配置数据模型
│   │   ├── overlay/
│   │   │   ├── OverlayController.kt        # 悬浮控制条、快捷设置、标点交互与手势录制器
│   │   │   ├── OverlayViews.kt             # 纯矢量准星标点、可折叠玻璃胶囊与侧边栏按钮
│   │   │   └── QuickInterval.kt            # 快捷设置混合间隔识别与覆盖保护模型
│   │   ├── service/
│   │   │   └── ClickerAccessibilityService.kt # 最小权限无障碍服务与息屏自动暂停监听
│   │   ├── shizuku/
│   │   │   ├── ShizukuManager.kt           # Shizuku 生命周期、授权与无障碍自愈
│   │   │   └── ShizukuClickUserService.kt  # 底层输入注入与 getevent 无感录制服务端
│   │   ├── ui/
│   │   │   ├── UiKit.kt                    # 视觉令牌、组件工厂与统一间隔预设
│   │   │   ├── AppleIcons.kt               # SF-Symbols 风格纯矢量图标绘制
│   │   │   ├── AppleMotion.kt              # Apple 原生弹簧/缓动动效引擎与减动效适配
│   │   │   ├── ClickTestCanvasView.kt      # 测试页暗色点阵画布与触控可视化
│   │   │   └── MarkerSizeControlView.kt    # 坐标点大小实时预览滑块控件
│   │   └── util/
│   │       ├── InputBounds.kt              # BigInteger 防溢出数值范围校验
│   │       └── BuildInfo.kt                # 构建指纹、Git SHA 与版本信息展示
│   └── res/                                # 矢量图标、转场动画、主题与最小权限无障碍配置
└── test/kotlin/
    ├── com/pure/clicker/
    │   ├── ClickModelsTest.kt              # 数据模型、越界与窗口标志核心单测
    │   ├── GestureWaitTest.kt              # 暂停保留剩余等待与多次暂停单测
    │   ├── QuickIntervalTest.kt            # 混合间隔保护与覆盖校验单测
    │   └── AppleMotionTest.kt              # 弹簧物理曲线与动效时长单测
    └── org/json/JSONObject.kt              # 轻量 JVM 单测桩
docs/screenshots/                           # README 软件各页面实机展示截图
scripts/
└── smoke_test_adb.ps1                      # 模拟器/真机端到端 ADB 冒烟校验脚本
```

---

## 本地构建与测试

环境要求：JDK 17+、Android SDK（`compileSdk = 36`）。

```bash
# 运行全部单元测试并构建 Release APK
./gradlew testDebugUnitTest assembleRelease

# 连接模拟器或测试机后运行端到端冒烟校验
powershell -ExecutionPolicy Bypass -File scripts/smoke_test_adb.ps1 -Serial 127.0.0.1:16384
```

如需使用固定正式签名支持覆盖升级，可在项目根目录创建 `keystore.properties`（已加入 `.gitignore`，切勿提交至公开仓库）：

```properties
storeFile=../keystore/pure-clicker-release.jks
storePassword=your_store_password
keyAlias=pure_clicker
keyPassword=your_key_password
```

---

## 开源协议

本项目基于 [MIT License](./LICENSE) 开源。
