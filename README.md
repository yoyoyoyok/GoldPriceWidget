# 每日金价（GoldPriceWidget）

一款为 **小米 HyperOS / Android 12+** 打造的极简全市场行情桌面小组件。纯原生 Java + Android Framework 实现，**零第三方依赖**，安装包不到 350 KB。

> 当前源码版本：**v8.1.6**（versionCode 25）

## 功能特性

### 五种桌面小组件 + 控制中心磁贴

| 组件 | 尺寸 | 说明 |
| --- | --- | --- |
| 超薄单行行情条 | 4×1 | 仅占一行高度，点左侧切换标的，兼容小米 4×1 桌面堆叠 |
| 迷你切换卡片 | 2×2 | 点标题一键切换金价 / 上证指数 / ETF，大数值自适应字号 |
| 走势切换卡片 | 4×2 | 单卡切换多标的，含交易状态微标（盘中 / 夜盘 / 午休 / 休市）与 4×2 堆叠 |
| 完整大卡 | 4×4 | 分时 / 7 天 / 30 天 / 90 天多周期走势、昨收虚线、定投成本线与近 4 日收盘 |
| 自选行情榜 | 4×2 | 同屏展示多只金价 / 指数 / ETF，支持 4×2 堆叠 |
| 快捷磁贴 | 控制中心 | 「实时金价」磁贴，下拉控制中心即可看现价与涨跌幅，轻点刷新、长按进入 App |

### 行情与工具

- **全市场标的**：国内金价（元/克）、国际金价（美元/盎司）、美元指数、上证指数、深证成指、创业板、沪深 300、恒生指数、纳斯达克，以及 A 股指数、ETF / LOF、港美股等自选代码。
- **多源容错**：东方财富主源 → 腾讯财经备源 → Yahoo Finance 备源 → 本地缓存兜底；弱网或断网时保留上次缓存并标注「缓存」，不闪空白。
- **自选标的池**：在 App 内自由添加、管理关注标的，小组件点按即可快速切换或轮播。
- **实时盯盘**：前台服务每 20 秒同步小组件与通知胶囊，支持 3 分钟限时盯盘，息屏自动结束。
- **多标的到价提醒**：为不同标的分别设置价格阈值提醒。
- **定投账本**：记录多笔买入流水（价格、克重），自动计算加权成本、持仓浮盈与定投成本线。
- **外观定制**：Monet 取色 / 深色 / 浅色主题，背景透明度可调。
- **备份与恢复**：一键将自选池、账本、提醒和样式配置复制到剪贴板或从剪贴板恢复。

## 下载安装

- 前往 [Releases](https://github.com/yoyoyoyok/GoldPriceWidget/releases/latest) 下载最新 APK。
- 系统要求：**Android 12（API 31）及以上**，针对小米 HyperOS 做了小组件适配，其他 Android 12+ 机型也可安装使用基础功能。

## 从源码构建

### 方式一：Android Studio / Gradle

环境要求：JDK 17、Android SDK Platform 34。

```bash
./gradlew :app:assembleRelease
```

产物位于 `app/build/outputs/apk/release/app-release.apk`。

### 方式二：纯命令行脚本（无需 Gradle 插件下载）

环境要求：JDK 17、Android SDK Platform 34、Build-Tools 34.0.0，以及 `zip` 命令。

```bash
export ANDROID_HOME="$HOME/Android/Sdk"   # 按实际 SDK 路径修改
bash build_apk.sh
```

产物位于 `build_cli/GoldPriceWidget-v8.1.6.apk`。脚本默认读取 `$ANDROID_HOME`（未设置时回退到 `$HOME/android-sdk`）。

### 签名配置

仓库**不包含任何 keystore 或密码**。未配置发布密钥时，构建会自动回退到 Android debug 签名（仅适合本地测试）。

发布签名请通过环境变量或 Gradle 属性提供以下四项（变量名相同）：

| 变量 | 说明 |
| --- | --- |
| `GOLDWIDGET_KEYSTORE_FILE` | keystore 文件路径（相对路径以项目根目录为基准） |
| `GOLDWIDGET_KEYSTORE_PASSWORD` | keystore 密码 |
| `GOLDWIDGET_KEY_ALIAS` | 密钥别名 |
| `GOLDWIDGET_KEY_PASSWORD` | 密钥密码 |

例如：

```bash
export GOLDWIDGET_KEYSTORE_FILE="$HOME/private/goldwidget-release.keystore"
export GOLDWIDGET_KEYSTORE_PASSWORD="your-store-password"
export GOLDWIDGET_KEY_ALIAS="your-key-alias"
export GOLDWIDGET_KEY_PASSWORD="your-key-password"

./gradlew :app:assembleRelease
# 或
bash build_apk.sh
```

`build_apk.sh` 在未设置 `GOLDWIDGET_KEYSTORE_FILE` 且存在 `~/.android/debug.keystore` 时会自动使用 debug 密钥签名。

## 项目结构

```text
.
├── app/
│   ├── build.gradle                 # 应用模块配置（versionName 8.1.6）
│   └── src/main/
│       ├── AndroidManifest.xml      # 小组件、磁贴、前台服务声明
│       ├── java/com/goldwidget/app/
│       │   ├── MainActivity.java    # 主页与行情 / 自选 / 组件 / 工具页
│       │   ├── GoldPriceRepository.java  # 多源行情抓取与缓存
│       │   ├── WidgetUpdater.java   # 小组件渲染与刷新
│       │   ├── ChartRenderer.java   # 走势折线绘制
│       │   ├── BaseGoldWidgetProvider.java
│       │   ├── LiveWatchService.java      # 实时盯盘前台服务
│       │   ├── GoldQuickTileService.java  # 控制中心磁贴
│       │   ├── PriceAlertManager.java     # 到价提醒
│       │   ├── Prefs.java / GoldData.java / WatchEntry.java / HoldingLot.java / ...
│       └── res/                     # 布局、小组件配色、图标与深色资源
├── build_apk.sh                     # 不依赖 Gradle 的命令行构建脚本
├── build.gradle / settings.gradle / gradle.properties
├── LICENSE                          # MIT
└── PRIVACY.md
```

## 数据来源与免责声明

行情数据来自东方财富、腾讯财经、Yahoo Finance 等第三方公开接口，可能存在延迟、缺失或错误。本项目与上述数据提供方无关，所有行情、涨跌幅、持仓成本和提醒信息**仅供参考，不构成任何投资建议**。因使用本软件产生的任何直接或间接损失，作者不承担责任。

## 贡献

欢迎提交 Issue 和 Pull Request。提交前请确认：

- 没有提交任何 keystore、密码、Token 或 `local.properties`；
- 保持零第三方依赖与最小权限原则；
- 涉及 UI 的改动请附上截图或录屏说明。

## 许可证

本项目基于 [MIT License](LICENSE) 开源。
