# CHRONO v1.1.1 — 通知权限设置跳转修复

本补丁版本修复点击通知权限「去设置」（含 `Config` 设置页及 `Expiry` 首页提醒横幅）时的系统跳转闪退，推荐已安装 `v1.1.0` 的用户直接在软件内通过「检查更新」原地保留数据升级。

## 修复内容
- **通知权限跳转修复**：移除 `Settings.ACTION_APP_NOTIFICATION_SETTINGS` 携带的冗余 `package:` Data URI，消除 `ActivityNotFoundException` 闪退，并为系统设置页与安装包唤起添加安全回退保护。
