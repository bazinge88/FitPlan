# Fit v2.0 演进进度看板

> 演进门禁的唯一事实来源。最后更新：2026-12-14

## Fit 2.1 自主升级阶段状态

| 阶段 | 内容 | 状态 | 门禁证据 |
| --- | --- | --- | --- |
| 2.1-P1 | 底层缺陷根治 + Room v1→v2 迁移加固 | 通过 | 30/30 单测全绿（含 `MigrationTestHelper` 1→2、非线性跳块、重启 extend、响应式历史 Flow、v2 `@Upsert` 备份）；`assembleDebug` + `lintDebug` 0 errors |
| 2.1-P2 | 健身房单手极速训练流（Undo/热身/等长/群聚/PR战报/常亮） | 通过 | 33/33 单测全绿（含单步原子撤销、热身不覆写负重、历史排除 PR 判定）；`clean testDebugUnitTest assembleDebug` + `lintDebug` 0 errors |
| 2.1-P3 | 历史双视图（动作库 & PR 看板 + 月度摘要 + Markdown 导出） | 通过 | 34/34 单测全绿（含动作库 PR 聚合与 Markdown 导出验证）；`clean testDebugUnitTest assembleDebug` + `lintDebug` 0 errors |
| 2.1-P4 | 完整计划编辑器 + 备份策略 + 资源清理 + Release APK | 通过 | 35/35 单测全绿（含模板 CRUD 不污染历史快照验证）；`clean testDebugUnitTest assembleDebug :app:lintDebug assembleRelease` 全绿（Lint 0 errors, 28 warnings）；交付 `artifacts/Fit-2.1.0.apk`（SHA-256 `255615dac5e7c93db94eebd1d0b28ae44bfc8c6876726204172a51268cbf91a0`） |
| 2.1.1 | 智能负重推荐引擎（保守双渐进 + 抗降重主力 + 本次延续） | 通过 | 44/44 单测全绿（新增 `WeightRecommenderTest` 9 项）；`clean testDebugUnitTest assembleDebug :app:lintDebug assembleRelease` 0 errors；交付 `artifacts/Fit-2.1.1.apk`（SHA-256 `e82f8134dff1c85f896ad1ceca7bfeb383c1d1d56c136034d20f67ea6bf2c0bf`） |

### Fit 2.1 关键演进摘要

- **Schema 迁移（v1 → v2）**：`workout_sessions` 新增 `pending_optional_round`、`completed_block_ids`，显式编写 `MIGRATION_1_2` 并导出 `schemas/com.suyi.fit.data.FitDatabase/2.json`，由 `MigrationTestHelper` 验证升级零丢数；严禁 `fallbackToDestructiveMigration`。
- **底层缺陷根治**：非线性跳块不再提前结束会话且保留块内 `slotIndex`；弹性轮次到达 `roundsMin` 即启动轮间休息；修复 `WorkoutViewModel.finishBlockNow()` 漏判完赛；重写 `RestState.extend()` 杜绝重启后单调/墙钟混域；历史页改由 Room Flow 驱动自动刷新并修复 Toast 定位；修复曲线 X 轴日期截断；v2 备份恢复改用 `@Upsert` 避免父表 `ON DELETE CASCADE` 级联误删并保留归档项；全处消除空块 `slots.first()` 崩溃风险。
- **训练流与洞察**：单步原子撤销（`undoSetAtomically`）、热身组模式（不推轮次/不改负重/不污容量与 PR）、ViewModel 托管等长计时（切 Tab 不丢、手动填秒、`±5s`、达标震动）、非对称群聚、上次战绩单行速览、训练中息屏常亮、完赛新 PR 战报；历史页双视图（训练日志 + 动作/PR 看板）、月度统计、整次训练删除、Markdown 日志导出；完整计划编辑器（训练日/块/槽位全 CRUD 与动作主档复用）+ 导入策略二选一；清理 11 个未引用 v1 `splash.png`。

## Fit 2.0 原始阶段状态（全部通过）

| 阶段 | 内容 | 状态 | 门禁证据 |
| --- | --- | --- | --- |
| Phase 1 | 存量审计与迁移蓝图 | 通过 | v1 实况审计；基线 `assembleDebug` 与 36 个 v1 单测全绿 |
| Phase 2 | 数据层无损跃迁 + 幂等 Seed | 通过 | `assembleDebug` OK；DataLayerTest 4/4（幂等 Seeding、单侧容量 ×2、v1 导入双陷阱、备份往返） |
| Phase 3 | 状态机 + 单调时钟 | 通过 | WorkoutFsmTest 6/6（三连组轮转、群聚分段、加轮、跳块、暂停幂等、时钟漂移/重启）+ SessionExecutionTest 4/4 |
| Phase 4 | 训练主界面 + In-situ Peek | 通过 | `assembleDebug` OK；计时 tick 仅存在于 RestBar 内部 `produceState`，无主线程 DB 调用 |
| Phase 5 | 历史复盘 + Canvas 曲线 | 通过 | ChartGeometryTest 5/5（0/1/2/100 点、全平、探针夹取，无 NaN/除零） |
| Phase 6 | 旧债清算 + 终版加固 | 通过 | `clean testDebugUnitTest assembleDebug` OK；Lint 0 errors |

## 终版验证命令

```bash
cd android
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew clean testDebugUnitTest assembleDebug
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:lintDebug
```

结果：BUILD SUCCESSFUL；单元测试 35/35 通过（AppSmoke 1、ChartGeometry 6、DataLayer 8、SessionExecution 9、WorkoutFsm 11）；Lint 0 errors（28 warnings：依赖版本提示、targetSdk 36 等非阻塞项）。

### 交付产物（可覆盖安装）
- `artifacts/Fit-2.1.0.apk`（`versionCode = 4`，`versionName = "2.1.0"`，`applicationId = "com.suyi.fit"`，debug keystore 签名，8.5MB）
- `artifacts/Fit-2.1.0.apk.sha256`：`255615dac5e7c93db94eebd1d0b28ae44bfc8c6876726204172a51268cbf91a0`

## 规格校正（已确认）

- **缺省负重动作实为 9 处**，非任务书 Phase 6 所写 10 处：
  - Day1：B1 单臂地雷管推举、B2 引体屈臂悬垂
  - Day3：A2 单臂绳索高位下拉、B1 垫高俯卧撑底端等长、B2 宽距胸托器械划船、B3 半跪姿捆草核心旋转
  - Day4：第 3 项 B站姿单腿硬拉、4A 哥本哈根侧桥、4B 单手农夫行走
  - 由 `SeedPlan.EXPECTED_NULL_WEIGHT_SLOTS = 9` 固化，单测断言。

## 迁移策略（按用户修订口径）

- Room 数据库 **version = 1 起步**，`exportSchema = true`，schema 已导出至 `android/app/schemas/com.suyi.fit.data.FitDatabase/1.json`。
- 不做虚构的 `MIGRATION_1_2`：v1 是 IndexedDB（`fit-wal`），没有 SQL 表可迁移。
- v1 数据经 **JSON 导入**（SAF `OpenDocument`）→ 落 Room；v2 自身支持全量备份导出/恢复。

### 陷阱 1：`set.reps` 语义重载

| v1 `plan.metric` | v2 落点 |
| --- | --- |
| `reps` | `actual_reps` |
| `seconds` | `actual_duration_sec` |
| `meters` | `actual_distance_meters` |

### 陷阱 2：v1 槽位 ID → v2 动作主档

`LegacySlotMap` 显式覆盖全部 20 个内置槽位（`d1-a1` … `d4-4-2`，同时接受 `plan:day-N:...` 前缀形式）；未命中走 `ex_custom_<hash>` 确定性主键，保证重复导入不分裂主档。

### 幂等

- 会话：`insertSessionIgnore` + `sessionCount` 前置判重。
- 组：`UUID.nameUUIDFromBytes("v1|session|slot|completedAt|index")` 确定性 ID + IGNORE。
- 实测二次导入：`sessionsImported=0, duplicateSessions=2, 总组数不变`。

## v1 资产迁移对照

| v1 资产 | v2 落点 |
| --- | --- |
| `invariants.ts` 数值边界 | `domain/Invariants.kt`（0–1000kg / 1–999 次 / 40 字符） |
| `haptics.ts` 波形 8ms、[12,20,18]、6ms | `platform/Haptics.kt` → `VibrationEffect` |
| `plans.ts` 4 天计划 | `data/seed/SeedPlan.kt` 逐条核对 |
| `portability.ts` 导出契约 | `data/backup/LegacyV1Importer.kt` |
| `applicationId com.suyi.fit` + 图标/启动页 | 原样沿用，APK 可覆盖安装 |
| Preact / Vite / Capacitor / IndexedDB / Workbox | **已彻底删除** |

## 真机验收（OnePlus PHB110 / Android 16）

- 覆盖安装 v1.1.0 → v2.0.0 成功，`firstInstallTime` 保留，数据目录未丢。
- 冷启动 312ms 出首屏，无 `FATAL EXCEPTION`。
- 落盘数据库实测：4 天 / 13 块 / 20 动作 / 20 槽位 / 9 处缺省负重 / 群聚 `3+3`×2、`4+4`×2、`5+5`×1，`user_version=1`。
- 群聚两段打卡、轮间休息条、跨日跳块、模板"编辑"入口、导入/导出入口均在真机可点可用。

### 真机暴露并已修复的问题

1. **"跳过"文案被无障碍自动化劫持**：设备装有广告跳过服务（`hello.litiaotiao.app`），会把休息条上的"跳过"按钮自动点击，导致刚出现的休息条瞬间消失。已改名为"结束休息"，并加宽到 72dp。
2. **进行中会话误显示"上次训练未完成"横幅**：恢复逻辑已改为仅对 `PAUSED` 会话展示。
3. **休息条绘制**：初版用 `fillMaxWidth(fraction)` 画进度条，在 fraction=0 边界下表现异常，改为 `Canvas` 直接计算宽度，逻辑更可预测。

## 已知非阻塞项

- `targetSdk = 36`（SDK 37 平台已装但保持与 v1 一致，避免行为回归）。
- v1 的 `drawable*/splash.png` 保留但当前主题改用 `windowSplashScreenAnimatedIcon`，属预留资源。
- 架构与取舍详见 `README.md` 的「设计取舍」。
