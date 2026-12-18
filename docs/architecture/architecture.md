# 项目目录与职责

Backend 是独立 Maven 项目，在本目录运行构建和启动命令。Java 根包为 `com.FoodtimeNeo`（Spring Boot 4.1 / Java 21，版本 `2.2.0`，Flyway 迁移至 `V63`）。

## 1. 仓库根目录

```text
FoodtimeNeo-Backend/
├── config/                      外部邮件配置模板（正式 config/mail.yml 由 Git 忽略）
├── docs/                        架构、配置、数据库、模块说明与部署手册
│   ├── ops/                     运维部署、环境配置、监控告警、凭据安全与压测
│   ├── architecture/            系统分层、物理数据库设计与合规规范
│   ├── modules/                 业务模块实现细节（AI 审核、看板、公告、头像、提醒等）
│   ├── releases/                发布版本说明与历史验收记录
│   ├── api/                     接口说明与 HTTP 联调请求（.http）
│   ├── performance/             压测结果与性能基准
│   └── proposals/               历史 RFC 演进提案
├── seed-images/                 V5 菜单图片与 V6 食堂封面源文件
├── scripts/                     种子图片铺设、食堂刷新与压测脚本
├── src/main/java/com/FoodtimeNeo/
│   ├── FoodTimeNeoApplication.java   @SpringBootApplication + @ConfigurationPropertiesScan
│   ├── api/                     HTTP 入口层（按业务域拆分为 21 个子包，共 69 个 Controller）
│   ├── config/                  运行时装配层（安全链、CORS、Jackson、MyBatis-Plus、校验器）
│   ├── common/                  零业务依赖的跨领域共享底座
│   ├── development/             仅显式本地联调 profile 启用的样例夹具
│   └── <domain>/                业务领域模块（共 29 个顶层业务包）
├── src/main/resources/
│   ├── application*.yml         共享、开发和生产环境配置
│   ├── db/migration/            Flyway 版本化数据库迁移（V1–V63，不可修改历史文件）
│   └── redis/email/             验证码原子操作 Lua 脚本
├── src/test/java/com/FoodtimeNeo/
│   ├── architecture/            零依赖架构守卫测试（ArchitectureGuardTest）
│   ├── integration/             真实 HTTP / PostgreSQL / Redis / SMTP 集成测试（*IT）
│   └── <对应被测包>/             单元测试与 MockMvc 协议测试（镜像主源码包路径）
├── .mvn/、mvnw、mvnw.cmd        Maven Wrapper
├── pom.xml                      依赖与构建
├── compose.yml / compose.prod.yml
└── Dockerfile
```

## 2. 顶层包与职责划分

### 2.1 入口层 `api/`（21 个子包，入度为 0）

| 子包 | 职责 |
| :--- | :--- |
| `api.admin` | 全部 `/api/v1/admin/**` 管理端 Controller（14 个，与 `SecurityConfig` 权限边界对应） |
| `api.auth` | 认证、注册、验证码、重置密码 Controller 及 `AuthExceptionHandler` |
| `api.user` | 当前用户核心资料与账号域 Controller（资料、生命周期、能力、改密、校邮、用户搜索，共 6 个） |
| `api.community` | 社区发帖/互动、置顶、浏览量、编辑及本人食记/收藏 |
| `api.dining` / `api.dish` / `api.search` / `api.recommendation` | 食堂、档口、菜品、价格历史、标签、收藏、搜索与推荐 |
| `api.review` / `api.submission` / `api.media` | 菜品与餐厅/档口评价及本人评价、目录投稿及本人投稿、图片上传与授权读取 |
| `api.follow` / `api.collection` / `api.history` / `api.correction` | 关注关系、收藏夹分组、浏览历史、目录纠错 |
| `api.message` / `api.notice` / `api.notification` / `api.feedback` / `api.safety` | 私信与站内信、公告、提醒偏好与事件、反馈、屏蔽与举报/申诉 |
| `api.system` | 运行探针与客户端版本发布查询（含 `AppReleaseProperties`） |

### 2.2 共享底座 `common/`（出度为 0，不依赖任何业务包或 `config`）

- `common.api`：`ApiResponse`、`PageRequest`、`PageResponse`、`CursorPageResponse`、`MediaReference`
- `common.event`：跨模块领域事件（`SubmissionDiagnoseEvent`）
- `common.exception`：`BusinessException`、`RateLimitedException`、`GlobalExceptionHandler`
- `common.json`：严格反序列化器（`StrictJsonDeserializers`）
- `common.mybatis`：PostgreSQL UUID 类型处理器（`UuidTypeHandler`）
- `common.ratelimit`：共享 Redis Lua 原子限流器（`RedisAttemptLimiter`）
- `common.web`：通用 Web 过滤器、限流封装、统一错误响应写入器、在线追踪接口（`UserPresenceTracker`）及 Web 基础设施配置属性

### 2.3 装配层 `config/`（入度为 0）

- 根目录：Spring Bean 装配（`SecurityConfig`、`WebConfig`、`JacksonConfig`、`MybatisPlusConfig`、`OpenApiConfig`、`PasswordConfig`、`PasswordResetMailConfig`、`SchedulingConfig`）与 `CorsProperties`。
- `config.validation`：启动期跨配置校验（`MailConfigurationValidator`、`ProductionConfigurationValidator`）。
- 各业务模块自有的 `*Properties` 类直接归属对应模块根包（由启动类 `@ConfigurationPropertiesScan` 自动扫描），不再集中堆放于 `config`。

### 2.4 业务领域模块（标准内部骨架）

新增或维护业务模块时，按实际需要建立以下子包（不建空目录）：

```text
<domain>/
├── dto/        # 请求/响应 DTO（小型聚合保留为 <Domain>Dtos；大型聚合按 Requests / Responses 拆分）
├── model/      # 领域枚举、值对象、内部投影（历史模块沿用 entity/）
├── service/    # 业务逻辑、权限校验与事务边界
├── store/      # JdbcTemplate 实现的数据访问类（*Store，标注 @Repository）
├── mapper/     # MyBatis 注解接口（*Mapper，标注 @Mapper；不混放 *Store）
└── *Properties # 模块自有 @ConfigurationProperties
```

复杂模块保留清晰的子能力包：
- `auth/`：`captcha`、`dto`、`reset`、`security`、`service`、`verification`
- `community/`：`dto`、`edit`、`pin`、`service`、`store`
- `dish/`：`dto`、`entity`、`mapper`、`service`、`tag`
- `message/`：`direct`（私信）、`inbox`（站内信）
- `user/`：`dto`、`entity`、`lifecycle`、`mapper`、`service`、`store`
- `catalog/`：`cache`（公共目录只读投影缓存、`CacheBypassable` 跳过契约与 `CatalogResponseAdvice`）

其余领域模块（`admin`、`ai`、`authz`、`collection`、`correction`、`dashboard`、`dining`、`feedback`、`follow`、`history`、`invitation`、`media`、`moderation`、`notice`、`notification`、`pricehistory`、`recommendation`、`review`、`safety`、`search`、`submission`、`venue`）均按标准骨架组织。

## 3. 分层与依赖约束（由 `ArchitectureGuardTest` 守卫）

1. **`api` 隔离持久化**：`api..` 禁止直接依赖 `*.store`、`*.mapper`、`*Store`、`*Mapper` 或 `JdbcTemplate`。
2. **`common` 零反向依赖**：`common..` 禁止依赖 `config`、`api` 或任何业务领域包。
3. **`config` 与 `api` 零入度**：任何业务领域包与 `common` 均不得反向依赖 `config` 或 `api`。
4. **`mapper` 与 `store` 职责分离**：`*.mapper` 仅放 MyBatis `@Mapper` 接口，`JdbcTemplate` 的 `@Repository` 实现统一放入 `*.store`。
5. **禁止新增顶层包双向循环依赖**：
   - `refactor-1` 已消除 `common <-> auth`、`auth <-> config`、`catalog <-> search`、`community <-> search`、`notice <-> notification`、`ai <-> community`、`ai <-> media` 等 7 对双向环，原 20 包巨环缩减为两个 4 包分量。
   - 仅保留 6 对历史深层双向环在白名单中，供后续专题（`refactor-2`）逐步解耦：`ai <-> moderation`、`ai <-> venue`、`auth <-> user`、`community <-> moderation`、`media <-> user`、`moderation <-> venue`。

## 4. 本地文件与版本控制

`target/`、`logs/`、`*.log`、`tmp/`、`.m2/`、`uploads/` 均已被 Git 和 Docker 忽略，不属于源代码结构。正式邮件配置 `config/mail.yml` 与 `.env` 同样不提交；仅保留模板供其他开发者配置。

构建和启动设置见 [配置说明](../ops/configuration.md)，生产镜像与部署见 [部署说明](../ops/deployment.md)，数据库演进规则见 [数据库说明](database.md)，接口文档见 [docs/api](../api/README.md)。
