# 变更记录

## 1.1.2

### 新增

- **Apple Liquid Glass Theme Engine & HIG Control-Layer Unification** (*Settings → Appearance → Theme Style → Liquid Glass*): Added an independent selectable `ComposeEngine.LiquidGlass` engine (preserving Material / Miuix / Mochi / COUI) with reusable `LiquidGlassSurface` / `LiquidGlassPill` primitives (`Regular` & `Subtle` tiers), real-time AGSL `RuntimeShader` + `RenderEffect` outer-rim lens refraction (`8.5–14dp`) and optional RGB chromatic dispersion on Android 13+, 45° directional specular rim highlights vs. restrained content-layer card borders, spring-physics horizontal Liquid Pill bottom bar with full-bar horizontal drag scrubbing, sliding bookshelf category pill, spring-scaling glass popovers, concentric `28dp` bottom sheets & dialogs with Android 12+ `FLAG_BLUR_BEHIND`, live Reader floating menu refraction, interactive liquid droplet switches & sliders, 4 dedicated Theme Settings controls (Apple palette toggle, 0–100% refraction slider, power-saving glass mode, ambient gradient canvas), Light / Dark / OLED True Black support with synchronized white dark-mode status/navigation bar icons, and API 26–32 frosted-glass fallback.
- **章首限定动效阅读皮肤**（阅读菜单 → 样式 → 动效阅读皮肤）：内置 5 套原创日夜护眼动态皮肤（青竹玉韵、樱落微风、水墨烟雨、星夜萤火、金秋枫笺），默认仅在每章第 1 页标题留白处呈现并定时静息、正文页零干扰；支持「保留我原来的阅读背景图」、从已有背景图直选或导入自定义图片/GIF/WebP/静音循环 MP4、自动提取日夜菜单配色、专属自定义皮肤管理列表及 `.legadoskin.zip` 皮肤包安全导入导出。
- **实验室动效增强**（设置 → 实验室 → 动效增强）：新增 4 种书籍开合动效（3D 书脊翻开、流体弹簧缩放、光晕圆形展开、丝滑视差浮升）、3 种全局页面转场增强、3 档动效速度、书架封面弹性按压反馈与实时预览卡。
- **跨端同步与自托管增强**：Go `web-reader` 与 Vue 前端补齐书架排序、书签/笔记、阅读历史三项跨端同步协议，支持书源管理/换源/发现页、章节内联图片代理、PWA 清单与规则引擎升级；Go `cloud-manager` 新增目录新建、批量移动与回收站操作、HTTP `Range` 下载、服务端搜索与 `@font-face` 字体预览；新增 `deploy/compose.yaml` 与双服务 Dockerfile。
- **排版与工程能力**：移植上游 `<ruby>` 注音排版及缓存升级；新增并行纯 JVM 单测任务 `:app:testAppCoreDebugPureJvmUnitTest`，扩展 `verifyConfigArchitecture` 覆盖 `feature/` 层 DAO 约束，完成 Fork CI/CD 工作流适配。

### 优化与修复

- **Single-device sequential reading progress coalescing**: Normal forward reading on the same device now overwrites the previous active checkpoint directly (keeping 1 clean resume entry), recording historical snapshots only on cross-device switches, large chapter jumps, or manual rollback overrides across Android and Go `web-reader`.
- 多设备续读默认保留最远进度；断网时保存待传位置，重新联网或打开应用后补传，手动覆盖云端续读点后旧位置仍可在「云端进度」回看。
- 修复真实 S3（SigV4 `x-amz-security-token`、虚拟主机样式、分页列举）与 WebDAV 递归建目录兼容性问题，完善缓存管理本地源文件与云端快照清理。
- 优化跨端同步节能策略、细粒度并发锁、热路径缓存与渲染性能；修复私密阅读记录泄露、Web 同名不同源进度串写及误选 ZIP 恢复校验。

_Updated: 2026-11-29 19:31 +08:00 · Gemini 4 Neon_

## 1.1.1

- 阅读器顶栏新增「云端进度」快捷入口，默认位于「离线缓存」左侧，可在「配置顶部按钮」中调整。

## 1.1.0

- S3 默认容器支持阅读进度同步，书架书籍可跨设备续读。
- 阅读器「更多操作」新增「云端进度」，展示 WebDAV 或 S3 上最近 30 条位置，可跳回对应章节或清空当前书的历史。

## 1.0.2

- Material 主题的单选菜单统一使用圆角浮层。阅读器的翻页动画、图片样式和设置选项采用同一套样式，长列表可滚动。

## 1.0.1

- 修复开启 Miuix HyperOS 4 组件时，打开含网页简介的书籍详情可能闪退的问题。
- 修复有声书的系统媒体控制、后台换章和循环模式下的下一章操作。调整播放进度后及时保存。
- 书架多选操作移至底部浮条，可在此全选、反选、下载或打开更多操作。
- 改进书架、书籍搜索、设置搜索和缓存管理共用搜索框的输入同步。

## 1.0.0

首个完整移植版，基于 Legado with MD3 3.26.29。

### 新增

- 备份与恢复支持 S3 兼容容器管理、连接测试和备用容器自动切换。
- 缓存管理支持通过 S3 或 WebDAV 同步章节，提供仅云端书籍搜索、列表预览和全部显示。
- 「我的」新增网盘书库和存储管理，可从 WebDAV 或 S3 导入书籍、查看应用占用并选择导入书籍的保存目录。
- 阅读器新增圆形水波纹和横向涟漪。支持的掌阅设备可在实验室启用驱动级水波纹。

### 改进

- Material 主题的右侧操作菜单统一使用圆角浮层。书源和 RSS 源菜单增加常用操作图标。
- 识别可匹配章节的旧格式缓存归档，改进云端章节恢复。
- 修复 Web 阅读页退出后手柄仍在轮询、上传临时文件可能冲突，以及 EPUB 延迟读取的资源释放问题。
- 应用内检查更新使用移植仓库的发布版本。

## 上游历史

**2022/10/02**

* 更新cronet: 106.0.5249.79
* 正文选择菜单朗读按钮长按可切换朗读选择内容和从选择开始处一直朗读
* 源编辑输入框设置最大行数12,在行数特别多的时候更容易滚动到其它输入
* 修复某些情况下无法搜索到标题的bug，净化规则较多的可能会降低搜索速度 by Xwite
* 修复文件类书源换源后阅读bug by Xwite
* Cronet 支持DnsHttpsSvcb by g2s20150909
* 修复web进度同步问题 by 821938089
* 启用混淆以减小app大小 有bug请带日志反馈
* 其它一些优化
