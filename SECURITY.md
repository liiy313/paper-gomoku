# 安全策略（SECURITY）

## 支持范围

当前接受安全更新的版本为 **5.0.6**。旧版本和历史 APK 仅作为归档保留，不再单独修复。

## 报告漏洞

请不要在公开 Issue 中披露未修复的漏洞细节、签名密钥、令牌、模型权重或其他敏感材料。

推荐通过 GitHub 仓库的 **Security → Report a vulnerability / Private vulnerability reporting**（安全公告）私下联系维护者，并提供：

- 受影响版本与设备/Android 版本；
- 复现步骤或最小 PoC；
- 影响说明（例如隐私泄露、任意代码执行、拒绝服务、密钥泄露）；
- 是否希望公开致谢及署名方式。

如果仓库尚未启用私下漏洞报告，可先创建一个**不含任何敏感细节**的 Issue，标题写“请提供私下安全联系渠道”，由维护者转交。不要在公开渠道附带真实密钥、GGUF 模型权重、APK 签名文件或用户棋局数据。

## 本项目的安全边界

- **签名密钥**：`keystore/`、`keystore.properties`、`*.jks`、`*.keystore` 永不入库。仓库仅提供 `keystore.properties.example` 示例。
- **模型权重**：GGUF 文件体积大且不随仓库分发；应用只从 `ModelCatalog` 中声明的来源下载，并在使用前校验精确字节数与 SHA-256。不要在 Issue/PR 中附带模型权重。
- **网络与权限**：应用只申请 `INTERNET` 与 `ACCESS_NETWORK_STATE`，用于用户主动触发的模型下载；不含账号系统、广告、统计 SDK 或远程推理接口。
- **本地子进程**：Rapfi / PentaZen / blupig / llama-cli 作为本地子进程运行；报告问题时请勿附带设备上的私人文件或真实签名密钥。
- **依赖与第三方**：第三方源码与许可证见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。发现第三方依赖漏洞时也欢迎报告，并说明上游组件与版本。

## 处理流程

维护者会在确认报告后评估影响、准备修复并协调披露时间；在修复发布前，请对漏洞细节保密。感谢负责任的安全研究。
