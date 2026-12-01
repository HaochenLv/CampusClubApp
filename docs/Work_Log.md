# 第 15 组项目工作记录

Campus Club · 软件工程课程项目

## 协作节奏

Haochen Lv、Sicheng Huang、Han Luo 和 Yusong Chen 四人参加每次小组讨论。小组每周讨论两次，推进两轮工作。[成员分工](../README.zh-CN.md#第-15-组成员分工)

下面是项目交付时整理的工作补记，依据提交记录、任务反馈和已完成的测试。各节日期对应可查的提交或验收节点。

## 2026-10-27 · 先跑通启动与登录

开始时需要让组员能用同一套账号复现后续操作。项目先搭好 Ktor 和 Gradle，用健康检查确认服务能启动，再把学生、教师演示账号存入 SQLite。登录、退出和会话失效都加了测试，后续活动和权限功能可以沿用这套入口。

[Ktor 启动提交](https://github.com/HaochenLv/CampusClubApp/commit/dfe8a5c) · [演示登录提交](https://github.com/HaochenLv/CampusClubApp/commit/e670b75)

## 2026-11-16 · 把活动提交、审核和报名接起来

活动要经过本社团的审核人批准，学生才能看到。实现时把草稿、待审和已发布的活动版本分开，学生从 **Discover** 直接报名，组织者在社团页核对报名人数和名单。验收覆盖了退回修改、批准后可见、重复报名以及两个人同时抢最后一个名额的情况。

[社团、审核与报名提交](https://github.com/HaochenLv/CampusClubApp/commit/d28cf3a) · [活动流程测试](../src/test/kotlin/com/campusclub/activities/ActivityWorkflowTest.kt) · [报名测试](../src/test/kotlin/com/campusclub/registrations/RegistrationTest.kt)

## 2026-11-16 · 保留旧版本和学生已有的报名

活动发布后还要处理改场地、缩减容量和取消等情况。组织者提交修改后，学生继续看到当前已发布的版本。审核通过时再更新详情，并按实际报名人数决定保留名额或开启下一轮。取消后将报名转入历史，并给已报名学生发送站内通知。测试核对了审核前后的地点、名额和报名记录。

[活动变更与通知提交](https://github.com/HaochenLv/CampusClubApp/commit/27d5f23) · [活动变更测试](../src/test/kotlin/com/campusclub/activities/CampusLifecycleTest.kt)

## 2026-12-01 · 根据评审反馈补上公告

第 15 组的 backlog 反馈指出社团公告没有覆盖。公告后来放在单独的 **Announcements** 页面，登录用户无需报名也能看到。组织者可发布和删除本社团公告，管理员可删除任意社团公告。浏览器联测核对了未报名用户的可见性和删除权限。

[公告功能提交](https://github.com/HaochenLv/CampusClubApp/commit/f671fe2) · [功能验收记录](LAN_Acceptance.md)

## 2026-12-01 · 调整管理页面和跨账号更新

管理员从 **All clubs → Manage** 进入独立的社团页，在人员权限下方处理本社团的活动。底部的 **Activity overview** 用于查看全部活动。团队演示会在不同账号之间切换，因此活动列表、待审队列和报名人数改为后台更新。联测核对了提交后出现待审记录、批准后学生看见活动、报名后人数更新，以及搜索和填写中的内容仍然保留。

[管理页面与自动更新提交](https://github.com/HaochenLv/CampusClubApp/commit/f671fe2) · [功能验收记录](LAN_Acceptance.md#测试结果)

## 2026-12-01 · 核对交付与演示流程

最终验收用四个独立登录会话走通管理员分配角色、组织者提交、审核人批准、学生报名的流程。73 项自动化测试通过，小组也确认 iPhone 和 Android 真机测试通过。交付材料统一使用当前实现的架构图、数据库关系图和启动说明。

[系统设计与图表](System_Design.md) · [验收结果](LAN_Acceptance.md#测试结果) · [开发记录](../CHANGELOG.md)
