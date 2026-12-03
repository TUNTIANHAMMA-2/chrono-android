# CHRONO v1.1.0 — 预测性返回、120Hz 流畅度与静默保留数据更新

本次更新在保持既有 Material You 视觉设计与本地零遥测原则不变的前提下，聚焦系统手势适配、高刷新率渲染性能、安装包体积瘦身以及软件内安全更新通道。

## 核心更新内容

### 1. Android 预测性返回手势（Predictive Back）完整适配
- 启用系统级 `android:enableOnBackInvokedCallback="true"`，接入 `PredictiveBackHandler` 与双层跟手转场动画；
- 全面覆盖 **`Expiry` / `Wallet` / `Config`** 一级页面、`CardDetail` / `CardEdit` / `ExpiryEdit` / `BackupExport` / `BackupRestore` 子页面以及 **`Wallet` 轮播 / Google Wallet 视图切回叠放卡包** 的跟手返回阻尼与缩放过渡。

### 2. 120Hz 流畅度与底层性能优化
- **零无效重组卡片渲染**：将 3D 翻面、10 层斜切卡身厚度、陀螺仪视差高光、磨砂 Sheen 与卡包叠放缩放全面迁移至 `graphicsLayer` / `drawBehind` 延迟读取阶段；
- **着色器与缓存优化**：全息防伪标、镜面高光与聚光灯背景采用 `drawWithCache` 与记忆化 `ShaderBrush`，莫奈调色板与列表 UI 模型标记 `@Immutable`；
- **启动与切图加速**：局部卡面图片按 1200px 目标边长采样并并行解码加载，`vaultCardCoversJson` 等大块编码下沉至 `Dispatchers.IO`。

### 3. R8 全量优化与安装包大幅瘦身
- Release 构建正式启用 `isMinifyEnabled = true` 与 `isShrinkResources = true`，收敛 ABI（`arm64-v8a` / `armeabi-v7a` / `x86_64`）与语言包（`zh` / `zh-rCN` / `en`）并清理冗余包装元数据；
- 正式版安装包体积由 `v1.0.0` 的约 29.3 MiB 显著缩减至约 **5.8 MiB**。

### 4. 软件内 GitHub + 国内镜像安全更新（保留数据升级）
- 在 **`Config` →「安全与关于」** 新增 **「检查更新」** 与 **「更新下载源」**（支持自动国内镜像优先、`ghfast.top`、`gh-proxy.com`、`ghproxy.net`、GitHub 直连与自定义反代前缀）；
- 采用 **并发版本探测 + 自动镜像回退**，并在后台静默校验 SHA-256 摘要、包名与发布签名证书指纹（无感执行，不向界面暴露校验参数），校验通过后调起系统安装包确认界面完成 **同包名、同签名保留数据覆盖升级**。

### 5. 桌面自适应图标（Adaptive Icon）安全区优化
- 重新校准 `ic_launcher_foreground` 与 `ic_launcher_monochrome` 的居中锚点与缩放比例（严格收敛在 Adaptive Icon `66dp` 安全区以内），彻底避免圆角或圆形桌面裁切下边缘贴边问题。

---

## 升级说明
- 从正式版 **`v1.0.0`**（`com.personal.cardvault`）安装本版本将 **完整保留本地到期事项、硬件加密卡包与主题设置**；
- 调试共存版（`.proto`）与正式版包名互相独立，互不覆盖数据；
- 最低系统要求：**Android 13（API 33）** 及以上。
