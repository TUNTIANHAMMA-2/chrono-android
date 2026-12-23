# CHRONO v1.1.4-beta.6（测试版）— 修复打开卡包页时的 AGSL 着色器关键字闪退

> **紧急热修说明（Pre-release）**：修复 `beta.4 / beta.5` 进入 `Wallet` 卡包页时因阴影着色器局部变量名 `half2 / half3` 与 AGSL 半精度向量类型重名引发的闪退问题，并增加 `RuntimeShader` 异常安全回退保护。可直接在 `Config（设置）→ 检查更新` 中一键拉取安装。

## 修复内容
- **修复进入卡包页闪退**：重命名 `CARD_DROP_SHADOW_AGSL` 中的半尺寸变量，彻底消除与 AGSL 保留类型 `half2` / `half3` 的语法冲突。
- **增加着色器构建安全兜底**：所有 `RuntimeShader` 初始化均包裹异常回退机制，在任何第三方 ROM 驱动差异下均保证稳健渲染不崩溃。
