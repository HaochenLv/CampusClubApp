# Campus Club 当前系统设计

[English](System_Design.en.md) · **简体中文**

第 15 组

Campus Club 把社团活动提交、审核发布、学生报名和后续通知连在一起。学生和教师使用模拟校内账号登录，组织者和审核权限按社团分配。

## 项目整体架构图

```mermaid
flowchart TB
    Student["学生"] --> UserPage["普通页面<br/>Discover、My activities、My clubs"]
    Organiser["组织者"] --> UserPage
    Reviewer["审核人"] --> UserPage
    Admin["管理员"] --> AdminPage["管理页面<br/>Club management"]
    UserPage --> PublicRoutes["Ktor 普通接口<br/>账号、活动、审核、报名、公告"]
    AdminPage --> AdminRoutes["Ktor 管理接口<br/>社团、账号、活动、审计"]
    PublicRoutes --> Repositories["Kotlin 仓储层<br/>权限校验、业务规则和事务"]
    AdminRoutes --> Repositories
    Reminders["后台提醒任务"] --> Repositories
    Repositories --> Database[("SQLite<br/>campus_club.db")]
```

普通页面和管理页面各自维护登录会话。后台任务读取到期提醒并写入站内通知。

## 页面和权限

| 使用角色 | 页面入口 | 主要操作 |
| --- | --- | --- |
| 学生 | **Discover**、**My activities** | 按活动名称搜索、查看详情、报名、退出、查看报名历史和设置提醒 |
| 组织者 | **My clubs → Open club** | 保存或删除草稿、提交审核、查看参与名单、提议修改、取消或删除已发布活动 |
| 审核人 | **My clubs → Pending reviews** | 比较版本，批准发布、退回修改或拒绝，查看审核历史 |
| 管理员 | **All clubs → Manage**、**Activity overview** | 创建或停用社团、管理人员和账号、删除活动和公告，查看审计记录 |

所有登录用户都可以查看公告。组织者可发布或删除本社团公告，管理员可删除各社团公告。

## 代码结构

| 层 | 代码位置 | 负责内容 |
| --- | --- | --- |
| 页面和交互 | [`src/main/resources/web/`](../src/main/resources/web/) | HTML、CSS 和 JavaScript 渲染表单与列表，发出请求并显示结果 |
| 接口和会话 | [`Application.kt`](../src/main/kotlin/com/campusclub/Application.kt)、`auth/`、`admin/` 和各功能路由 | 普通页面与管理员使用各自的会话。受保护接口检查登录状态和账号权限 |
| 业务与存储 | [`data/`](../src/main/kotlin/com/campusclub/data/) | 校验活动、保存审批决定、计算余量、管理报名记录和 SQLite 数据结构 |
| 通知 | [`notifications/`](../src/main/kotlin/com/campusclub/notifications/) | 处理个人消息、确认状态和到期提醒 |

## 一条活动怎么流转

1. 组织者填写活动介绍、场地、参与要求、人数和时间。草稿可以先保存。提交时，服务端校验必填项和各时间的先后顺序。
2. 审核人在队列中查看已提交版本。退回和拒绝需要理由。退回后，组织者可以在保留审核意见的基础上另存一版再提交。
3. 批准时，系统一起保存审核决定并更新公开版本。学生从 **Discover** 找到活动并直接报名。服务端在同一个数据库事务内校验报名时间、容量和重复报名。
4. 已发布活动需要修改时，组织者提交新版本。在新版本获批前，学生继续看到已发布内容。批准时如果新容量容得下现有报名，保留名额。如果名额不足，活动设置新的未来报名开放时间后可开启下一轮，旧报名留档。
5. 取消活动会关闭报名，并向已经报名的学生发送取消通知。删除会把活动移出管理列表，相关报名和审核记录仍可查询。

已报名学生可以设置活动前的站内提醒。提醒到期时，系统用最新批准的活动时间和地点生成消息。退出报名、取消活动或结束旧报名轮次时会清除对应提醒。

## 数据库 ER 图

### 活动、审核与报名

```mermaid
erDiagram
    CLUBS ||--o{ ACTIVITIES : "组织"
    ACTIVITIES ||--o{ ACTIVITY_VERSIONS : "保存版本"
    ACTIVITY_VERSIONS ||--o| REVIEW_DECISIONS : "记录决定"
    APP_USERS ||--o{ REVIEW_DECISIONS : "审核"
    ACTIVITIES ||--o{ REGISTRATION_ROUNDS : "开启轮次"
    REGISTRATION_ROUNDS ||--o{ REGISTRATIONS : "包含报名"
    APP_USERS ||--o{ REGISTRATIONS : "报名"
    REGISTRATIONS ||--o| ACTIVITY_REMINDERS : "设置提醒"
```

### 账号、公告与审计

```mermaid
erDiagram
    UNIVERSITY_IDENTITIES ||--o| APP_USERS : "绑定账号"
    APP_USERS ||--o{ CLUB_ROLES : "持有角色"
    CLUBS ||--o{ CLUB_ROLES : "授权"
    CLUBS ||--o{ CLUB_ANNOUNCEMENTS : "发布公告"
    APP_USERS ||--o{ CLUB_ANNOUNCEMENTS : "撰写"
    ACTIVITIES ||--o{ NOTIFICATIONS : "关联活动"
    APP_USERS ||--o{ NOTIFICATIONS : "接收"
    NOTIFICATIONS ||--o| EMAIL_OUTBOX : "关联投递记录"
    ADMIN_CREDENTIALS ||--o{ AUDIT_LOGS : "记录管理操作"
```

| 数据 | 关键约束 |
| --- | --- |
| 社团权限 | `club_roles` 用社团、用户和角色的组合标识一条授权 |
| 已发布活动 | `activities.published_version_id` 指向当前公开版本，每个活动版本最多有一条审核决定 |
| 报名轮次与历史 | `registration_rounds` 用活动编号和轮次号标识，报名引用对应轮次。每个学生对同一个活动最多有一条有效报名 |
| 活动提醒 | `activity_reminders` 按报名记录保存到期时间，有效报名状态结束时清除提醒 |

## 如何验证

运行 `./gradlew test` 检查登录和权限、活动审批、并发报名、通知和数据保留。浏览器中打开相关列表时，会每 10 秒检查更新，切回页面也会检查。测试结果和四角色操作步骤见[功能验收记录](LAN_Acceptance.md)。
