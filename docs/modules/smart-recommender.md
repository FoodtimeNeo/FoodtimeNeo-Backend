# 菜品结构化标签、单份预算检索与高自由度精准推荐

## 1. 功能定位

本模块面向「预算明确 + 口味偏好清晰 + 忌口排除 + 不知道吃什么想随机抽一道」的校园点餐场景，在既有统一搜索（`CatalogSearchService`）与每日推荐之上新增三项能力：

1. **结构化多维菜品标签（Flyway V62）**：内置 19 个规范标签，覆盖 4 个维度：
   - `category`（主食 / 品类）：`rice`、`noodle`、`western`、`breakfast`、`home_dish`
   - `ingredient`（肉类 / 食材）：`pork`、`poultry`、`beef_lamb`、`seafood`、`vegetarian`
   - `method`（做法）：`steamed`、`stewed`、`stir_fried`、`roasted`、`fried`、`cold_braised`
   - `style`（饮食偏向）：`healthy`、`spicy`、`savory`
2. **统一搜索增强**：`GET /api/v1/search/stalls`、`POST /api/v1/search/stalls/query`、`GET /api/v1/search/dishes`、`POST /api/v1/search/dishes/query` 新增可选参数：
   - `portionOnly`（`Boolean`）：启用后仅匹配价格已知（包含 `0`）且计价单位为 `serving`（份）或 `bowl`（碗）的菜品，排除 `100g`/`jin`/`kg`/`piece`/`unspecified` 及未知价格。
   - `tags`（`List<String>`）：同维度 `OR`、跨维度 `AND`。
   - `excludeTags`（`List<String>`）：严格 `NOT`（忌口排除），与 `tags` 冲突时返回 `400 VALIDATION_ERROR`。
3. **高自由度精准推荐接口**：
   - `GET /api/v1/dishes/tags`（`@PublicCatalog`）：返回规范标签词表及中文维度名。
   - `POST /api/v1/recommendations/dishes/query`（限流 120/用户/分、600/IP/分）：
     - 支持 `diningHallIds`、`minPrice`、`maxPrice`、`portionOnly`、`minRating`、`includeTags`、`excludeTags`、`excludeDishIds`、`sort`（`match`/`price_asc`/`rating_desc`/`distance`）、`latitude`/`longitude`、`limit`（1–30）、`seed`。
     - 严格命中为 0 时自动执行**渐进近似放宽**（返回 `exactMode: false`、`relaxedHints` 与逐菜 `missedRequirements`），且放宽阶段**绝不突破 `excludeTags`（忌口）与所选食堂限制**。
     - 返回 `picked` 主推卡，结合 `excludeDishIds` + `seed` 支持「帮我抽一道 / 换一道」，全部抽完时平滑回绕。

## 2. 标签写入与治理机制

- **历史冷启动**：`V62__dish_tags_and_smart_recommender.sql` 通过确定性正则为历史菜品回填标签（`source = 'auto'`），规避「鱼香肉丝」误判海鲜及油炸误判清淡等问题。
- **自动维护**：管理员新增菜品、审核通过投稿菜品（`ModerationStore.publishDish`）以及修改未人工覆写的菜品名称/简介时，通过 `DishTagClassifier` 自动计算标签。
- **人工覆写保护**：管理员在目录管理接口 `POST/PUT /api/v1/admin/catalog/dishes` 传入 `tags` 时，写入 `source = 'admin'` 并将 `dishes.tags_customized` 置为 `true`，后续修改菜名/简介不会覆盖人工标签；传入 `resetAutoTags: true` 可恢复自动识别。
- **公开缓存联动**：`foodtime.dish_tags` 与 `foodtime.dish_tag_assignments` 均挂载 `public_catalog_changed` 触发器，确保标签变更后 ETag 与公开缓存即时失效。
