# 第 15 组项目工作记录

[English](Work_Log.en.md) · **简体中文**

Campus Club · 软件工程课程项目

Haochen Lv、Sicheng Huang、Han Luo 和 Yusong Chen 参加了下列六次讨论。小组按每周两次讨论、推进两轮工作的节奏协作。[成员分工](../README.zh-CN.md#第-15-组成员分工)

会议日期由小组确认。讨论要点按会后完成的工作、代码提交和测试结果整理。提交日期采用 Git 中记录的日期。

## 小组讨论与后续工作

| 开会日期 | 讨论要点与会后推进 | 相关 Git 提交日期和记录 |
| --- | --- | --- |
| **2026-10-25** | 先把项目搭成可以启动、登录和复现问题的基础版本。会后搭好 Gradle 和 Ktor，用健康检查验证启动，在 SQLite 中加入演示账号，并测试登录、退出和会话失效。 | 2026-10-27 · [项目启动](https://github.com/HaochenLv/CampusClubApp/commit/dfe8a5c)、[演示账号登录](https://github.com/HaochenLv/CampusClubApp/commit/e670b75) |
| **2026-11-03** | 梳理按社团分配权限的流程。会后加入管理员创建社团和分配角色，组织者可以保存草稿、提交审核，审核人能查看待审活动。 | 2026-11-16 · [社团、权限与审核](https://github.com/HaochenLv/CampusClubApp/commit/d28cf3a) |
| **2026-11-09** | 把审核发布和学生报名接起来，同时处理活动发布后的变更。会后完成批准后可见、网页报名和参与名单。修改稿待审时保留已发布内容，取消后把报名转入历史并通知学生。测试覆盖了重复报名和并发争抢最后一个名额。 | 2026-11-16 · [报名功能](https://github.com/HaochenLv/CampusClubApp/commit/d28cf3a)、[活动变更与通知](https://github.com/HaochenLv/CampusClubApp/commit/27d5f23) |
| **2026-11-20** | 梳理公告和活动提醒的使用方式。会后根据评审反馈补了独立公告区，登录用户可查看，组织者管理本社团公告，管理员可删除公告。已报名学生可以在 **My activities** 设置站内提醒。 | 2026-12-01 · [公告与报名提醒](https://github.com/HaochenLv/CampusClubApp/commit/f671fe2) |
| **2026-11-26** | 让管理员能在单个社团内处理活动，并减少不同账号联动时的手动刷新。会后加入独立的社团管理页和活动删除，活动列表、报名人数和待审队列可自动更新。联测核对了搜索词、展开的详情和输入中的表单能否保留。 | 2026-12-01 · [活动管理与自动更新](https://github.com/HaochenLv/CampusClubApp/commit/f671fe2)、[功能验收记录](LAN_Acceptance.md#测试结果) |
| **2026-12-01** | 最终确认项目成品，准备设计和功能展示。设计材料包括整体架构图和数据库 ER 图，功能演示沿着管理员分配角色、组织者提交、审核人批准、学生报名的流程进行。验收记录列出通过的 73 项自动化测试、四角色 Chrome 联测和小组确认的 iPhone、Android 真机测试。 | 2026-12-01 · [设计图与真机结果](https://github.com/HaochenLv/CampusClubApp/commit/225a541)、[当前系统设计](System_Design.md)、[功能验收记录](LAN_Acceptance.md) |

完整的代码迭代和测试摘要见[开发记录](../CHANGELOG.md)。
