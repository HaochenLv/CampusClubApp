# Campus Club Activity Management System

**System Design V1.0 · 设计基线（供讨论与增量开发）**  
**项目类型：** COMP2850 Software Engineering 课程项目  
**更新时间：** 2026-10-27  
**状态：** 设计草案；尚未开始编码，也不代表所有功能必须在第一版完成。

## 1. 目标与范围

Campus Club 是面向学生、教师、社团组织者和审核人的校园活动管理 Web App。系统允许在 iPhone、Android 和桌面浏览器中使用；由运行在 MacBook Air M4 上的 Kotlin/Ktor 服务器统一处理业务和保存数据。最高管理员在 MacBook 的本机管理后台操作。

设计目标：**真实可运行、权限明确、数据一致、容易演示、方便一步步开发**。规模假设为少量演示用户和少量社团，暂不追求高可用、大并发或真实学校系统接入。

**当前明确不做：** 原生 iOS/Android App、二维码报名、活动开始前的定时提醒、候补名单、客户端数据库、真实校园认证对接。QR 功能可以以后通过活动固定链接扩展。

### 1.1 与原有 15 条 User Stories 的关系

| 原始故事 | 设计处理 | 说明 |
|---|---|---|
| US01 活动查找 | 保留 | 浏览、搜索、按日期筛选；仅展示已审核发布的活动 |
| US02 扫码报名 | 修改 | 第一版改为从活动详情直接点击报名；二维码以后再做 |
| US03 已报名活动 | 保留 | 当前有效报名和活动最新批准信息 |
| US04 活动提醒 | 暂缓 | 不做课前/活动前自主提醒；保留重要事件通知 |
| US05 草稿与提交 | 保留 | Organiser 保存草稿后提交审核 |
| US06 处理审核反馈 | 保留 | 修改、重新提交，保留历史版本 |
| US07 报名统计 | 保留 | 查看本社团活动报名人数、学生姓名及编号 |
| US08 发布后修改 | 扩展 | 几乎所有活动字段可变更，修改版本重新审核 |
| US09 取消活动 | 保留 | Organiser 直接取消，无须 Reviewer 再审核 |
| US10 待审核队列 | 保留 | Reviewer 仅看所属社团的待办 |
| US11 审核决定 | 保留 | Approve / Request Changes / Reject |
| US12 版本对比 | 保留 | 比较旧版、新版和审核意见 |
| US13 查找账号 | 调整 | Super Admin 查询模拟身份及应用账号 |
| US14 社团权限变更 | 保留 | 按社团授予或撤销 Organiser / Reviewer |
| US15 暂停恢复访问 | 保留 | 控制 Campus Club 访问，不改变模拟学校账号 |

> 本文是原有 User Stories 的**后续设计修订**，不是对课程原始要求的替代。提交课程作业前需与组员确认变更，并按老师的评分要求保留必要功能。

## 2. 用户、账户与授权

### 2.1 三类身份、两层权限

- **Student（身份）**：模拟学号登录；身份资料包括姓名、学院、年级、专业、电话、学校邮箱。
- **Teacher（身份）**：模拟工号登录；身份资料包括姓名、所属部门、职称/级别、电话、学校邮箱。
- **Super Admin（独立管理账号）**：仅系统拥有者使用；从本机专用管理入口登录，不允许公开注册。

身份认证与业务授权分开。模拟学校身份表负责核对**演示账号与演示密码**；Campus Club 负责账号是否可用及在某个社团拥有的角色。**禁止收集或使用真实学校统一认证密码。**

普通学生无需成为社团成员即可报名公开活动。学生和教师均可被授予 Organiser 或 Reviewer 角色，也可以在多个社团拥有这些角色。Organiser 和 Reviewer 权限只对所关联的社团生效。默认 Student/Teacher 身份并不自动获得社团管理权限。

### 2.2 Super Admin 管理

仅 Super Admin 可以：创建社团、停用或启用社团、分配及撤销社团权限、暂停/恢复应用账号、查看全部活动和用户状态。一个最高管理员足够；初始管理员账号由本机初始化脚本创建，而非在线申请。

**重要部署约束：** 管理后台和专用管理 API 仅绑定 `127.0.0.1` 的独立监听入口；公网 HTTPS 隧道**只转发普通用户入口**。不能仅依靠隐藏 `/admin` 页面实现隔离。管理后台仍须身份认证和审计记录。

## 3. 系统总体架构

```mermaid
flowchart TB
    U[手机 / 桌面浏览器\n响应式 Web App / PWA] -->|HTTPS| T[公网入口\nCloudflare Tunnel]
    T --> P[Ktor 普通用户接口\n身份、活动、审核、报名]
    A[MacBook 本机浏览器\nSuper Admin Dashboard] -->|127.0.0.1 本机访问| M[Ktor 本机管理员接口]
    P --> S[(SQLite\ncampus_club.db)]
    M --> S
    P --> E[邮件发送模块\nSMTP / 邮件服务]
```

技术边界：**前端只展示与发送请求；Ktor 做全部鉴权和业务判断；SQLite 是唯一权威数据源。** 客户端不保存持久化业务数据库。浏览器可以使用必要的 Cookie 与静态资源缓存，但不能把它当成业务事实来源。

公网访问与邮件发送依赖 MacBook 持续运行、网络可用；课程演示不承诺 24×7 可用。

## 4. 社团与角色（Club Management）

1. 仅 Super Admin 创建社团，指定初始 Organiser 和 Reviewer。
2. 一个社团可以有**多名 Organiser**，彼此权限相同；都能管理本社团活动，但不能自行授权其他人。
3. 一个社团可以有**多名 Reviewer**。同一份审核申请由最先成功提交决定的一名 Reviewer完成；其他人不能覆盖该决定。
4. Super Admin 可停用社团。停用后不能发布或接受新的活动申请；**尚未开始的活动自动取消**，待审核申请失效，学生得到重要通知。既有历史保留。
5. 重新启用社团不会自动恢复已取消活动。已经开始的活动暂不自动取消，属于当前设计默认规则。

## 5. 活动状态与审核状态

### 5.1 活动对用户显示的状态

```mermaid
stateDiagram-v2
    [*] --> Draft
    Draft --> PendingReview: 提交新活动
    PendingReview --> Draft: 要求修改后修订
    PendingReview --> NotOpen: 审核通过且未到报名开始
    PendingReview --> Open: 审核通过且报名正在进行
    NotOpen --> Open: 到报名开始时间
    Open --> Closed: 到报名截止时间
    Closed --> Completed: 到活动结束时间
    NotOpen --> Cancelled: 取消
    Open --> Cancelled: 取消
    Closed --> Cancelled: 取消
```

- `Not Open / Open / Closed / Completed` 是**展示状态**：由已批准版本、当前时间和取消标志推导，无需靠定时作业修改状态列。
- `Draft / Pending Review / Changes Requested / Rejected / Approved` 属于**版本审核流程**，不是全部写进一个活动状态字段。
- 已批准的旧版本在修改申请审核期间继续对外生效；新版本获批才替换。一个活动同一时刻至多有一个待审核修改版本。
- 审核版本提交后不可直接修改；要求修改后创建下一版。审核结果和评语保留。
- 组织者可直接取消活动，必须填写理由、二次确认；取消后不自动恢复，历史可查。

### 5.2 活动字段

每个获批准的版本保存：标题、描述、活动开始/结束时间、地点、参加要求、最大人数、报名开始/截止时间。必须满足：**报名开始 < 报名截止 < 活动开始 < 活动结束**。活动 ID 和所属社团不可通过“编辑活动版本”改变。二维码尚未实现，但活动使用稳定 URL（如 `/activities/101`）。

### 5.3 审核冲突与数据一致性

老师批准时，服务器重新检查活动是否仍有效、社团是否 Active、版本是否仍 Pending、活动日期与报名限制是否合理。同一版本的最终审核操作必须是原子性的，**先提交成功者生效**，后续请求收到已处理错误，而不是覆盖决定。

## 6. 报名与退出（Registration）

### 6.1 基本规则

- 只有已发布、未取消，且 `报名开始 <= 当前时间 < 报名截止`、容量有余的活动可报名。
- 一个学生在当前报名轮次只有一条**有效报名**；重复点击不会重复占位。
- 满员显示 `Fully Booked`，**不设置候补名单**。
- 学生仅能在报名截止前自行退出；退出立即释放名额，可在窗口内再次报名。
- 截止后禁止新报名和自主退出；组织者仍可查看报名记录。
- 并发争抢最后一个名额时，必须通过 SQLite 事务/唯一约束确保最多一人成功。

### 6.2 容量减少与重新报名

| 例子 | 处理方式 |
|---|---|
| 已报名 25 人，容量 30 → 50 | 保留旧报名，新增名额 |
| 已报名 25 人，容量 30 → 28 | 保留旧报名 |
| 已报名 25 人，容量 30 → 20 | 审核通过后结束旧轮次；旧报名标记 Superseded；通知学生；按新的公开开始时间重新报名 |
| 修改活动时间/地点/描述 | 不重新报名；批准后更新公开信息，必要时通知 |

**只有新容量低于审核批准当时的有效报名数**才开启新报名轮次；重新报名时不保证原报名者保留名额。重新开放前须有一个未来可用的报名开始时间，保证通知有机会送达。旧报名历史不可物理删除。

### 6.3 报名记录的独立状态

`Registered`（有效） / `Withdrawn`（主动退出） / `Superseded`（旧轮次失效） / `Cancelled`（活动取消关联失效）。

`Not Registered` 是“当前没有有效记录”的界面状态；`Completed` 是活动状态，不会覆盖原报名是否成功的事实。

## 7. 通知与邮件

1. **重要事件**（活动取消、时间/地点等重大变更、重新报名、审核结果）生成面向相关用户的站内通知，可选同步发送邮件。
2. 用户登录后，未确认的通知置顶显示；点击 `I Understand` 后**仅对该用户隐藏**，并记录确认时间。服务器仍保存历史。
3. 通过 `email_outbox` 记录待发送邮件及重试情况；邮件发送失败不应使活动取消或审核事务回滚。
4. 不做“活动开始前 1 小时/1 天提醒”，也暂不做 Web Push。
5. 演示邮件使用经所有者许可的测试邮箱；模拟身份资料里的学校邮箱**不意味着已经验证邮箱本人所有权**。真实邮件发送前需配置可用的邮件服务和授权凭证。

## 8. 数据模型（逻辑 ER）

```mermaid
erDiagram
    UNIVERSITY_IDENTITIES ||--o| APP_USERS : corresponds_to
    APP_USERS ||--o{ CLUB_ROLES : granted
    CLUBS ||--o{ CLUB_ROLES : scoped_to
    CLUBS ||--o{ ACTIVITIES : owns
    ACTIVITIES ||--o{ ACTIVITY_VERSIONS : has
    ACTIVITY_VERSIONS ||--o| REVIEW_DECISIONS : gets
    ACTIVITIES ||--o{ REGISTRATION_ROUNDS : holds
    REGISTRATION_ROUNDS ||--o{ REGISTRATIONS : includes
    APP_USERS ||--o{ REGISTRATIONS : makes
    APP_USERS ||--o{ NOTIFICATIONS : receives
    NOTIFICATIONS ||--o| EMAIL_OUTBOX : may_send
```

### 8.1 表与关键字段（建议）

| 表 | 关键字段 / 约束 |
|---|---|
| `university_identities` | `id`, `account_type`, `campus_number`, `full_name`, `college/department`, `grade/major/title`, `phone`, `email`, `password_hash`; `(account_type, campus_number)` 唯一 |
| `app_users` | `id`, `identity_id` 唯一 FK, `status`（Active/Suspended） |
| `clubs` | `id`, `name`, `description`, `status`（Active/Inactive） |
| `club_roles` | `club_id`, `user_id`, `role`（Organiser/Reviewer）；三元组唯一；Student 和 Teacher 均可获得任一角色 |
| `activities` | `id`, `club_id`, `published_version_id`（可空）, `lifecycle_status`（Active/Cancelled）, `cancel_reason`, `cancelled_at` |
| `activity_versions` | `id`, `activity_id`, `version_no`, 活动完整字段快照、`review_status`、`created_by` |
| `review_decisions` | `id`, `version_id` 唯一, `reviewer_id`, `decision`, `comment`, `decided_at` |
| `registration_rounds` | `id`, `activity_id`, `round_no`, `status`, `capacity`, `opens_at`, `closes_at`; 每活动最多一个当前有效轮次 |
| `registrations` | `id`, `round_id`, `student_id`, `status`, `registered_at`, `withdrawn_at`; 每轮每用户最多一条有效报名 |
| `notifications` | `id`, `user_id`, `type`, `message`, `created_at`, `acknowledged_at` |
| `email_outbox` | `id`, `notification_id`, `recipient`, `delivery_status`, `attempts`, `last_error` |
| `audit_logs` | `id`, `actor`, `action`, `target`, `timestamp`, `details` |
| `admin_credentials` | 本机管理员认证信息（凭据哈希、状态），不接入公开账号流程 |

**技术实现注意：** SQLite 连接须启用 Foreign Keys；使用事务、唯一/部分唯一索引和必要检查约束。真实登录会话可先用服务端 Session 表或等价机制，其具体存储在实现认证功能时再决定，不在此版提前锁定。

## 9. API 合同草案

所有普通用户接口在 `/api/v1` 下；普通用户只可操作自己的报名及获授权社团。API 是**计划**，不是已经实现的接口。

| 方法及路径 | 使用者 / 目的 |
|---|---|
| `POST /auth/login`, `POST /auth/logout` | 使用模拟学生/教师身份登录、退出 |
| `GET /users/me` | 当前身份、账户状态及社团角色 |
| `GET /clubs` | 列出可查看社团 |
| `GET /activities`, `GET /activities/{id}` | 已批准的活动列表、详情及可报名状态 |
| `POST /activities` | Organiser 新建本社团活动草稿 |
| `POST /activities/{id}/submit` | Organiser 提交草稿或修订版本 |
| `POST /activities/{id}/versions` | Organiser 创建修改版本 |
| `POST /activities/{id}/cancel` | Organiser 取消活动并填写原因 |
| `GET /reviews/pending` | Reviewer 查看所属社团待审核版本 |
| `POST /reviews/{versionId}/decision` | Reviewer 审批单一版本 |
| `POST /activities/{id}/registrations` | Student 报名当前轮次 |
| `GET /registrations/me`, `POST /registrations/{id}/withdraw` | Student 查看/退出自己的报名 |
| `GET /notifications/me`, `POST /notifications/{id}/acknowledge` | 当前用户查看并确认通知 |

Super Admin 使用**本机独立入口**的 `/admin/api/...` 管理 clubs、roles、users、activities。具体 REST 参数、响应状态码和页面交互，在实现该模块之前分别冻结，避免一次性写完几十个接口。

## 10. 非功能约束与验收重点

- **权限：** 服务端每次请求都检查身份、账号状态、社团范围；隐藏前端按钮不足以形成权限边界。
- **认证：** 不使用真实校园账号密码。演示账号密码存哈希；正式 HTTPS 会话采用 Secure/HttpOnly Cookie，修改操作有 CSRF 防护或同等校验。
- **一致性：** 审核冲突、超额报名、社团停用和活动取消均以数据库事务保证原子结果。
- **可追溯：** 不硬删除重要审核/报名/通知历史；记录操作人、时间及原因。
- **隐私：** Organiser 仅查看本社团活动必要的报名信息；不向其他用户暴露电话、邮箱及密码信息。
- **运维：** MacBook 断网或休眠，动态功能可能不可用。定期备份 SQLite，不把密码和邮件服务密钥提交到 Git。
- **易用性：** 移动端响应式布局；状态信息用清楚的文字说明失败原因（满员、未开放、截止、无权限等）。

## 11. 增量开发计划（每一步都可运行、可验收）

**开发工作法：** ChatGPT 与用户先确认本轮功能及验收标准 → Codex 只实现本轮 → 本机运行/测试 → 阅读关键代码 → Git Commit → 进入下一轮。绝不一次性生成完整系统。

| 阶段 | 当轮只做什么 | 通过标准 |
|---|---|---|
| M0 仓库与 Ktor 起步 | Gradle/Ktor 项目、`GET /health`、测试、README | 本地 HTTP 200，自动化测试通过 |
| M1 模拟身份与登录 | 少量演示学生/教师、登录退出、`GET /users/me` | 不同测试账号被识别；无权限请求被拒绝 |
| M2 社团和角色 | 本机管理员登录、创建社团、分配 Organiser/Reviewer | 管理员与普通公网接口物理隔离；按社团授权有效 |
| M3 活动草稿与审核 | Organiser 草稿提交、Reviewer 审核、已发布活动列表 | 完成“发布 → 审核 → 浏览”的第一条纵向闭环 |
| M4 报名与退出 | 时间窗口、容量、重复报名、退出、My Activities | 两人抢最后名额只有一个成功；重启后记录保留 |
| M5 修改、取消与轮次 | 版本对比、修改重审、取消、容量不足重报名 | 旧版审核前有效；旧轮次保留；通知触发正确 |
| M6 消息与邮件 | 置顶已读、邮件队列、测试邮件 | 登录可见未读；确认后隐藏；邮件故障不影响核心操作 |
| M7 移动端与部署 | 响应式 UI、PWA 基础、Tunnel、公网安全检查 | iPhone 和 Android 浏览器跨网络访问同一系统 |
| M8 课程验收 | 角色联动演示、测试报告、需求映射 | 每个已承诺的故事有测试证据，明确暂缓故事 |

**推荐近期只开始 M0。** M0 完成前不引入 SQLite 业务表、账号 UI 或管理员后台。M0 完成后再讨论 M1 的数据库和 API 实现细节。

## 12. 保留的设计问题（编码到对应模块时再解决）

1. **老师的课程要求：** 是否必须完整实现原始 15 条故事？取消 US04、暂缓二维码需在团队范围内说明并获确认。
2. **模拟身份数据：** 具体有多少测试学生/教师、各用什么演示编号；必须避免使用真实校园密码。
3. **邮件服务：** 选择 SMTP 或邮件 API、演示用发送地址和授权方式；发送能力在 M6 再接入。
4. **已批准修改的时效：** 当活动临近开始、修改了时间或窗口时，校验细则需要单独写测试。
5. **部署限制：** 管理端与公网入口采用不同监听端口及白名单，M2/M7 阶段验证不能从外网打开管理 API。
6. **社团停用细节：** 正在进行的活动默认不自动取消，作为可调整的项目决策。

---

**结论：** V1.0 是可执行的设计基线，而不是一次性全部开发清单。先做小而完整的纵向功能，再逐步扩展。每轮 Codex 的范围必须由本文件和当轮验收条件共同约束。
