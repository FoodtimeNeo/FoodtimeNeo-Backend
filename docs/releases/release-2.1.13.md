# v2.1.13 正式版发布说明

Backend 版本由 `2.1.10` 对齐升级至 `2.1.13`（与 Web / Android 同步发布版本号）。

## 变更概要

- **数据库迁移（Flyway V62）**：新增结构化菜品标签字典 `foodtime.dish_tags`（19 项四维标签：品类、食材、做法、风格口味）、菜品标签关联表 `foodtime.dish_tag_assignments`、`dishes.tags_customized` 人工覆盖标记，以及单份价格部分索引 `ix_dishes_active_portion_price`；附带存量菜品规则冷启动回填（`source='auto'`）和 V60 公共目录修订触发器。
- **菜品标签与精准选餐接口**：
  - `GET /api/v1/dishes/tags`：返回四维菜品标签字典与维度元数据。
  - `POST /api/v1/recommendations/dishes/query`：高自由度菜品精准推荐，支持食堂范围、单份预算上下限、多维标签筛选、忌口严格排除（不因降级放宽）、“换一道”会话排重及无完全匹配时逐步放宽提示。
- **搜索与详情/后台能力扩展**：
  - 统一搜索 `GET /api/v1/search` 新增 `portionOnly`、`tags`、`excludeTags` 参数；菜品卡片及 `GET /api/v1/dishes/{dishId}` 返回结构化 `tags`。
  - 后台目录接口 `GET/PUT /api/v1/admin/catalog/dishes/{id}` 支持读取与人工覆盖 `tags`（写入 `source='admin'` 并置 `tags_customized=true`），投稿审核通过时自动补充冷启动标签。

## 部署说明

- 合入 `main` 后由 `Backend Deploy` 自动执行测试、打包并通过受限 SSH 更新线上 JAR；服务启动时自动执行 Flyway V62 迁移。
- 须早于 Web 与 Android `v2.1.13` 上线完成部署。
