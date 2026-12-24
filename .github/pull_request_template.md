## 变更说明

<!-- 说明这个 PR 解决什么问题、怎么实现；关联 Issue 请写 Closes #... -->

## 变更类型

- [ ] Bug 修复
- [ ] 新功能
- [ ] 界面 / 交互优化
- [ ] 重构 / 性能
- [ ] 文档 / 构建 / CI
- [ ] 其他

## 验证

- [ ] `./gradlew testDebugUnitTest --no-daemon --max-workers=2 --console=plain`
- [ ] `./gradlew lintDebug --no-daemon --max-workers=2 --console=plain`
- [ ] `./gradlew assembleDebug --no-daemon --max-workers=2 --console=plain`
- [ ] 如需真机验证，已在 PR 描述中如实说明验证环境与结果（未验证项已标注）

补充说明（测试环境、真实引擎/模型环境变量、截图或 Robolectric 证据等）：

## 检查清单

- [ ] 未提交 `keystore/`、`keystore.properties`、`*.jks`、`*.gguf`、构建缓存或本地绝对路径
- [ ] 未伪造引擎/模型数据或状态；语言模型不参与实际落子决策
- [ ] 已更新相关文档（README / CHANGELOG / THIRD_PARTY_NOTICES 等，如适用）
- [ ] 新增第三方代码或资源与 GPL-3.0 兼容，并已补充归属与许可证