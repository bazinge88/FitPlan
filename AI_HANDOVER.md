# Fit 2.0 项目接手技术报告（第一性原理版）

> **生成日期**：2026-12-14  
> **适用对象**：即将接手 `Fit 2.0` 进行架构演进、缺陷修复与产品升级的 AI 工程师  
> **项目路径**：`/Users/suyi/projects/Fit`（纯原生 Android 项目，根目录未初始化 Git）

---

## 一、第一性原理：本质问题与不可违背的硬约束

### 1. 这个 App 解决的本质问题
在**弱光、手汗、单手、佩戴蓝牙耳机听音乐、随时可能被器械占用打断**的真实健身房场景下，以**最低认知负荷与最低操作摩擦力**完成四件事：
1. **当日多态动作编排**：独立组、超级组、三连组、群聚组（Cluster Sets）、弹性轮次（3–4 轮）。
2. **每组极速打卡与多维指标**：重量×次数、等长保持（秒）、农夫行走等距离（米），以及单侧/双侧口径。
3. **可中断、非线性自由切组**：器械被占时随时跳块或跨日挂起，随时切回不丢进度。
4. **不可变历史与渐进超负荷闭环**：历史记录不受模板修改污染，提供单动作渐进曲线、PR 基准与上次战绩速览。

### 2. 不可违背的 7 条工程不变量
后续无论怎么升级，以下约束均由真实物理场景或血泪踩坑推导得出，**除非明确重构并验证，否则不得破坏**：

1. **严格离线、零网络、零账号**：不申请网络权限、不接云端、不引入登录态；数据主权完全归属本地 Room + SAF JSON 备份。
2. **极简依赖哲学**：纯 Kotlin + Jetpack Compose (Material 3) + Room (KSP) + Coroutines/Flow；零 DI 框架（`AppContainer` 手动注入）、零 Navigation 库（单 `rememberSaveable` Tab）、零第三方图表/JSON/图标库（Canvas 自绘 + 手写 `Json.kt`）。
3. **双层数据彻底隔离**：模板层（4 张表）可随意编辑，历史快照层（2 张表）**禁止对模板层建立外键**；`logged_sets` 冗余保存动作名、组合、指标类型、单侧属性快照，保证多年后修改计划也不破坏历史。
4. **纯函数确定性状态机**：`WorkoutFsm` 不依赖任何 Android API 或数据库，给定 `(ExecutionState, Action)` 必产出唯一 `Transition`；所有写操作在 `SessionRepository` 中通过单事务 `logSetAtomically` 原子落盘（写组 + 回写 `latest_weight_kg` + 推进游标）。
5. **单调时钟驱动计时**：所有倒计时与等长计时必须基于 `SystemClock.elapsedRealtime()` 目标时间戳派生，禁止用 `delay` 累加；墙钟 `System.currentTimeMillis()` 仅用于设备重启后 `elapsedRealtime` 归零的兜底。
6. **绝不打断蓝牙音乐**：休息结束提示仅走 `VibrationEffect`（`Haptics.kt`），严禁请求 `AudioFocus`、严禁弹声音通知。
7. **真机物理交互与防劫持约束**：
   - 永远使用 OLED 纯黑底（`#000000`）+ 瑞士信号橙（`#FF4F00`）+ 全局等宽数字 `tnum`（防止数值变化横向抖动）。
   - 主打卡键 72dp 拇指热区、步进键 48dp、打卡期不弹系统软键盘（自研 `NumberPad`）。
   - **禁止在休息条按钮上使用“跳过”二字**：实测装有广告跳过类无障碍服务（如李跳跳）的 Android 手机会自动点击任何“跳过”文案按钮导致休息条瞬消失，因此必须使用“结束休息”等非敏感文案。

---

## 二、全景代码地图与架构拓扑

### 1. 技术栈与项目规模
- **规模**：43 个主源码 `.kt` 文件 + 5 个单测 `.kt` 文件，共 **7,091 行 Kotlin**。
- **编译环境**：AGP `9.4.1`、Kotlin `2.2.10`、KSP `2.2.10-2.0.2`、Compose `1.11.4`、Material3 `1.4.0`、Room `2.8.5`、Coroutines `1.10.2`。
- **SDK 与签名**：`compileSdk = 37`、`targetSdk = 36`、`minSdk = 26`、`applicationId = "com.suyi.fit"`、`versionCode = 3`、`versionName = "2.0.0"`。
- **交付方式**：本地侧载 APK（`artifacts/Fit-2.0.0.apk`），`release` 刻意使用 `debug` keystore 且 `isMinifyEnabled = false`，确保可直接覆盖安装 v1/v2 而不丢数据目录。
- **仓库状态**：当前目录**不是 Git 仓库**，建议接手后第一时间 `git init` 建立基线快照。

### 2. 核心目录与模块职责

| 目录 / 文件 | 行数 | 职责与核心要点 |
| --- | --- | --- |
| `FitApp.kt` / `MainActivity.kt` / `di/AppContainer.kt` | 97 | 启动入口；`AppContainer` 持有 DB、时钟、触觉、3 个 Repository、BackupService，并暴露 `seedJob: Deferred<Unit>` 供 ViewModel 冷启动 `await()`，防止先恢复游标后注入模板导致竞态。 |
| `domain/DomainTypes.kt`、`Invariants.kt`、`PlanModels.kt`、`Telemetry.kt` | 258 | 枚举类型（Room 全存 `name` 禁 `ordinal`）、数值边界（0–1000kg、0.5kg 吸附、1–999 次、Epley 1RM）、领域读模型与遥测模型。 |
| `domain/fsm/ExecutionState.kt`、`WorkoutFsm.kt` | 402 | 不可变执行态 `ExecutionState`、`RestState` 及纯函数状态机 `WorkoutFsm`。 |
| `data/FitDatabase.kt`、`entity/Entities.kt`、`Projections.kt` | 240 | Room `version = 1`、`exportSchema = true`（已导出 `schemas/.../1.json`），严禁 `fallbackToDestructiveMigration`。 |
| `data/dao/*`（3 个 DAO） | 392 | `WorkoutPlanDao`、`SessionExecutionDao`（含 `@Transaction logSetAtomically`）、`TelemetryAndHistoryDao`（单条 SQL 聚合曲线、PR、单侧容量×2、月历、时间轴）。 |
| `data/*Repository.kt`（3 个仓库） | 383 | `PlanRepository`（拼装 `PlanDay→PlanBlock→PlanSlot` 树）、`SessionRepository`（状态机落盘与断点恢复、跨日切换）、`TelemetryRepository`。 |
| `data/seed/SeedPlan.kt`、`V2DatabaseSeeder.kt` | 405 | 内置 4 天计划（4 天 / 13 块 / 20 动作 / 20 槽位 / 9 处缺省负重 / 5 处群聚），全确定性主键 + `IGNORE` 幂等注入。 |
| `data/backup/*`（5 个文件） | 870 | 零依赖手写 `Json.kt`；`BackupService`（`fit-v2-backup` 全量导出/恢复）；`LegacyV1Importer` + `LegacySlotMap`（兼容 v1 `fit-export` JSON，防护 `reps` 重载与槽位 ID 映射两大陷阱）。 |
| `platform/MonotonicClock.kt`、`Haptics.kt` | 86 | 单调时钟接口（含单测 `FakeMonotonicClock`）与 `VibrationEffect` 波形封装。 |
| `ui/theme/*`、`ui/components/Common.kt`、`ui/AppRoot.kt` | 427 | OLED 暗黑主题、等宽数字 `NumericText`、通用按钮、自研 `NumberPad`、双 Tab 根布局。 |
| `ui/workout/*`（7 个文件） | 1,721 | `WorkoutViewModel`、`TodayScreen`、`SetLoggerPanel`、`RestBar`（全屏唯一高频重组区）、`SwitchBlockSheet`、`ExercisePeekSheet`、`TemplateEditSheet`。 |
| `ui/history/*`、`ui/chart/*`（4 个文件） | 1,067 | `HistoryViewModel`、`HistoryScreen`（月历点阵 + 时间轴 + 逐组事后修正）、`ChartGeometry`（防 NaN/除零纯函数）、`ProgressionChart`（Canvas 自绘曲线 + 触觉探针）。 |

### 3. 数据库 Schema 概览（Room v1）
- **模板层**：
  - `workout_days` (`id`, `title`, `subtitle`, `sort_order`, `is_archived`)
  - `workout_blocks` (`id`, `day_id` FK CASCADE, `block_type`, `target_rounds_min`, `target_rounds_max`, `rest_after_round_sec`, `sort_order`)
  - `exercises_master` (`id`, `name`, `primary_metric`, `laterality`, `unit_suffix`, `latest_weight_kg`, `is_archived`)
  - `block_exercises` (`id`, `block_id` FK CASCADE, `exercise_id` FK NO_ACTION, `code`, `target_weight_kg`, `target_reps_min/max`, `cluster_pattern`, `intra_set_rest_sec`, `target_duration_sec_min/max`, `target_distance_meters`, `cue_text`, `final_set_cue_text`, `sort_order`)
- **快照层**：
  - `workout_sessions` (`id`, `day_id_snapshot`, `day_title_snapshot`, `status`, `started_at`, `last_active_at`, `finished_at`, 断点游标 `active_block_id/round_index/slot_index/cluster_stage/cluster_splits_json`, 休息时间戳 `rest_kind/duration_sec/target_elapsed_ms/wall_deadline_ms`)；索引 `(status, last_active_at)`、`(started_at)`。
  - `logged_sets` (`id`, `session_id` FK CASCADE, `exercise_id`, 快照字段 `exercise_name/block_id/block_label/block_type/primary_metric/laterality_snapshot`, `round_index`, `is_cluster_set`, `cluster_splits_done`, `actual_weight_kg/reps/duration_sec/distance_meters`, `is_warmup`, `completed_at`)；索引 `(exercise_id, is_warmup, completed_at)`、`(session_id, completed_at)`、`(completed_at)`。

---

## 三、代码级深度审计：已发现的真实缺陷与能力缺口

以下问题均通过逐行阅读源码确认，**接手后建议优先评估与修复**：

### A. 逻辑与状态 Bug（高优先级）
1. **历史页切 Tab 不自动刷新**（`ui/history/HistoryViewModel.kt` + `ui/AppRoot.kt`）  
   `HistoryViewModel` 仅在 `init`、切换月份或编辑/删除时调用 `refresh()`，未监听数据库 `Flow`，也未在切换到“历史 / 曲线” Tab 时刷新。用户在“今日训练”完成一次训练后直接切到历史页，**看不到刚完成的记录**，必须重启 App 或切月再切回。
2. **曲线 X 轴首尾日期截断错误**（`ui/chart/ProgressionChart.kt` 第 318、321 行）  
   `series.first().date.take(5)` 对 SQLite 返回的 `"YYYY-MM-DD"` 取前 5 位，实际渲染出的是 `"2026-"` 而不是 `"MM-DD"`（应改为 `substring(5)` 或格式化为 `MM.DD`）。
3. **非顺序跳块后提前结束整个会话**（`domain/fsm/WorkoutFsm.kt` 的 `finishCurrentBlock` & `jumpToBlock`）  
   - 若用户先跳到最后一个 Block 并练完，`nextIndex = state.blockIndex + 1 >= state.blocks.size` 会直接把整个会话置为 `COMPLETED`，忽略前面尚未完成的 Block。
   - `jumpToBlock` 强制 `slotIndex = 0`，若在超级组/三连组中途跳走再跳回，会丢失当前轮的槽位位置。
4. **弹性轮次（3–4 轮）缺少轮间休息计时**（`domain/fsm/WorkoutFsm.kt` 的 `advance` & `addExtraRound`）  
   达到 `roundsMin`（如第 3 轮）后进入 `pendingOptionalRound = true, rest = null`，既没有在弹出选择时开启轮间休息，选择“再加一轮”后也不会开启休息，与真实训练节奏不符。
5. **重启后延长休息混用时钟域**（`domain/fsm/ExecutionState.kt` 的 `RestState.extend`）  
   当 `plausible == false`（设备重启）时，`base` 取了 `wallDeadlineMs`，随后被赋给 `targetElapsedMs`，导致单调时钟字段被写入墙钟毫秒值。
6. **冷启动恢复丢失弹性轮状态且错误标记完成态**（`data/SessionRepository.kt` 的 `restore`）  
   - `pendingOptionalRound` 未落表，进程被杀重启后该状态丢失。
   - `done = index < currentIndex` 假设用户严格按线性顺序训练，非线性跳块后重启会错误地把未练的靠前块标为 `done`。
7. **历史页 Toast 布局定位错位**（`ui/history/HistoryScreen.kt` 第 121–138 行）  
   `HistoryScreen` 顶层不是 `Box`，提示条 `Box` 直接跟在 `Column` 后面作为兄弟节点，会叠加在左上角遮挡标题。

### B. 数据完整性与备份隐患（中高优先级）
8. **v2 备份恢复无法覆盖已有内置模板的修改**（`data/backup/BackupService.kt` 的 `importV2`）  
   模板表全部使用 `OnConflictStrategy.IGNORE` 插入；由于冷启动 `V2DatabaseSeeder` 已预先写入 4 天默认模板，用户在换机后导入 v2 备份时，对内置 4 天计划的重量/轮次改动会被静默忽略。同时 `allDays()` 过滤了 `is_archived = 0`，归档训练日不会被导出。
9. **空槽位块崩溃风险**（`SwitchBlockSheet.kt`、`TemplateEditSheet.kt`）  
   多处直接调用 `block.slots.first().code`，一旦未来支持删除槽位导致块内无槽位，会触发 `NoSuchElementException`。

### C. 已埋入底层但尚未释放的产品能力与体验短板
10. **热身组（`is_warmup`）能力未开放**：数据库与全部统计 SQL 已完整支持 `is_warmup = 0` 过滤，但 `SessionRepository` 写死 `isWarmup = false`，UI 无热身组开关。
11. **训练中缺少撤销与实时编辑**：手滑点错“完成本组”后无法当场撤销或微调，必须等结束后去历史页改。
12. **等长计时（`ISOMETRIC_SEC`）体验单薄**：计时状态仅存在 `SetLoggerPanel` 局部状态中（切 Tab 会丢失），且无法通过 `NumberPad` 手动输入秒数（若未点开始计时直接打卡会强制记为 `1s`）；达到目标秒数时也没有震动提醒。
13. **群聚组仅适配对称拆分**：`SetLoggerPanel` 初始次数取 `slot.repsMin`，对 `3+3`、`4+4`、`5+5` 正常，但若用户配置非对称群聚（如 `5+3`）每段次数不会自动切为 `clusterSplits[clusterStage]`。
14. **模板编辑能力受限**：`TemplateEditSheet` 目前只能调重量、调轮次、往块里追加自定义动作；无法删除槽位（DAO 已有 `deleteSlot`）、无法改动作名/提示语/休息时长/群聚模式/单双侧/目标次数区间、无法新建/重命名/排序/归档训练日与动作块。
15. **历史页缺少独立的“动作库 / 曲线总览”入口**：目前必须展开某次历史训练才能点进某动作曲线，无法直接按动作检索全部 PR 与渐进趋势，也缺乏周/月训练量汇总与统计。
16. **非阻塞清理项**：`res/drawable*/splash.png`（11 个 v1 遗留文件）未被当前 SplashScreen 主题引用；`WorkoutViewModel` 存在少量未调用方法（`continueSession`、`finishSessionManually`、`latestWeightFor`）。

---

## 四、第一性原理升级方向参考（供接手 AI 自主构思）

无需拘泥于固定需求清单，接手 AI 可围绕“**极致顺手的离线力量训练驾驶舱**”自主设计演进蓝图，以下维度可供发散：
- **底层可靠性加固**：修完上述 7 个代码级 Bug、补齐单测（含非线性跳块、重启 extend、History 响应式更新、Schema 迁移 1→2 演练）、初始化 Git。
- **训练中极速体验**：当场撤销上一组（Undo）、热身组标记、等长目标到达震动提示 + 手动填秒、组内智能渐进提示（对比上次同动作同轮成绩给出微增量建议）、息屏常亮开关（`FLAG_KEEP_SCREEN_ON` 仅训练中可选）、完成训练后的精炼战报总结（含本次新 PR 高亮）。
- **渐进超负荷与数据洞察**：独立动作库与 PR 看板、多维度趋势对比、周/月容量与频次热力视图、CSV/Markdown 训练日志导出。
- **自由度与可维护性**：完整但克制的计划编辑器（增删改排训练日/块/槽位、编辑群聚与休息秒数、从动作主档复用动作避免重复建档）、备份恢复策略选项（合并 vs 覆盖模板）。

---

## 五、构建、测试与迁移规范速查

```bash
# 1. 全量清理 + 单元测试（当前基线：20 passed / 0 failed）+ Debug APK
cd /Users/suyi/projects/Fit/android
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew clean testDebugUnitTest assembleDebug

# 2. 静态检查（当前基线：0 errors）
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:lintDebug

# 3. 产出可覆盖安装的本地侧载 Release APK（沿用 debug keystore）
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew assembleRelease
```

- **数据库升级铁律**：若修改任何 `@Entity` 字段，必须递增 `FitDatabase` 的 `version`、编写显式 `Migration(1, 2)`、导出 `schemas/com.suyi.fit.data.FitDatabase/2.json`，并在单测中用 `MigrationTestHelper` 验证升级不丢数据。**绝对禁止** `fallbackToDestructiveMigration()`。
- **产物参考**：当前已验证的发布包位于 `artifacts/Fit-2.0.0.apk`（含 `.sha256`）。
