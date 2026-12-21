# FoodTimeNeo Backend

当前版本 **2.3.0α（测试版）**。本版说明见 [2.3.0α 测试版发布说明](docs/releases/release-2.3.0-alpha.md)，历史发布范围与部署要求见 [2.1.5 正式版发布说明](docs/releases/release-2.1.5.md)，管理删除接口与权限见 [社区管理](docs/modules/community-management.md)。

校园食堂菜品展示与点评平台的后端项目。提供账号认证、会话与改密、三级目录、详情与图册、个人资料、评论与实时评分、图片上传、菜品/档口/图片投稿与个人记录、管理审核及日志、目录维护、违规评论删除和平台管理员的用户管理。三端接入的历史验证见各仓库验收文档；正式邮箱投递暂按用户要求跳过。完整文档入口见 [文档导航](docs/README.md)。

## 技术栈

| 组件 | 版本 / 用途 |
| --- | --- |
| Java | 21 LTS；编译目标固定为 21 |
| Spring Boot | 4.1.1，Spring MVC |
| Spring Security | 由Spring Boot管理；CSRF、安全过滤链、密码验证和会话身份 |
| Spring Session Redis | 由Spring Boot管理；Redis服务端会话、HttpOnly Cookie |
| 邮件 | spring-boot-starter-mail，版本由Spring Boot管理；SMTP发送注册验证码 |
| Maven | Wrapper 固定为 3.9.16 |
| MyBatis-Plus | 3.5.17，使用 Boot 4 starter；PostgreSQL 分页，上限 100 条 |
| PostgreSQL | Compose 使用 17-alpine；JDBC 驱动由 Spring Boot 管理 |
| Redis | Compose 使用 7.4-alpine；Lettuce + 连接池，提供 StringRedisTemplate |
| Flyway | 由 Spring Boot 管理；使用独立 `foodtime` schema |
| API 文档 | springdoc-openapi 3.1.1 + Swagger UI；仅开发环境启用 |
| 测试 | JUnit、MockMvc、AssertJ；真实依赖测试通过 integration profile 单独运行 |

Spring Boot管理通用依赖版本；Tomcat与Jackson使用已验证的安全补丁覆盖，具体版本见pom.xml。

## 本地启动（PowerShell）

前提：安装 JDK 21，设置 `JAVA_HOME`；安装并启动 Docker Desktop，选择 Linux 容器。

在本 Backend 目录运行：

```powershell
Copy-Item .env.example .env
docker compose up -d --wait
.\scripts\place-seed-images.ps1
.\mvnw.cmd spring-boot:run
```

已有 PostgreSQL / Redis 时，可以跳过 Compose，编辑 `.env` 指向对应服务。数据库需要事先创建，数据库账号需要有 `foodtime` schema 的创建权限及迁移所需的 DDL 权限。

当前迁移到 **V47**。帖子浏览量与计数规则见 [模块说明](docs/modules/community-post-views.md)。餐厅与档口独立点评见 [模块说明](docs/modules/venue-reviews.md)。种子目录和媒体引用由 Flyway 写入，图片还需单独铺入实际上传目录，详见 [种子数据与图片部署](docs/ops/seed-data.md)。

`.env` 通过 Spring Config Import 加载，也由 Compose 读取；启动时工作目录必须为本 Backend 目录。文件使用 UTF-8 的 `KEY=value` 格式，不加 `export` 或引号。示例仅包含本地开发凭据，真实配置不会进入 Git。复杂密码和生产凭据建议由系统环境变量或部署平台注入。

首次运行 Wrapper 需要下载 Maven 与依赖。已安装 Maven 3.9+ 时，也可将 `.\mvnw.cmd` 替换为 `mvn`。Linux/macOS 使用 `bash ./mvnw`。

如果本机端口已占用，修改 `.env` 中 `POSTGRES_PORT` 并同步修改 `DB_URL`；修改 `REDIS_PORT` 会同时改变本地容器映射与应用连接端口。

| 地址 | 用途 |
| --- | --- |
| `http://localhost:8080/api/v1/system/ping` | HTTP 服务检查；不代表数据库和 Redis 可用 |
| `http://localhost:8080/actuator/health` | 汇总健康状态 |
| `http://localhost:8080/actuator/health/liveness` | 应用存活状态 |
| `http://localhost:8080/actuator/health/readiness` | 就绪状态，包含 PostgreSQL 与 Redis |
| `http://localhost:8080/swagger-ui.html` | 开发环境交互式 API 文档 |
| `http://localhost:8080/v3/api-docs` | 开发环境 OpenAPI JSON |

停止本地容器：`docker compose down`。命名数据卷会保留，再次启动仍使用原数据。修改数据库初始用户名、密码或库名不会自动修改已有数据卷中的数据库。

## 构建与测试

```powershell
# 无需数据库和 Redis：编译、接口与跨域测试、打包
.\mvnw.cmd clean verify

# 需要已启动的本地 PostgreSQL 和 Redis：完整应用启动、Flyway、数据库与 Redis 联通验证
docker compose up -d --wait
.\mvnw.cmd -Pintegration verify

# 运行打包产物；从 Backend 目录执行以加载 .env
java -jar target/foodtime-neo-backend.jar
```

`InfrastructureIT` 使用当前配置指向的服务，执行 schema 迁移并读写带随机后缀、30 秒 TTL 的 Redis 测试键，结束后删除该键。数据库约束测试在事务中写入随机 ID 的样本并回滚；实时统计测试随正式点评变化验证并回滚。请使用开发或专用测试数据库。普通 `verify` 不执行这组测试；显式开启 integration 时，连接失败会导致构建失败，不静默跳过。

`RegistrationIT` 通过真实 HTTP 请求检查注册、哈希存储、默认角色与昵称、重复邮箱和并发请求，并检查 OpenAPI 文档。它只创建随机数字邮箱的测试账号，测试结束后删除这些账号。

注册测试还使用仅监听127.0.0.1的SMTP服务和独立Redis命名空间，验证6位邮件验证码、15分钟TTL、重发/发送配额、错误尝试、SMTP失败和并发校验。不会向外部邮箱发信，结束后只清理本轮测试数据。

`LoginIT` 使用真实HTTP和独立Redis命名空间验证登录、Cookie/CSRF、会话替换与注销、到期、账号禁用、密码变更、权限更新和原子限流。结束时只删除本轮测试账号及命名空间内的Redis键。

`PasswordChangeIT` 验证旧密码、新密码哈希、当前及其他设备会话失效、条件更新、并发冲突、用户/IP限流和OpenAPI契约；只清理本轮测试账号和Redis键。测试JVM在启动时加载Mockito代理，避免Java 21动态附加代理的权限问题；该设置只影响Surefire/Failsafe测试，不进入应用启动参数。

`DiningHallListIT` 验证登录要求、启用食堂过滤、稳定排序、可空字段、状态变更和OpenAPI契约；只清理测试创建的账号、食堂及独立Redis命名空间，不修改已有业务数据。

`StallListIT` 验证档口所属食堂、父食堂和档口状态过滤、404与空数组区别、排序、可空字段及OpenAPI契约；清理时先删除本轮档口，再删除本轮食堂和账号，保留已有业务数据。

`StallDishListIT` 验证菜品所属档口、食堂/档口/菜品三级状态过滤、404与空数组区别、稳定排序、价格精度、数据变更及OpenAPI契约；清理时依次删除本轮菜品、档口、食堂和账号及独立Redis命名空间，保留已有业务数据。

## 项目文档

| 内容 | 文档 |
| --- | --- |
| 目录、分层职责与测试组织 | [项目目录与职责](docs/architecture/architecture.md) |
| 环境、连接、CORS与运行配置 | [配置说明](docs/ops/configuration.md) |
| 数据库表、迁移与评分汇总 | [数据库说明](docs/architecture/database.md) |
| 当前数据库字段、约束与业务规则 | [数据库设计](docs/architecture/database-design.md) |
| 现有接口与数据库设计的核查结果 | [数据库设计核查](docs/architecture/database-design-audit.md) |
| 生产环境与容器运行 | [部署说明](docs/ops/deployment.md) |
| GitHub Actions 检查与发布范围 | [CI/CD](docs/ops/ci-cd.md) |
| 登录、注册与邮箱验证码 | [接口文档](docs/api/README.md) |
| 认证完整调用顺序 | [HTTP联调请求](docs/api/auth.http) |
| 修改密码与重新登录 | [修改密码接口](docs/api/user/password.md) |
| 食堂列表与展示规则 | [食堂列表接口](docs/api/dining/list.md) |
| 食堂下档口与父级状态规则 | [档口列表接口](docs/api/dining/stalls.md) |
| 档口下菜品、价格与父级状态规则 | [菜品列表接口](docs/api/dish/list.md) |
| 菜品基础信息与所属关系 | [菜品基础详情](docs/api/dish/detail.md) |
| 已审核图片及分页 | [菜品图册](docs/api/dish/images.md) |
| 点评/回复点赞、游标回复与个人记录 | [点评互动接口](docs/api/dish/review-interactions.md) |
| 当前用户的评论审核历史 | [我的评论审核记录](docs/api/user/review-submissions.md) |
| 当前用户的菜品提交内容与状态 | [我的菜品提交](docs/api/user/dish-submissions.md) |
| 个人记录联调请求 | [提交记录联调](docs/api/submissions.http) |

HTTP入口统一位于 `src/main/java/com/FoodtimeNeo/api`，业务逻辑按 `auth`、`user`、`dish` 领域组织。注册需邮箱验证码，登录使用Redis会话和HttpOnly Cookie，默认7天到期。邮件配置模板为 [config/mail.example.yml](config/mail.example.yml)，正式配置填写与启用方式见 [邮箱验证码](docs/api/auth/email-verification.md#邮箱配置)。

统一搜索：菜品按档口分组，笔记支持关联食堂筛选；紧凑布局、横滑续载及距离配置见 [统一搜索](docs/modules/unified-search.md)。V62 新增多维菜品标签、单份预算筛选与高自由度精准选餐推荐，详见 [精准选餐与多维标签](docs/modules/smart-recommender.md)。真实食堂坐标待采集，本版包含上述统一搜索与精准选餐功能。
