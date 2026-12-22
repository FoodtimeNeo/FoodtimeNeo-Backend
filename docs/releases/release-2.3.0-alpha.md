# v2.3.0α 测试版发布说明

展示版本 `v2.3.0α`；npm／Maven 内部版本 `2.3.0-alpha`；Android `versionName=2.3.0α`、`versionCode=43`。这是测试版，正式用户可选择升级或稍后更新，不强制升级；GitHub 标为 prerelease，不替换 latest 正式发布。

## 变更概要

- **社区发帖与单选投票（Flyway V64）**：新增 `V64__community_post_polls.sql`，支持发帖附带单选投票（2–6 个选项），审核通过后锁定投票内容，投票后不可改投；新增 `/api/v1/community/posts/{id}/poll/vote`。
- **作者主页、双向拉黑与用户举报（Flyway V65）**：支持点击 `@作者` 或头像进入作者主页（查看公开食记、关注、私信），双向拉黑拦截访问并提示「该用户拒绝了你的访问」；`V65__report_target_user.sql` 扩展内容举报目标支持 `user`。
- **实时私信 WebSocket 与公告 SSE 渐进推送（Flyway V66–V67）**：私信接入 `/api/v1/ws/direct-messages` 双向 WebSocket 并附带消息时间戳；公告从轮询改为 `/api/v1/users/me/notices/stream` 单向 SSE，结合服务器负载指标分批次渐进分发，支持过期自动隐藏、管理员即时撤回/召回、作为模板复用为新公告，以及修改已发布公告时由管理员确认是否刷新弹窗状态（`V67__notice_popup_revision.sql`）。
- **个人计数聚合接口与会话缓存优化**：新增 `GET /api/v1/users/me/profile/counts` 一次性聚合个人面板与未读红点计数；已公开社区图片私有会话缓存调整为 60 分钟，降低数据库重复查询负载。

## 部署说明

- 合入 `main` 后由 `Backend Deploy` 自动测试、打包并部署；服务启动时按顺序应用新增迁移 V64–V67，不修改既有 V1–V63 迁移。
- 须先于或同步于 Web 与 Android `v2.3.0α` 完成部署；测试版应用内升级提示配置参考 `release-v2.3.0-alpha.env.example`（面向用户的简洁分行文案，不含底层技术实现术语）。
