# 纯净连点器 (Pure Clicker)

极简、纯净、零广告、零联网权限、零 `.so` 原生库的 Android 自动化连点与手势录制工具。基于纯 Kotlin + Android 原生 View / Canvas 编写，Release 签名包仅 **~214 KB**（`minSdk 24 / targetSdk 35`）。

> 最新安装包与完整更新记录请前往 [GitHub Releases](https://github.com/jccckk/pure-clicker/releases) 或查看 [CHANGELOG.md](./CHANGELOG.md)。

## 核心特性

- **极简纯净 & 最小权限**
  - 无 `INTERNET` 联网权限、无广告 SDK、无统计埋点、无 `.so` 动态库。
  - 无障碍服务仅声明 `canPerformGestures="true"`，严格关闭 `canRetrieveWindowContent="false"`，不读取任何屏幕文字或应用内容。
- **8 种自动化动作原语**
  - 单击、双击、长按、区域随机点击、多指同步触控（支持 **2~6 指**调节）、滑动、全局返回、全局主页。
  - 支持随机坐标偏移、随机间隔延迟防检测、步骤前延迟、最长运行限时、长按音量减键（0.5 秒）紧急停止、定时启动（`AlarmManager`）、基准分辨率比例适配与任务 JSON 导入/导出分享。
- **高清晰度 Apple 极简界面 & Liquid Glass 悬浮工具条**
  - 全界面启用 32 位 `RGBA_8888` 渲染与渐变抗色带，悬浮坐标点采用纯矢量准星绘制（深色描边白字 + 亮白内高光环 + 密度缩放虚线），支持 24~64dp 实时拖动缩放。
  - 主页采用冰蓝空间光晕 + 3D 液态玻璃启动球（回弹动效与 `▶ ↔ ||` 过渡）+ 右上角「测试」入口 + 底部三标签胶囊导航栏（连点 / 方案 / 设置）；方案页支持单击切换当前方案、再点进编辑；设置页支持「覆盖所有方案」开关（打开时新旧方案一起生效，关闭时仅作用于新建方案）。
  - 悬浮工具条支持**竖屏纵向 / 横屏横向自动切换**与横屏自动折叠，内置启动/暂停/继续、添加、删除/长按清空、保存、方案切换、快捷设置、录制、隐藏、退出与折叠功能。
- **双模式手势录制（待命穿透 + 录制中暂停/继续）**
  - 主页「录制手势」启动即进入**待命穿透模式**，可先切换到游戏或测试页再点「开始」；录制期间可随时「暂停」穿透操作页面或「撤销」上一步，完成后自动加载至悬浮窗。
  - 录制条采用大尺寸胶囊按钮与横竖屏自适应布局（竖屏自动双行卡片），支持整条自由拖动。
- **Shizuku 提权增强（可选）**
  - 在「设置」中一键检测与授权 Shizuku；未安装或未运行时直接提示 `Shizuku不可用`。
  - 授权后自动授予 `WRITE_SECURE_SETTINGS`、悬浮窗权限并开启无障碍服务（保留设备原有其他无障碍服务），被系统回收时打开主页可静默自愈。
  - 提权就绪后优先通过底层 `IInputManager.injectInputEvent` 注入点击与滑动，并启用**零遮罩无感穿透录制**（`/system/bin/getevent` 监听触控，录制时可正常操作目标页面）。

## 目录结构

```text
app/src/
├── main/
│   ├── aidl/com/pure/clicker/shizuku/      # Shizuku UserService AIDL 接口
│   ├── kotlin/com/pure/clicker/
│   │   ├── MainActivity.kt                 # 主页、方案管理与权限监测
│   │   ├── SettingsActivity.kt             # 全局设置、覆盖开关与 Shizuku 管理
│   │   ├── TaskEditorActivity.kt           # 方案步骤精细编辑器与一键试运行
│   │   ├── TestActivity.kt                 # 点击频率与手势测试观测页（自动横竖屏适配）
│   │   ├── data/TaskStore.kt               # 本地 JSON 方案与配置持久化存储
│   │   ├── engine/GestureEngine.kt         # 调度状态机（暂停/继续、越界校验、Shizuku/无障碍派发）
│   │   ├── model/ClickModels.kt            # 任务、动作与全局配置数据模型
│   │   ├── overlay/
│   │   │   ├── OverlayController.kt        # 悬浮控制条、靶点交互、浮窗弹窗与手势录制器
│   │   │   └── OverlayViews.kt             # 纯矢量准星标点、区域框、滑动虚线与侧边栏按钮
│   │   ├── service/
│   │   │   ├── ClickerAccessibilityService.kt # 最小权限无障碍服务与音量减急停
│   │   │   └── AlarmReceiver.kt            # 定时启动广播接收器
│   │   ├── shizuku/
│   │   │   ├── ShizukuManager.kt           # Shizuku 生命周期、授权与无障碍自愈
│   │   │   └── ShizukuClickUserService.kt  # 底层输入注入与 getevent 录制服务端
│   │   ├── ui/
│   │   │   ├── UiKit.kt                    # 统一视觉令牌、组件工厂与动效工具
│   │   │   ├── AppleIcons.kt               # SF-Symbols 风格矢量图标绘制
│   │   │   ├── ClickTestCanvasView.kt      # 测试页暗色点阵画布与触控可视化
│   │   │   └── MarkerSizeControlView.kt    # 坐标点大小实时预览滑块控件
│   │   └── util/
│   │       ├── InputBounds.kt              # BigInteger 防溢出数值范围校验
│   │       └── BuildInfo.kt                # 构建指纹与版本信息展示
│   └── res/                                # 矢量启动图标、主题与无障碍配置
└── test/kotlin/com/pure/clicker/
    └── ClickModelsTest.kt                  # 23 项核心逻辑单元测试
scripts/
└── smoke_test_adb.ps1                      # 模拟器/真机端到端冒烟测试脚本（校验 NOT_TOUCHABLE、画布实收计数与单点即停）
.github/workflows/
└── ci.yml                                  # GitHub Actions 自动单测与 Debug/Release 构建校验
```

## 本地构建与测试

环境要求：JDK 17+、Android SDK（`compileSdk = 36`）。

```bash
# 运行全部单元测试并构建 Release APK
./gradlew testDebugUnitTest assembleRelease

# 连接模拟器或测试机后运行端到端冒烟校验
pwsh -File scripts/smoke_test_adb.ps1 -Serial 127.0.0.1:16384
```

如需使用固定正式签名支持覆盖升级，可在项目根目录创建 `keystore.properties`（已加入 `.gitignore`，切勿提交至公开仓库）：

```properties
storeFile=../keystore/pure-clicker-release.jks
storePassword=your_store_password
keyAlias=pure_clicker
keyPassword=your_key_password
```

## 当前版本

- **最新版本**：**v1.0.35**（`versionCode = 36`）
  - 根治未提前打开浮窗时直接启动连点导致标点未提交 `FLAG_NOT_TOUCHABLE` 吃光点击的时序 Bug（`showTask(startInRunningMode = true)` 创建即穿透 + `safeUpdate()` 附着前自动挂起并在 `onViewAttachedToWindow` 瞬间补刷）
  - 修复高频点击期间测试页底栏 `⏹` / `⏸` 与浮窗停止键偶发首击点空（`dispatchTouchEvent` 按下/副指即刻响应 + `ACTION_CANCEL` 防漏停）
  - 补齐 MIT [LICENSE](./LICENSE)、GitHub Actions CI（[ci.yml](./.github/workflows/ci.yml)）与端到端 ADB 冒烟校验脚本（[smoke_test_adb.ps1](./scripts/smoke_test_adb.ps1)）
- 完整历史版本变更请参阅 [CHANGELOG.md](./CHANGELOG.md)。

## 开源协议

本项目基于 [MIT License](./LICENSE) 开源。
