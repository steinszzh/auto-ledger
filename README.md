# AutoLedger（本地账本）

[![License: MIT](https://img.shields.io/badge/License-MIT-0F6E56.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9335)-1D9E75.svg)](#构建与安装)
[![CI](https://github.com/steinszzh/auto-ledger/actions/workflows/ci.yml/badge.svg)](https://github.com/steinszzh/auto-ledger/actions/workflows/ci.yml)

极简、纯本地的 Android 自动记账应用。通过系统通知监听（`NotificationListenerService`）与银行消费短信（`RECEIVE_SMS`）自动识别消费并记入本地 SQLite，**全程离线、零联网权限、零第三方依赖**。

## 核心特点

- **硬核隐私边界**：`AndroidManifest.xml` 中**不声明 `android.permission.INTERNET`**，且关闭系统云备份（`android:allowBackup="false"`），数据仅存在本机 SQLite。
- **极致轻量**：纯原生 Android Java（无 AndroidX / Kotlin / 第三方 SDK），APK 仅约 **85 KB**，整仓源码约 2500 行，易于二次定制。
- **精准本地解析（98 条纯 JVM 单测覆盖）**：
  - 支持微信支付、支付宝、美团、大众点评、饿了么、盒马、抖音、抖省省、淘宝、京东、拼多多、滴滴出行、高德地图、享道出行、上海交通卡、OPPO 钱包/NFC 交通卡、去哪儿、12306、飞猪、同程、云闪付、招商银行等常见渠道，以及非白名单强语义兜底和银行消费短信。
  - 支持千分位金额（`¥1,280.00`）、多金额优先级（实付优先于订单金额/立减/积分/余额）、自动过滤微信私聊/群聊、自动排除退款/营销/信用卡月账单汇总/未来自动续费预扣提醒。
  - 「支付成功但无金额」的通知自动落为「待补金额」，并在后续 90 秒内收到同笔真实金额时自动合并。
  - ±90 秒对称窗口跨渠道去重，避免同一笔支付被支付 App 与银行短信重复记账。
- **实用记账体验**：
  - 首页顶部按月切换汇总（`< 上月 / 下月 >`）、本月交通专项速览（按交通卡/地铁/公交/单车/打车/乘车码/自驾自动拆分 + 环比）。
  - 可折叠捕获诊断栏：监听正常时仅占 1 行摘要，留出大屏空间展示流水；异常或有待补金额时自动展开。
  - 支持点击完整编辑（金额/商户/分类/备注/删除）、按分类筛选、系统文件选择器（SAF）流式导出 CSV、全量 JSON 本地备份与去重恢复。
- **国产 ROM / ColorOS 16 保活实战加固**：
  - 静音感知型常驻前台服务（`GuardService`）+ `AlarmManager (ELAPSED_REALTIME_WAKEUP)` 与 `JobScheduler (PERSISTED)` 双通道心跳自检。
  - 监听被系统解绑时的即时提醒与恢复引导，以及 ColorOS 专属防杀 4 步直达（自启动管理、完全允许后台行为、电池优化白名单、最近任务锁卡指引）。

## 构建与测试

环境要求：JDK 17+、Android SDK 35、Gradle 8.9+。

```bash
# 1. 运行纯 JVM 解析规则与交通小类自测（无需连接 Android 设备，98 条样例）
gradle testParser

# 2. 构建调试版 APK
gradle assembleDebug
```

产物位于：`app/build/outputs/apk/debug/app-debug.apk`。

安装（覆盖升级会保留本地 SQLite 数据，**请勿先卸载旧版**）：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

> 提示：如需长期自用并跨机器升级，建议在 `app/build.gradle` 配置固定的 release 签名密钥；同时可在 App 内「导出 / 备份 → 备份账本 JSON」随时留存本地备份。

## 权限说明

| 权限 | 用途 | 说明 |
|---|---|---|
| 通知使用权 | 读取支付/出行 App 发出的消费通知 | 需在系统设置中手动授权 |
| `RECEIVE_SMS` | 解析银行消费短信（受 `BROADCAST_SMS` 保护） | 运行时动态申请，不保存短信原文 |
| `POST_NOTIFICATIONS` | 显示静音常驻保活通知与监听断连提醒 | Android 13+ 运行时动态申请 |
| `FOREGROUND_SERVICE` / `SPECIAL_USE` | 降低系统后台冻结导致监听解绑的概率 | 静音无震动 |
| `RECEIVE_BOOT_COMPLETED` | 开机后恢复保活心跳调度 | 仅做本地调度 |

**不申请**联网、定位、通讯录、相册或公共存储权限。

## 源码结构

```text
app/src/main/java/com/zz/autoledger/
├── MainActivity.java              首页汇总、月份切换、分类筛选、编辑、SAF 导出/备份、可折叠诊断
├── EntryAdapter.java              流水列表（ViewHolder 复用）
├── LedgerNotificationService.java 通知监听（白名单 + 微信私聊过滤 + 兜底 + 断连重绑）
├── SmsReceiver.java               银行消费短信解析
├── GuardService.java              静音感知型前台守护服务
├── KeepAlive.java                 双通道心跳调度（AlarmManager + JobScheduler）
├── KeepAliveJobService.java       持久化 JobScheduler 心跳服务
├── HeartbeatReceiver.java         定时自检 + 开机/升级恢复
├── ListenerRebind.java            官方 requestRebind 封装
├── ListenerAlert.java             监听断开主动提醒（恢复后自动重置节流）
├── Stats.java / Prefs.java        诊断计数（异步节流）与配置
├── CaptureLog.java / SniffLog.java 可选本地样本采集（默认关闭，仅存本机私有目录）
├── core/
│   ├── AmountParser.java          金额/商户/分类/排除/微信私聊识别（纯 Java）
│   ├── TransportClassifier.java   交通小类归类器（纯 Java）
│   ├── SourceRule.java            渠道白名单、精确包名与系统噪音过滤
│   ├── ChannelHealth.java         渠道安装与通知权限体检
│   ├── NotificationText.java      多字段通知文本提取
│   └── LedgerEntry.java           流水数据结构（金额按「分」存储）
└── data/
    └── LedgerDb.java              SQLite 单例、对称窗口去重、待补自动合并、CSV/JSON 备份恢复
tools/
└── ParserSelfTest.java            98 条纯 JVM 规则自测套件
docs/
└── RULES.md                       识别规则、排障记录与国产 ROM 保活笔记
```

## 文档与扩展

- 识别规则细节、去重策略、ColorOS/Android 16 保活踩坑记录与自定义规则方法见 [docs/RULES.md](docs/RULES.md)。
- 已知边界：实体交通卡单次刷卡无系统通知需手动补录；部分 App 静默扣款不发通知时同样需手动补录。

## License

[MIT](LICENSE)
