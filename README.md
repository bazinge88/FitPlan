# Fit 2.0

离线优先的单屏训练记录 App。**纯 Android 原生**：Kotlin + Jetpack Compose (Material 3) + Room (KSP) + Coroutines/Flow，零网络、零账号、零第三方 UI/图表库。

只做四件事：**当日多态动作编排、每组打卡与多维指标、可中断自由切组、不可变历史与渐进超负荷曲线**。

## TLDR

- **技术栈**：Kotlin 2.2.10（AGP 9 内置编译器）+ Compose 1.11 + Material3 1.4 + Room 2.8.5 (KSP) + Coroutines 1.10。无 DI 框架，`AppContainer` 手动注入。
- **数据层**：6 张关系表（模板层 4 张 + 快照层 2 张），3 个 DAO，复合索引覆盖曲线聚合。
- **状态机**：纯 Kotlin `WorkoutFsm`，独立组 / 超级组 / 三连组 / 群聚组统一建模，可中断、可跳块、可跨日挂起。
- **计时**：全部基于 `SystemClock.elapsedRealtime()` 目标时间戳派生，息屏/后台/进程死亡不漂移；墙钟仅作重启兜底。
- **曲线**：Compose 原生 `Canvas` 自绘，触觉探针吸附，零图表库。
- **数据迁移**：v1（Preact/IndexedDB）备份经 JSON 导入，两条语义陷阱均已防护。

## 构建与验证

```bash
cd android
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew clean testDebugUnitTest assembleDebug
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:lintDebug
```

产物：`android/app/build/outputs/apk/debug/app-debug.apk`（applicationId `com.suyi.fit`，可直接覆盖安装 v1）。

## 目录

```text
android/app/src/main/java/com/suyi/fit/
├── domain/
│   ├── DomainTypes.kt        # MetricType / Laterality / BlockType / SessionStatus + Room 转换器
│   ├── Invariants.kt         # 重量 0–1000kg、次数 1–999、名称 40 字符等边界
│   ├── PlanModels.kt         # PlanDay / PlanBlock / PlanSlot 领域视图
│   ├── Telemetry.kt          # 曲线点 / PR / 月历 / 时间轴 / 纵轴指标
│   └── fsm/
│       ├── ExecutionState.kt # 不可变执行态 + RestState（单调时间戳）
│       └── WorkoutFsm.kt     # 确定性状态机（纯函数）
├── data/
│   ├── entity/               # 6 张 Room 表 + 关系投影
│   ├── dao/                  # WorkoutPlanDao / SessionExecutionDao / TelemetryAndHistoryDao
│   ├── seed/                 # 4 天计划与幂等 Seeder
│   ├── backup/               # 零依赖 JSON、v1 导入器、v2 备份服务、槽位映射
│   ├── FitDatabase.kt        # version 2，显式 MIGRATION_1_2，exportSchema，无破坏性迁移
│   ├── PlanRepository.kt
│   ├── SessionRepository.kt  # 原子落盘 / 断点恢复 / 跨日切换
│   └── TelemetryRepository.kt
├── platform/                 # MonotonicClock、Haptics(VibrationEffect)
├── di/AppContainer.kt
├── ui/
│   ├── theme/                # 纯黑 OLED + 瑞士信号橙 + 全局 tnum
│   ├── workout/              # 主屏、打卡操作台、休息条、切换抽屉、Peek、模板编辑
│   ├── chart/                # 零依赖 Canvas 曲线 + 触觉探针
│   └── history/              # 月历点阵、时间轴、事后修正
├── MainActivity.kt
└── FitApp.kt
```

## 数据模型

**模板层（可编辑，不影响历史）**

| 表 | 作用 | 关键点 |
| --- | --- | --- |
| `workout_days` | 训练日 | 确定性主键 `v2_day_N` |
| `workout_blocks` | 动作组合 | `STRAIGHT` / `SUPERSET` / `TRISET`，3–4 轮弹性 |
| `exercises_master` | 动作主档 | `ex_*` 逻辑主键跨日追踪；`latest_weight_kg` 可空即"待填" |
| `block_exercises` | 槽位 | `cluster_pattern` `3+3`/`4+4`/`5+5`、`cue_text`、`final_set_cue_text` |

**快照层（不可变，仅级联 session）**

| 表 | 作用 | 索引 |
| --- | --- | --- |
| `workout_sessions` | 会话 + 断点游标 + 休息目标时间戳 | `(status,last_active_at)`、`(started_at)` |
| `logged_sets` | 单组明细（含动作/组合/指标/单侧快照） | `(exercise_id,is_warmup,completed_at)`、`(session_id,completed_at)`、`(completed_at)` |

## 从 v1 迁移

1. 在旧版（PWA/APK 1.1.0）导出 JSON（`format: fit-export`）。
2. 新版首页 →「导入 v1 备份」→ 选择该文件。
3. 导入器按 `plan.metric` 分流 v1 重载的 `set.reps`：`seconds → 等长秒数`、`meters → 距离米`、其余 → 次数。
4. v1 槽位 ID（`d1-a1` / `plan:day-1:d1-a1`）经 `LegacySlotMap` 显式映射到 `ex_*` 主档；自定义动作走确定性哈希主键。
5. 会话 ID + 确定性组 ID 双保险，**重复导入零脏数据**。

同时支持 v2 全量备份导出/恢复（`format: fit-v2-backup`）。

## 交互要点

- **打卡**：重量 `±2.5 / ±5` 步进 + 一键呼出数字面板（不弹系统键盘）；次数步进；等长一键计时；距离步进。
- **群聚**：`4+4` 自动拆两段，段间 15s 微间歇，末段一次性落盘 `reps=8, clusterSplitsDone="4+4"`。
- **3–4 轮弹性**：达到下限后停在"再加一轮 / 完成本组进下一块"的二选一，不擅自加量。
- **切换组合**：当日跳块保留原块组数；跨日切换提供"挂起并切入 / 结束并新建"。
- **休息条**：`+15s / −15s / 结束休息`，秒数由目标时间戳派生，且只在自身 composable 内重组。
  按钮刻意不叫"跳过"：实测装上广告跳过类无障碍服务（如李跳跳）的手机，会把任何"跳过"文案的按钮自动点掉，导致休息条瞬间消失。
- **冷启动**：进行中的会话直接续上；只有"挂起"的会话才弹恢复横幅，少一次点击。
- **曲线探针**：单指横向拖动吸附节点，每次吸附一次 `VibrationEffect` 轻震；顶部显示日期、数值、Delta、PR、组次摘要。
- **末轮提示**：`final_set_cue_text` 只在最后一轮/最后一组以脉冲边框浮现。

## 设计取舍（与初版任务书的差异，均已确认）

- **数据库显式迁移**：Room schema `version = 2`（已导出 `1.json` 与 `2.json`），`MIGRATION_1_2` 经 `MigrationTestHelper` 验证，严禁 `fallbackToDestructiveMigration`。v1（IndexedDB）历史数据经 JSON 导入，v2 全量备份支持 `@Upsert` 覆盖模板或仅合并历史。
- **重量用 `Double`（REAL）而非 `Float`**：避免二进制浮点在容量/PR 聚合中累积误差，显示层统一 0.5kg 吸附，UI 体验与 Float 一致。
- **计时提醒只走 VibrationEffect**：不申请通知权限、不建通知渠道、不碰 AudioFocus，比"静默通知"更彻底地保证不打断蓝牙音乐。
- **无导航库**：两个主视图用一个 `rememberSaveable` 的 tab 状态切换，省掉一整条 Navigation 依赖。

## 验证

```text
Gradle      clean testDebugUnitTest assembleDebug assembleRelease   BUILD SUCCESSFUL
Unit tests  35 passed / 0 failed（DataLayer 8、FSM 11、SessionExecution 9、ChartGeometry 6、AppSmoke 1）
Lint        0 errors, 28 warnings（依赖版本提示、targetSdk 36 等非阻塞项）
Artifact    artifacts/Fit-2.1.0.apk（versionCode=4, applicationId=com.suyi.fit, debug keystore 覆盖安装）
```
