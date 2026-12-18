# 纯净连点器 (Pure Clicker)

极简、纯净、零广告、零联网权限、零 `.so` 原生库的 Android 自动化连点与手势录制工具。基于纯 Kotlin + Android 原生 View 编写，Release 完整安装包仅 **~154 KB**。

## 核心特性

- **极简纯净 & 隐私最小权限**
  - 无 `INTERNET` 联网权限、无广告 SDK、无统计埋点、无任何 `.so` 动态库。
  - 无障碍服务仅声明 `canPerformGestures="true"`，严格关闭 `canRetrieveWindowContent="false"`，不读取任何屏幕文字或隐私内容。
- **8 种自动化动作原语**
  - 单击、双击、长按、区域随机点击、多指同步触控、滑动、全局返回、全局主页。
  - 支持随机坐标偏移、随机间隔延迟防检测、步骤前延迟、循环次数、定时触发（`AlarmManager`）、任务 JSON 导入/导出分享。
- **深蓝极简界面与悬浮侧边栏**
  - 主页深蓝统一配色，发光圆形启动按钮支持弹性回弹与视频播放器风格 `▶ ↔ ||` 过渡动画；未开启无障碍时自动提示，开启后自动消失。
  - 8 功能悬浮侧边栏（启动/暂停、添加、删除、设置、录制、隐藏、保存退、折叠），支持横屏紧凑双列快捷设置与就地输入（禁用横屏全屏输入法遮挡）。
- **Shizuku 提权增强（可选）**
  - 在「设置」中一键检测并开启 Shizuku 提权；若未安装或未运行 Shizuku，点击直接提示 `Shizuku不可用`。
  - 授权后自动通过 Shell/Root 进程授予 `WRITE_SECURE_SETTINGS`、悬浮窗权限并自动开启无障碍服务（保留手机原有其他无障碍服务），后续被系统回收也可在打开主页时静默自愈。
  - 开启 Shizuku 后优先通过底层 `IInputManager.injectInputEvent` 注入点击与滑动，并启用**零遮罩无感穿透录制**（`/system/bin/getevent` 监听触控，录制时可正常操作游戏且不触发系统全屏遮罩拦截）。

## 目录结构

```text
app/src/main/
├── aidl/com/pure/clicker/shizuku/   # Shizuku UserService AIDL 接口
├── kotlin/com/pure/clicker/
│   ├── MainActivity.kt              # 极简主页与权限自动监测
│   ├── SettingsActivity.kt          # 全局参数设置与 Shizuku 提权管理
│   ├── TaskEditorActivity.kt        # 任务步骤精细编辑器
│   ├── TestActivity.kt              # 点击频率与手势测试演示页
│   ├── data/TaskStore.kt            # 本地 JSON 任务与全局配置存储
│   ├── engine/GestureEngine.kt      # 手势调度引擎（Shizuku 优先 / 无障碍回退）
│   ├── model/ClickModels.kt         # 任务与动作数据模型
│   ├── overlay/                     # 悬浮侧边栏、靶点与双模式手势录制器
│   ├── service/                     # 最小权限无障碍服务与定时广播接收器
│   ├── shizuku/                     # Shizuku 提权管理与底层注入/录制 UserService
│   └── ui/UiKit.kt                  # 统一深蓝组件库与动效工具
└── res/                             # 矢量图标、主题与无障碍配置
```

## 本地构建

环境要求：JDK 17+、Android SDK（`compileSdk = 36`）。

```bash
# 运行单元测试并构建 Release APK
./gradlew testDebugUnitTest assembleRelease
```

如需使用固定正式签名支持覆盖升级，可在项目根目录创建 `keystore.properties`（已加入 `.gitignore`，切勿提交至公开仓库）：

```properties
storeFile=../keystore/pure-clicker-release.jks
storePassword=your_store_password
keyAlias=pure_clicker
keyPassword=your_key_password
```

## 当前版本

- **v1.0.14**（`versionCode = 15`）：全新 **Apple iOS 极简美学**前端重构——主页采用清透冰蓝空间光晕 + 3D 液态玻璃发光启动球（三层呼吸雷达环、`▶ ↔ ||` 丝滑形变与弹簧回弹）+ 纯白圆角「当前方案」卡片 + 底部悬浮毛玻璃四标签胶囊导航栏（连点 / 方案 / 测试 / 设置）；编辑页重构为 iOS 分组圆角表单 + 原生步进器 `[ − | + ]` + 纵向时间线连线与**可拖拽手柄排序**；点击测试页升级为 Apple Pro 暗夜点阵观测台 + 霓虹靶点/激光滑线 + 底部毛玻璃实况控制胶囊；设置页全面同步浅色 iOS 卡片与 Apple 绿拨动开关。
- **v1.0.13**（`versionCode = 14`）：全面修复 QA 实测的 7 项问题并落地核心体验优化——修复旧浮窗「保存退」覆盖编辑页新保存任务（实时双向同步 + `updatedAtMillis` 版本防冲突）、新增运行时横竖屏切换自动保护与步级越界急停（杜绝旋转后点击被钳制到屏幕边缘误触）、编辑页/设置页支持 `onSaveInstanceState` 旋转草稿保留、采用 `BigInteger` 防止循环次数（如 `9999999999`）溢出变无限循环、修复手势录制撤销后延迟异常及画布轨迹残留、修复重复呼出浮窗中断正在运行任务；新增真正的「暂停 / 继续 / 停止重置」、最长运行时长安全保护（`maxRunSeconds`）、测试页 TPS 停止后自动衰减归零、以及浮窗快捷设置明确区分全局默认与一键同步当前任务步骤。
- **v1.0.12**（`versionCode = 13`）：新增基准分辨率比例坐标换算（JSON 导入自动按比例适配 + 编辑页一键适配当前屏幕）、Android 12+ 精确闹钟权限检测与一键授权引导、以及运行中「长按音量减键（0.5 秒）紧急停止连点」功能（短按仍正常调节音量）。
- **v1.0.11**（`versionCode = 12`）：修复无障碍服务解绑/销毁时线程池重复提交导致闪退（P1）；统一主页与浮窗当前运行方案显示；新增坐标编辑与启动前屏幕范围越界校验；新增编辑器未保存草稿提醒与方案删除二次确认/撤销条；区分「无障碍未授权」与「已授权但服务未连接」指引；新增「关于与构建信息」支持一键复制构建编号及 APK SHA-256 指纹。
- **v1.0.10**（`versionCode = 11`）：新增「检测到横屏时自动折叠悬浮窗」设置项（支持全局设置与侧边栏快捷设置），横竖屏切换时自动折叠/展开并保持浮窗在可视范围内。
- **v1.0.9**（`versionCode = 10`）：修复暂停后中途拖动靶点位置、再次启动仍点击旧坐标的引用不同步问题，并优化靶点拖动流畅度。
- **v1.0.8**（`versionCode = 9`）：新增 Shizuku 零遮罩无感穿透录制与非 Shizuku 悬浮窗录制优化、Shizuku 自动授权无障碍与持久化自愈、横屏双列紧凑设置与防全屏输入法优化。
