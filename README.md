# 纸间记账 · jizhang

本地优先的记账与备忘录应用。单文件 HTML 实现全部业务逻辑，Android WebView 壳仅提供原生能力桥接（语音输入、文件保存、通知）。

## 功能

- 记账：收入/支出、金额、分类、账户、日期、备注，支持平台关键词自动识别分类
- 备忘：双向关联账目、标签颜色、提醒日期、置顶与完成状态
- 统计：月度收支、分类饼图、近 6 个月趋势、预算执行情况
- 语音输入：默认调用系统输入法语音面板，支持普通话/粤语/台湾国语；可切换系统语音识别
- 数据：localStorage 本地存储，支持 CSV 导出与 JSON 备份恢复

## 目录结构

- `index.html` — 完整应用（HTML + CSS + JS 单文件），可直接用浏览器打开
- `android/` — Android WebView 工程源码，可重新构建 APK

## 构建 APK

```bash
cd android
./gradlew assembleRelease
```

需要 JDK 17 与 Android SDK 34。

## 应用信息

- 包名：`com.papernotes.jizhang`
- 当前版本：v2.8（versionCode 10）

## 隐私

所有数据仅保存在设备本地，不上传任何服务器。
