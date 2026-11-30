# v2.2.0 正式版发布说明

Backend 版本由 `2.1.13` 升级至 `2.2.0`（与 Web / Android 同步发布版本号）。

## 变更概要

- **数据库迁移（Flyway V63）**：新增 `V63__rename_savory_tag_label.sql`，将 `foodtime.dish_tags` 中 `code = 'savory'` 的展示名称由「下饭重口」更新为「下饭」（不修改已上线 V62 迁移文件），并同步更新代码常量 `DishTagCatalog`。
- **输入校验与边界缺陷修复**：修复黑盒测试报告中的输入校验与边界缺陷（B04/B05/B07/B08/B09/B12/B14/B17），补齐严格 JSON 反序列化约束及配套单元测试与集成测试。

## 部署说明

- 合入 `main` 后由 `Backend Deploy` 自动执行测试、打包并通过受限 SSH 更新线上 JAR；服务启动时自动执行 Flyway V63 迁移。
- 须早于 Web 与 Android `v2.2.0` 上线完成部署。
