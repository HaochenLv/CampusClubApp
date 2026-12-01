# Campus Club 校园社团活动管理

[English](README.md) · **简体中文**

Campus Club 是第 15 组的软件工程课程项目，给校园社团提供一个从提交活动、审核发布到学生报名的网站。

## 项目功能

| 使用角色 | 可以做什么 |
| --- | --- |
| 学生 | 在 **Discover** 按活动名称搜索，打开详情、直接报名。在截止前可以退出报名，也可以在 **My activities** 查看报名记录和设置提醒。 |
| 社团组织者 | 保存或删除草稿、提交审核、查参与名单。已发布的活动可提议修改、取消或删除。组织者也可以管理本社团公告。 |
| 审核人 | 看待审活动和版本差异，选择批准发布、退回修改或拒绝。以往的决定可在 **Review history** 查看。 |
| 管理员 | 创建社团、分配角色和管理账号权限。点 **All clubs → Manage** 进入某个社团管理活动，也可处理公告和查看操作记录。 |

组织者和审核人的权限按社团分配。修改稿审核期间，学生仍能看到已发布版本。取消活动后，系统停止报名，通知已报名学生并保留历史。公告对所有已登录的用户可见，活动列表、待审队列和报名人数会自动更新。

## 第 15 组成员分工

| 成员 | 主责 | 协作事项 |
| --- | --- | --- |
| **Haochen Lv** | 登录与会话、活动信息校验、提交与审核流程 | 项目协调、GitHub 仓库管理和会议记录 |
| **Sicheng Huang** | SQLite 存储、报名和退出规则、名额和截止时间校验、提醒数据 | 数据结构、重复报名检查与重启后数据验证 |
| **Han Luo** | 学生端活动浏览、标题搜索、详情、报名和 **My activities** | 界面规范和本地图片资源 |
| **Yusong Chen** | 组织者端草稿、提交、修改、取消和参与名单 | 交叉测试、测试证据、Wiki 内容和演示说明 |

Haochen 和 Yusong 一起测试草稿到发布的流程。Sicheng 和 Han 一起测试报名、报名历史和提醒。

## 启动与演示

在项目目录用 **JDK 21** 运行：

```sh
./gradlew initAdmin
./gradlew run
```

Mac 桌面测试版也可以双击 **启动 Campus Club.command**，并保持终端窗口打开。

| 页面 | 本机入口 |
| --- | --- |
| 学生、组织者和审核人页面 | [127.0.0.1:8080](http://127.0.0.1:8080/) |
| 管理员页面 | [127.0.0.1:8081/admin/](http://127.0.0.1:8081/admin/) |

演示密码均为 `123`。`s1` 和 `s2` 选择 **Student** 登录，`t1` 选择 **Teacher**，`admin` 使用管理员入口。演示使用模拟账号。

1. 用 `admin` 创建社团，把 `s1` 设为组织者、`t1` 设为审核人。
2. 用 `s1` 从 **My clubs** 进入社团创建活动并提交。演示报名时，把报名开始设在过去、报名截止和活动开始设在未来。
3. 用 `t1` 在 **Pending reviews** 审核批准。用 `s2` 到 **Discover** 找到活动并报名，在 **My activities** 核对报名记录。
4. 返回组织者的 **Participant list** 核对名单，也可以演示一次场地修改或取消，查看学生收到的通知。

## 实现与验证

页面用 HTML、CSS 和 JavaScript 实现。Kotlin 和 Ktor 负责会话、权限和业务校验。SQLite 保存社团、活动版本、审核决定、报名和通知。审批发布和报名名额检查在数据库事务中完成。

**73 项自动化测试**和四角色 Chrome 联测均通过。小组确认 **iPhone 和 Android 真机测试均通过**。运行 `./gradlew test` 可复查自动化结果，报告在 `build/reports/tests/test/index.html`。

- [第 15 组项目工作记录](docs/Work_Log.md)
- [开发记录和测试摘要](CHANGELOG.md)
- [功能验收记录与演示流程](docs/LAN_Acceptance.md)
- [项目架构图与数据库 ER 图](docs/System_Design.md)

校徽和校名标识属于西南交通大学，项目使用本地图片文件。[校徽来源](https://xcb.swjtu.edu.cn/newdDetails.jsp?urltype=news.NewsContentUrl&wbnewsid=2279&wbtreeid=1733) · [校名标识来源](https://swjtu.edu.cn/images/logo.png)
