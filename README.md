# DNS卫士（DnsGuard）

一款轻量级的 Android 本地 DNS 过滤应用：基于 `VpnService` 在设备本地接管 DNS 查询，实现广告/追踪域名拦截、访问记录与统计分析。无需 Root，不代理全部流量。

> 下载安装：[`DNS卫士-v1.0.0.apk`](./DNS卫士-v1.0.0.apk)（约 1.8 MB，minSdk 26 / targetSdk 34）

## 功能特性

- **本地 DNS 过滤**：只接管 DNS 流量（虚拟网段 `10.111.222.0/24`），其余流量不走 VPN，不影响网速与耗电
- **自定义规则**：兼容 AdGuard 语法子集，支持 `||domain^`、`@@` 白名单、通配符、正则、`$important` 等
- **批量导入**：粘贴剪贴板或选择文件一次导入大量域名/规则，实时预览识别结果
- **规则订阅**：添加 http/https 订阅源，支持手动与自动更新（WorkManager）
- **上游 DNS**：支持 UDP 与 DoH（阿里、腾讯、Google 等可自定义）
- **按应用分流**：通过 `addDisallowedApplication` 让选中应用绕过过滤
- **访问记录与统计**：按域名记录查询/拦截情况，近 7 天趋势图、Top 域名、Top 规则
- **记录导出**：导出域名清单（TXT）或完整记录（CSV），便于排查漏拦域名
- **开箱即用**：内置基础规则，开机自启、前台服务保活

## 规则文件

仓库根目录附带两份基于实际抓取数据整理的规则集，可在应用「规则 → 批量导入」中粘贴导入：

| 文件 | 说明 |
| --- | --- |
| `推荐规则-20261106.txt` | 广告平台 / 广告 SDK 等域名，分 A/B/C 组按风险启用 |
| `安全上报规则-20261106.txt` | 安全/反诈上报类域名（启用后会损失部分云端查毒与反诈提醒，慎用） |

规则语法示例：

```text
||ads.example.com^      # 拦截域名及其子域名
@@||ok.example.com^     # 白名单
||track*.example.com^   # 通配符
/ads[0-9]+\./           # 正则
||important.com^$important
```

## 技术栈

- Kotlin + XML + Material3 + ViewBinding，单 Activity + 5 个 Fragment（首页 / 记录 / 统计 / 规则 / 设置）
- 自实现 DNS 报文编解码（`DnsCodec`）与 IPv4/IPv6 UDP 包构造（`IpPacket`）
- 规则引擎：后缀哈希表 O(标签数) 查找，正则/通配单独扫描；优先级 `$important` > 白名单 > 普通拦截
- 原生 `SQLiteOpenHelper` 存储，DNS 线程不直接访问数据库
- DoH 上游使用 OkHttp，并内置 IP 引导解析避免解析死循环
- 图表自绘（`BarChartView` / `DonutView`），无第三方图表库

## 目录结构

```text
app/src/main/java/com/dnsguard/
├── core/    App、开机自启、导出、通知、规则导入、订阅、工具
├── data/    数据库、模型、偏好设置
├── dns/     DNS 编解码、VpnService、IP 包、上游解析
├── rules/   规则引擎与解析器
└── ui/      页面、适配器、自绘图表
```

## 构建

1. 准备 Android SDK（platform 34、build-tools 34.0.0）与 JDK 17、Gradle 8.7
2. 将签名密钥放到 `keystore/dnsguard.jks`（不入库），并通过环境变量提供密码：

```bash
export DG_STORE_PASS=你的密钥库密码
export DG_KEY_PASS=你的密钥密码
bash build.sh
```

没有密钥文件时会自动退回 debug 签名。`build.sh` 会把工程复制到英文路径 `/d/dnsguard-build` 再构建（Android 工具链不支持中文路径），产物为根目录的 `DNS卫士-v1.0.0.apk`。

## 已知限制

- 同一时间只能启用一个 VPN，不能与 AdGuard 等其他 VPN 共存
- 系统「私人 DNS」或应用内置 DoH（如 Chrome）会绕过本应用
- Android 的 DNS 由 netd 统一代理发出，日志无法标注来源应用；「按应用分流」通过系统级排除实现，修改后需重建 VPN
- 硬编码 DNS 服务器的应用不会被拦截

## 免责声明

本项目仅供个人学习与自用，请自行评估导入规则的影响；因使用本应用产生的任何问题由使用者自行承担。
