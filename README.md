# Legado with MD3

<p align="left">
  <a href="./README.md">简体中文</a> ｜
  <a href="./English.md">English</a>
</p>

## 📖 介绍

**Legado with MD3** 是基于开源项目 [阅读 (Legado)](https://github.com/gedoor/legado) 开发的 Material
Design 3 风格重构版本。

本项目在对 UI 进行重绘的基础上，加入了多项分支独有功能，并正在逐步从传统 View 迁移至 Jetpack Compose
框架，目标是提供更加现代、流畅且一致的阅读体验。

---

## 当前移植分支

这个仓库基于 [HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3) 继续开发。项目沿用 [GPL-3.0 许可证](LICENSE)。

移植版 1.1.2 基于上游 3.26.29，包含 3.26.30 的部分修复和交互改进。应用内检查更新使用本仓库的发布版本。

- [S3、网盘书库与存储管理](docs/tutorial/cloud-storage.md) 包含 S3 容器设置（兼容 SigV4 `x-amz-security-token`、虚拟主机样式与分页列举）、WebDAV 递归建目录、备份与章节缓存同步，以及网盘书籍导入。
- [云端进度](docs/tutorial/cloud-storage.md#云端阅读进度) 支持在 WebDAV 或 S3 续读、断网待传补传，并可随时回看历史位置。
  - **Single-device sequential progress coalescing**: Continuous forward reading on the same device overwrites the active resume entry in place (keeping a single clean continue-reading checkpoint), retaining historical snapshots only on cross-device switches, large chapter jumps, or manual rollback overrides across Android and Go `web-reader`.
- [独立 Go 网页版阅读](modules/web-reader/README.md) 提供浏览器阅读、安卓书架/排序/书签笔记/阅读历史跨端同步、书源管理与在线换源、发现页、内联章节图片与 S3/WebDAV 进度缓存。
- [Go 云端文件管理](modules/cloud-manager/README.md) 提供 S3/WebDAV 文件浏览、目录新建、批量移动与回收站、HTTP `Range` 下载、服务端搜索、缩略图网格与 `@font-face` 字体实时预览，并附带 [Docker Compose 一键部署](deploy/compose.yaml)。
- **Apple Liquid Glass Theme Engine (iOS 26 HIG)** (*Settings → Appearance → Theme Style → Liquid Glass*): Independent selectable Compose theme engine (`ComposeEngine.LiquidGlass`, keeping Material / Miuix / Mochi / COUI untouched) following Apple HIG control-layer vs. content-layer separation. On Android 13+ (API 33+), floating navigation bars, top orbs, search orbs, popovers, sliding bookshelf category pills, concentric sheets/dialogs, and the Reader floating bar use real-time AGSL `RuntimeShader` + `RenderEffect` backdrop sampling with calibrated outer-rim lens refraction (`8.5–14dp`), distortion-free centers, optional RGB chromatic dispersion, 45° directional specular rim highlights, low-damping spring Liquid Pill physics with full-bar horizontal drag scrubbing, and interactive liquid droplet switches/sliders. Supports Light, Dark (with synchronized white status/navigation bar icons even under Light system mode), and OLED True Black modes, with frosted-glass graceful fallback on Android 8–12 (API 26–32).
- **动效阅读皮肤**（阅读菜单 → 样式 → 动效阅读皮肤）：内置 5 套原创国风/夜读动态皮肤（青竹玉韵、樱落微风、水墨烟雨、星夜萤火、金秋枫笺），默认「仅章首」无干扰模式（仅每章第 1 页标题留白处优雅绽放并定时静息，第 2 页起自动淡出），支持「保留我原来的阅读背景图」、从已有背景图直选或导入自定义图片/GIF/WebP/循环 MP4、智能提取日夜菜单色板、专属自定义皮肤管理列表及 `.legadoskin.zip` 皮肤包导入导出。
- **实验室动效增强**（设置 → 实验室 → 启用实验室 → 动效增强）：提供 4 种书籍开合动效（3D 书脊翻开、流体弹簧缩放、光晕圆形展开、丝滑视差浮升）、3 种全局页面转场增强、3 档动效速度、书架封面弹性按压反馈与设置页内实时预览卡。
- **排版与翻页增强**：移植上游 `<ruby>` 注音排版及缓存升级；[翻页动画](docs/guide/reading.md#翻页动画) 介绍水波纹和横向涟漪的单本及全局设置；Material 主题的顶栏操作菜单与单选菜单共用圆角浮层。
- [变更记录](CHANGELOG.md) 汇总当前移植分支的完整功能和修复。

_Updated: 2026-11-29 19:31 +08:00 · Gemini 4 Neon_

## ✨ 分支特性

相比于官方版本，本项目具有以下独有特性：

* **全新主题：** 全新 Material Design 3 设计界面，支持 **预测性返回手势** 与 **共享元素动画**；now includes 5 selectable Compose theme engines (`Material Design`, `Miuix`, `Mochi`, `COUI`, and the new **Apple Liquid Glass (iOS 26 HIG)** theme).

_Updated: 2026-11-29 19:33 +08:00 · Gemini 4 Neon_
* **阅读界面：** 更加个性化的阅读界面与菜单配置。
* **阅读记录：** 提供详尽的阅读记录，支持 **时间轴** 与 **章节维度** 统计。
* **体验增强：** 更健全的 **漫画阅读** 、 **有声书** 与 **发现** 等界面体验。
* **书架布局：** 更多的书架布局选择，针对 **平板端** 进行了专门的界面优化。
* **实用功能：** 新增书籍备注、智能伴生分组（自动归类已读/未读），支持**手柄**上下**翻页**。

---

## 🛠️ 核心功能

1. **多格式支持：** 支持本地 TXT、EPUB 阅读，智能扫描本地文件。
2. **高度自定义：** 切换字体、背景、行距、段距、加粗、简繁转换等。
3. **净化替换：** 强力去除广告，替换正文内容。
4. **翻页模式：** 覆盖、仿真、滑动、滚动等多种模式随心切换。
5. **完全开源：** 无广告，持续迭代优化。

---

## 从源码构建

需要 JDK 21、Python 3.11+、Android SDK 平台 36、37.0、37.1、37.2 和 Build Tools 36.0.0、37.0.0。在仓库根目录的 `local.properties` 中配置 `sdk.dir`，也可以设置 `ANDROID_HOME`。

```sh
git clone --recurse-submodules --branch porting https://github.com/linhony123654/legado-md3.git
cd legado-md3
python3 scripts/prepare-ui-forks.py
./gradlew :app:assembleAppCoreDebug
```

已有检出可运行 `git submodule update --init modules/miuix modules/coui modules/mochi` 初始化子模块。准备脚本将固定提交的 COUI 和 Mochi 构建到 `build/ui-forks/maven`，Miuix 通过 `includeBuild` 编译。Windows 上使用 `gradlew.bat` 运行对应任务。

Core Debug APK 输出到 `app/build/outputs/apk/appCore/debug/`，Release APK 可用 `:app:assembleAppCoreRelease` 构建。含本地漫画推理功能的 Comic 变体可用 `:app:assembleAppComicDebug` 构建；快速纯 JVM 单测可运行 `./gradlew :app:testAppCoreDebugPureJvmUnitTest`，架构校验运行 `./gradlew verifyConfigArchitecture`。依赖准备及 CI 配置见 [UI fork 构建说明](docs/dev/ui-fork-builds.md)。

自托管 `web-reader` 与 `cloud-manager` 服务可直接使用仓库内置的 [deploy/compose.yaml](deploy/compose.yaml) 进行 Docker Compose 部署。

_Updated: 2026-11-28 18:39 +08:00 · Gemini 4 Neon_

## 💬 交流

* **Telegram 群组：** [Legado with MD3](https://t.me/materado)
* **上游发布：** [HapeLee/legado-with-MD3 Releases](https://github.com/HapeLee/legado-with-MD3/releases)。

---

## ❤️ 致谢

感谢以下优秀开源项目提供的灵感与技术支持：

* [gedoor/legado](https://github.com/gedoor/legado) (这个项目最吊的老爹)
* [Luoyacheng/legado](https://github.com/Luoyacheng/legado) (提供了更多的扩展功能)
* [rimvoid/legado](https://github.com/rimvoid/legado) (提供了更多的扩展功能)
* [ItosEO/COUI-Kit](https://github.com/ItosEO/COUI-Kit) (使用 Compose 复刻和优化 ColorOS 17 UI 风格的UI库)
* [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix) (使用 Compose 复刻和优化 HyperOS 4 UI 风格的UI库)
* [feice11/mochi-compose](https://github.com/feice11/mochi-compose) (软、弹、跟手的 Jetpack Compose 组件库)
* [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) (适用于 Compose Multiplatform 的可自定义 Liquid Glass 特效库)
* [komikku-app/komikku](https://github.com/komikku-app/komikku) (提供了界面灵感与漫画相关实现参考)
* [FoedusProgramme/Gramophone](https://github.com/FoedusProgramme/Gramophone) (提供了界面灵感)
* [jordond/MaterialKolor](https://github.com/jordond/MaterialKolor) (基于 Jetpack Compose
  优秀的取色实现)
* [Calvin-LL/Reorderable](https://github.com/Calvin-LL/Reorderable) (基于 Jetpack Compose
  优秀的拖动排序实现)
* 以及更多开源项目...

## ⚠️ 用户协议与免责声明

> **【特别提示】**
> 在下载、安装或使用本软件前，请您务必仔细阅读并充分理解本协议及免责声明的全部内容。您一旦下载、安装或使用本软件，即视为已阅读、理解并同意接受本声明的全部内容。
> 联系方式：kudomagaz@gmail.com

### 一、软件性质说明

1. 本软件是一款用户可配置的本地化网页内容浏览工具，提供网页访问、内容解析、文本提取、阅读排版与数据管理等技术功能。
2. 本软件默认状态下不预置、不内置、不提供任何第三方网站内容、数据资源或解析规则。
3. 本软件开发者不提供任何内容运营、内容存储、内容发布或内容传播服务。
4. 用户可基于自身需求，自行配置或导入第三方规则，以实现对公开网页内容的个性化浏览与处理。

### 二、用户行为与规则说明

1. 用户可自行创建、编辑、导入或使用第三方分享的解析规则（以下简称"规则"）。
2. 相关规则仅用于定义网页内容的获取、提取与显示方式，其来源、合法性、准确性与适用性均由用户自行判断并承担责任。
3. 用户使用规则访问第三方网站时，相关网络请求由用户设备直接向目标网站发起并接收数据。本软件仅提供本地解析与展示能力，不对第三方网站内容进行修改、编辑或再分发。
4. 用户应遵守所在地法律法规、网络安全要求以及相关网站的服务协议与版权规范，不得利用本软件从事侵犯知识产权、非法传播、未授权数据获取、破坏网络服务或其他违法违规行为。

### 三、第三方内容与社区说明

1. 任何由第三方建立或维护的规则分享平台、论坛、交流群组、网站或其他社区，均属于独立运营的第三方平台，与本软件开发者无隶属关系。
2. 开发者不参与第三方规则、内容或社区的制作、发布、运营、维护与传播行为，亦不对相关内容承担主动审查义务。
3. 用户因使用第三方规则或访问第三方网站而产生的风险，包括但不限于版权纠纷、数据安全风险、网络访问风险或其他法律风险，应由相关行为主体依法承担相应责任。

### 四、隐私与数据说明

1. 本软件主要功能运行于用户本地设备，不设立用于提供网页内容服务的自有内容服务器。
2. 本软件不会主动收集、上传或存储用户的阅读内容、规则列表、浏览记录或其他个人隐私数据。
3. 为提升软件稳定性与兼容性，本软件可能集成第三方统计或崩溃分析服务（如 Firebase Crashlytics
   等），用于收集匿名化的崩溃日志、性能信息及基础设备信息。
4. 部分网络、存储或同步权限，仅用于实现用户主动启用的本地备份、WebDAV 同步或跨设备数据同步等功能。

### 五、知识产权保护

1. 开发者尊重并保护知识产权权利人的合法权益，并反对任何侵犯著作权、商标权或其他合法权益的行为。
2. 用户应确保其使用本软件获取、处理或访问相关内容的行为符合适用法律法规及权利要求。
3. 若权利人认为某些第三方规则存在涉嫌侵权情形，可依法向相关内容实际托管方主张权利。
4. 权利人亦可向开发者提交包含身份证明、权属证明、具体规则信息及相关说明的有效通知。开发者将在合理技术能力范围内，对涉嫌违规规则采取必要处理措施。

