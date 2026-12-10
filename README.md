# 纸间记账 · jizhang

本地优先的记账与备忘录应用。单文件 HTML 实现全部业务逻辑，Android WebView 壳仅提供原生能力桥接（语音输入、文件保存、通知）。

## 功能

- 记账：收入/支出、金额、分类、账户、日期、备注，支持平台关键词自动识别分类
- 备忘：双向关联账目、标签颜色、提醒日期、提醒时间、置顶与完成状态
- 统计：月度收支、分类饼图、近 6 个月趋势、预算执行情况
- 语音输入：默认调用系统输入法语音面板，支持普通话/粤语/台湾国语；可切换系统语音识别
- 数据：localStorage 本地存储，支持 CSV 导出与 JSON 备份恢复
- 合规：首次启动弹出隐私政策与用户协议，勾选同意后方可使用；「我的」页可随时重新查看

## 目录结构

- `index.html` — 完整应用（HTML + CSS + JS 单文件），可直接用浏览器打开
- `android/` — Android WebView 工程源码，可重新构建 APK
- `privacy.html` — 隐私政策与用户协议（在线版）

## 构建 APK

```bash
cd android
./gradlew assembleRelease
```

需要 JDK 17 与 Android SDK 34。Release 签名使用工程外 `keystore.properties` 中的正式密钥配置；换机构建时需要自行提供对应配置。

## 应用信息

- 包名：`com.papernotes.jizhang`
- 当前版本：v2.8.3（versionCode 13）
- 正式签名 APK：`纸间记账_v2.8.3_正式签名.apk`
- SHA-256：`2ab2c531a85e425ffbd0f6a4f2fe23cfb59d7c8cdf6749ce835dffb876a8c763`
- 隐私政策：https://aliceche-666.github.io/jizhang/privacy.html

## 版本变更

### v2.8.3

- 修复首页返回键无响应（应用商店审核驳回项）
  - `index.html`：`back()` 改为返回布尔值，弹窗优先关闭，非首页统一回首页，底部导航不再压栈
  - `MainActivity`：`onBackPressed` 依据网页真实返回值决定 `finish()`，不再无条件吞掉返回键
  - `AndroidManifest`：显式声明 `enableOnBackInvokedCallback="false"`，避免预测性返回干扰
- 已在实机（Mate 30 / EMUI 10.0.0 / Android 10）验证：首页返回正常退出到桌面

## 隐私

所有数据仅保存在设备本地，不上传任何服务器。应用无 INTERNET 权限，且关闭了系统自动备份；应用内仍提供 CSV 导出与 JSON 备份恢复。
