package com.suyi.fit.domain.ai

import com.suyi.fit.data.backup.Json
import com.suyi.fit.data.backup.JsonValue
import com.suyi.fit.data.backup.array
import com.suyi.fit.data.backup.asObject
import com.suyi.fit.data.backup.asStringOrNull
import com.suyi.fit.data.backup.double
import com.suyi.fit.data.backup.int
import com.suyi.fit.data.backup.string
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.MuscleGroup
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.PlanSlot

/**
 * AI 输出解析与本地规则校验：
 * 绝不允许模型直接执行 SQL 或任意代码，所有修改必须通过强类型校验与边界夹取，并产出可审查的 Diff。
 */
object AiProposalValidator {

    fun parseAndValidate(rawResponse: String, currentDays: List<PlanDay>): AiValidationResult {
        val jsonText = extractJsonObject(rawResponse)
            ?: return AiValidationResult.Invalid("模型未返回合法 JSON 结构，请重试或调整提示词")
        val root = Json.parse(jsonText)?.asObject()
            ?: return AiValidationResult.Invalid("JSON 解析失败，已拒绝修改计划")

        val explanation = root.string("explanation")?.trim().orEmpty()
        if (explanation.isBlank()) {
            return AiValidationResult.Invalid("模型回复缺少训练分析说明")
        }

        val rawOps = (root.fields["operations"] as? JsonValue.Arr)?.items
            ?: return AiValidationResult.Invalid("回复缺少 operations 数组，未修改计划")
        if (rawOps.size > 32) return AiValidationResult.Invalid("单次修改过多，请拆分请求")
        val dayById = currentDays.associateBy { it.id }
        val blockById = mutableMapOf<String, Pair<PlanDay, PlanBlock>>()
        val slotById = mutableMapOf<String, Triple<PlanDay, PlanBlock, PlanSlot>>()
        for (day in currentDays) {
            for (block in day.blocks) {
                blockById[block.id] = day to block
                for (slot in block.slots) {
                    slotById[slot.id] = Triple(day, block, slot)
                }
            }
        }

        val operations = mutableListOf<AiPlanOperation>()
        val diffs = mutableListOf<AiPlanDiff>()

        val editedSlots = mutableSetOf<String>()
        val editedBlocks = mutableSetOf<String>()
        val reorderedDays = mutableSetOf<String>()
        val slotCounts = blockById.mapValues { it.value.second.slots.size }.toMutableMap()
        for (item in rawOps) {
            val obj = item.asObject()
                ?: return AiValidationResult.Invalid("operations 中包含非对象元素")
            val opType = obj.string("type")?.trim()?.uppercase()
                ?: return AiValidationResult.Invalid("操作缺少 type 字段")

            val uniqueTarget = when (opType) {
                "UPDATE_SLOT", "REPLACE_SLOT", "REMOVE_SLOT" -> obj.string("slotId")?.let(editedSlots::add)
                "UPDATE_BLOCK" -> obj.string("blockId")?.let(editedBlocks::add)
                "REORDER_BLOCKS" -> obj.string("dayId")?.let(reorderedDays::add)
                else -> null
            }
            if (uniqueTarget == false) return AiValidationResult.Invalid("同一目标出现多次修改，请合并后重试")
            when (opType) {
                "UPDATE_BLOCK" -> {
                    val blockId = obj.string("blockId") ?: return AiValidationResult.Invalid("UPDATE_BLOCK 缺少 blockId")
                    val (day, block) = blockById[blockId]
                        ?: return AiValidationResult.Invalid("动作块不存在：$blockId")
                    val rMin = obj.int("roundsMin")?.coerceIn(1, Invariants.MAX_ROUNDS)
                    val rMax = obj.int("roundsMax")?.coerceIn(1, Invariants.MAX_ROUNDS)
                    val restSec = obj.int("restAfterRoundSec")?.coerceIn(15, 600)
                    val finalMin = rMin ?: block.roundsMin
                    val finalMax = (rMax ?: maxOf(block.roundsMax, finalMin)).coerceAtLeast(finalMin)
                    val finalRest = restSec ?: block.restAfterRoundSec
                    if (finalMin == block.roundsMin && finalMax == block.roundsMax && finalRest == block.restAfterRoundSec) {
                        continue
                    }
                    operations += AiPlanOperation.UpdateBlock(blockId, finalMin, finalMax, finalRest)
                    val blockTitle = "${day.title} · ${block.slots.joinToString("/") { it.name }.ifBlank { block.typeLabel }}"
                    diffs += AiPlanDiff(
                        scope = blockTitle,
                        before = "${formatRounds(block.roundsMin, block.roundsMax)} · 休息 ${block.restAfterRoundSec}s",
                        after = "${formatRounds(finalMin, finalMax)} · 休息 ${finalRest}s"
                    )
                }

                "UPDATE_SLOT" -> {
                    val slotId = obj.string("slotId") ?: return AiValidationResult.Invalid("UPDATE_SLOT 缺少 slotId")
                    val (day, _, slot) = slotById[slotId]
                        ?: return AiValidationResult.Invalid("槽位不存在：$slotId")
                    val w = obj.double("targetWeightKg")?.let { Invariants.snapHalfKg(Invariants.clampWeightKg(it) ?: 0.0) }
                    val rMin = obj.int("repsMin")?.let { Invariants.clampReps(it) }
                    val rMax = obj.int("repsMax")?.let { max -> Invariants.clampReps(max)?.let { m -> maxOf(rMin ?: slot.repsMin ?: 1, m) } }
                    val dMin = obj.int("durationMin")?.let { Invariants.clampDurationSec(it) }
                    val dist = obj.double("distanceMeters")?.let { Invariants.clampDistanceMeters(it) }
                    val cue = obj.string("cueText")?.trim()?.take(Invariants.MAX_CUE_LENGTH)?.ifBlank { null }

                    if ((slot.metric != MetricType.WEIGHT_REPS && (rMin != null || rMax != null)) ||
                        (slot.metric != MetricType.ISOMETRIC_SEC && dMin != null) ||
                        (slot.metric != MetricType.DISTANCE_M && dist != null)) {
                        return AiValidationResult.Invalid("目标单位与动作不匹配：${slot.name}")
                    }
                    if (slot.isCluster && (rMin != null || rMax != null)) {
                        return AiValidationResult.Invalid("群聚组需手动修改分段次数")
                    }
                    if (rMin == null && rMax != null) return AiValidationResult.Invalid("调整次数请同时给出 repsMin")
                    if ((w == null || w == slot.targetWeightKg) &&
                        (rMin == null || (rMin == slot.repsMin && (rMax ?: rMin) == slot.repsMax)) &&
                        (dMin == null || (dMin == slot.durationMin && dMin == slot.durationMax)) &&
                        (dist == null || dist == slot.distanceMeters) && (cue == null || cue == slot.cueText)) continue
                    operations += AiPlanOperation.UpdateSlot(slotId, w, rMin, rMax, dMin, dist, cue)
                    val beforeDesc = buildString {
                        append(slot.targetWeightKg?.let { "${Invariants.formatWeight(it)}kg" } ?: "自重/待填")
                        append(" · ").append(slot.targetLabel)
                    }
                    val afterDesc = buildString {
                        val nw = w ?: slot.targetWeightKg
                        append(nw?.let { "${Invariants.formatWeight(it)}kg" } ?: "自重/待填")
                        if (rMin != null) {
                            append(" · ").append(if (rMax != null && rMax != rMin) "$rMin-${rMax}次" else "${rMin}次")
                        } else if (dMin != null) {
                            append(" · ${dMin}秒")
                        } else if (dist != null) {
                            append(" · ${Invariants.formatWeight(dist)}米")
                        } else {
                            append(" · ").append(slot.targetLabel)
                        }
                        if (cue != null) append(" · 提示:$cue")
                    }
                    diffs += AiPlanDiff("${day.title} · ${slot.name}", beforeDesc, afterDesc)
                }

                "REPLACE_SLOT" -> {
                    val slotId = obj.string("slotId") ?: return AiValidationResult.Invalid("REPLACE_SLOT 缺少 slotId")
                    val (day, _, slot) = slotById[slotId]
                        ?: return AiValidationResult.Invalid("槽位不存在：$slotId")
                    val newName = Invariants.normaliseName(obj.string("newExerciseName").orEmpty())
                    if (newName.isBlank()) return AiValidationResult.Invalid("REPLACE_SLOT 缺少新动作名称")
                    val metric = parseMetric(obj.string("metric")) ?: slot.metric
                    val lat = parseLaterality(obj.string("laterality")) ?: slot.laterality
                    val group = MuscleGroup.from(obj.string("muscleGroup"))
                    val w = obj.double("targetWeightKg")?.let { Invariants.snapHalfKg(Invariants.clampWeightKg(it) ?: 0.0) }
                    val rMin = obj.int("repsMin")?.let { Invariants.clampReps(it) } ?: slot.repsMin
                    val rMax = obj.int("repsMax")?.let { Invariants.clampReps(it) }?.let { max ->
                        rMin?.let { min -> maxOf(min, max) } ?: max
                    } ?: rMin
                    val seconds = if (metric == MetricType.ISOMETRIC_SEC) Invariants.clampDurationSec(obj.int("durationMin")) ?: 30 else null
                    val meters = if (metric == MetricType.DISTANCE_M) Invariants.clampDistanceMeters(obj.double("distanceMeters")) ?: 30.0 else null
                    val target = targetLabel(w, rMin, rMax, seconds, meters)
                    operations += AiPlanOperation.ReplaceSlot(slotId, newName, metric, lat, group, w, rMin, rMax, seconds, meters)
                    diffs += AiPlanDiff(
                        scope = "${day.title} · ${slot.code}",
                        before = "${slot.name} (${slot.targetWeightKg?.let { "${Invariants.formatWeight(it)}kg" } ?: "自重"})",
                        after = "$newName ($target)"
                    )
                }

                "ADD_SLOT" -> {
                    val blockId = obj.string("blockId") ?: return AiValidationResult.Invalid("ADD_SLOT 缺少 blockId")
                    val (day, block) = blockById[blockId]
                        ?: return AiValidationResult.Invalid("动作块不存在：$blockId")
                    val name = Invariants.normaliseName(obj.string("exerciseName").orEmpty())
                    if (name.isBlank()) return AiValidationResult.Invalid("ADD_SLOT 缺少动作名称")
                    val metric = parseMetric(obj.string("metric")) ?: MetricType.WEIGHT_REPS
                    val lat = parseLaterality(obj.string("laterality")) ?: Laterality.BILATERAL
                    val group = MuscleGroup.from(obj.string("muscleGroup"))
                    val w = obj.double("targetWeightKg")?.let { Invariants.snapHalfKg(Invariants.clampWeightKg(it) ?: 0.0) }
                    val rMin = obj.int("repsMin")?.let { Invariants.clampReps(it) } ?: 8
                    val rMax = obj.int("repsMax")?.let { Invariants.clampReps(it) }?.let { maxOf(rMin, it) } ?: rMin
                    slotCounts[blockId] = slotCounts.getValue(blockId) + 1
                    val seconds = if (metric == MetricType.ISOMETRIC_SEC) Invariants.clampDurationSec(obj.int("durationMin")) ?: 30 else null
                    val meters = if (metric == MetricType.DISTANCE_M) Invariants.clampDistanceMeters(obj.double("distanceMeters")) ?: 30.0 else null
                    val target = targetLabel(w, rMin, rMax, seconds, meters)
                    operations += AiPlanOperation.AddSlot(blockId, name, metric, lat, group, w, rMin, rMax, seconds, meters)
                    diffs += AiPlanDiff(
                        scope = "${day.title} · ${block.typeLabel}",
                        before = "原 ${block.slots.size} 个动作",
                        after = "新增 $name ($target)"
                    )
                }

                "REMOVE_SLOT" -> {
                    val slotId = obj.string("slotId") ?: return AiValidationResult.Invalid("REMOVE_SLOT 缺少 slotId")
                    val (day, _, slot) = slotById[slotId]
                        ?: return AiValidationResult.Invalid("槽位不存在：$slotId")
                    val parentId = slotById.getValue(slotId).second.id
                    slotCounts[parentId] = slotCounts.getValue(parentId) - 1
                    operations += AiPlanOperation.RemoveSlot(slotId)
                    diffs += AiPlanDiff(
                        scope = "${day.title} · ${slot.code}",
                        before = slot.name,
                        after = "移除动作"
                    )
                }

                "REORDER_BLOCKS" -> {
                    val dayId = obj.string("dayId") ?: return AiValidationResult.Invalid("REORDER_BLOCKS 缺少 dayId")
                    val day = dayById[dayId] ?: return AiValidationResult.Invalid("训练日不存在：$dayId")
                    val ids = obj.array("blockIdsInOrder").mapNotNull { it.asStringOrNull() }
                    val existingIds = day.blocks.map { it.id }.toSet()
                    if (ids.size != existingIds.size || ids.toSet() != existingIds) {
                        return AiValidationResult.Invalid("REORDER_BLOCKS 动作块列表与原训练日不匹配")
                    }
                    if (ids == day.blocks.map { it.id }) continue
                    operations += AiPlanOperation.ReorderBlocks(dayId, ids)
                    val byId = day.blocks.associateBy { it.id }
                    val afterNames = ids.mapNotNull { byId[it]?.slots?.firstOrNull()?.name }.joinToString(" → ")
                    diffs += AiPlanDiff(
                        scope = "${day.title} · 动作顺序",
                        before = day.blocks.mapNotNull { it.slots.firstOrNull()?.name }.joinToString(" → "),
                        after = afterNames
                    )
                }

                "CREATE_DAY" -> {
                    val title = Invariants.normaliseName(obj.string("title").orEmpty())
                    if (title.isBlank()) return AiValidationResult.Invalid("CREATE_DAY 缺少标题")
                    val subtitle = obj.string("subtitle")?.trim()?.take(60).orEmpty()
                    val blocksArr = obj.array("blocks")
                    if (blocksArr.isEmpty()) return AiValidationResult.Invalid("CREATE_DAY 至少需要 1 个动作块")
                    val specs = mutableListOf<AiPlanOperation.NewBlockSpec>()
                    for (bVal in blocksArr) {
                        val bObj = bVal.asObject() ?: return AiValidationResult.Invalid("CREATE_DAY blocks 元素无效")
                        val bType = parseBlockType(bObj.string("blockType")) ?: BlockType.STRAIGHT
                        val rMin = (bObj.int("roundsMin") ?: 3).coerceIn(1, Invariants.MAX_ROUNDS)
                        val rMax = (bObj.int("roundsMax") ?: rMin).coerceIn(rMin, Invariants.MAX_ROUNDS)
                        val rest = (bObj.int("restAfterRoundSec") ?: 90).coerceIn(15, 600)
                        val slotsArr = bObj.array("slots")
                        if (slotsArr.isEmpty()) return AiValidationResult.Invalid("CREATE_DAY 块内至少需要 1 个动作")
                        val slotSpecs = slotsArr.map { sVal ->
                            val sObj = sVal.asObject() ?: return AiValidationResult.Invalid("CREATE_DAY slots 元素无效")
                            val sName = Invariants.normaliseName(sObj.string("exerciseName").orEmpty())
                            if (sName.isBlank()) return AiValidationResult.Invalid("新建动作名称不能为空")
                            val sMetric = parseMetric(sObj.string("metric")) ?: MetricType.WEIGHT_REPS
                            val sLat = parseLaterality(sObj.string("laterality")) ?: Laterality.BILATERAL
                            val sGroup = MuscleGroup.from(sObj.string("muscleGroup"))
                            val w = sObj.double("targetWeightKg")?.let { Invariants.snapHalfKg(Invariants.clampWeightKg(it) ?: 0.0) }
                            val srMin = sObj.int("repsMin")?.let { Invariants.clampReps(it) } ?: if (sMetric == MetricType.WEIGHT_REPS) 8 else null
                            val srMax = sObj.int("repsMax")?.let { Invariants.clampReps(it) }?.let { max ->
                                srMin?.let { min -> maxOf(min, max) } ?: max
                            } ?: srMin
                            val dMin = sObj.int("durationMin")?.let { Invariants.clampDurationSec(it) } ?: if (sMetric == MetricType.ISOMETRIC_SEC) 30 else null
                            val dist = sObj.double("distanceMeters")?.let { Invariants.clampDistanceMeters(it) } ?: if (sMetric == MetricType.DISTANCE_M) 30.0 else null
                            AiPlanOperation.NewSlotSpec(sName, sMetric, sLat, sGroup, w, srMin, srMax, dMin, dist)
                        }
                        specs += AiPlanOperation.NewBlockSpec(bType, rMin, rMax, rest, slotSpecs)
                    }
                    operations += AiPlanOperation.CreateDay(title, subtitle, specs)
                    val totalExercises = specs.sumOf { it.slots.size }
                    diffs += AiPlanDiff(
                        scope = "新建训练日 · $title",
                        before = "无",
                        after = "${specs.size} 块 · $totalExercises 个动作" + specs.joinToString("") { b ->
                            "\n${formatRounds(b.roundsMin, b.roundsMax)} · 休息 ${b.restAfterRoundSec}s · " +
                                b.slots.joinToString(" / ") { slot ->
                                    "${slot.exerciseName} ${targetLabel(slot.targetWeightKg, slot.repsMin, slot.repsMax, slot.durationMin, slot.distanceMeters)}"
                                }
                        }
                    )
                }

                else -> return AiValidationResult.Invalid("不支持的操作类型：$opType")
            }
        }

        if (slotCounts.any { (id, count) -> count == 0 && blockById.getValue(id).second.slots.isNotEmpty() }) {
            return AiValidationResult.Invalid("不能清空动作块，可改为替换动作")
        }
        return AiValidationResult.Valid(AiPlanProposal(explanation, operations), diffs)
    }

    internal fun extractJsonObject(raw: String): String? {
        val trimmed = raw.trim()
        // Android ICU 与 JVM 对未转义大括号的处理不同。只接受单个对象或完整代码围栏。
        val body = if (trimmed.startsWith("```") && trimmed.endsWith("```") && trimmed.length >= 6) {
            trimmed.substring(3, trimmed.length - 3).trim()
                .let { if (it.startsWith("json", ignoreCase = true)) it.drop(4).trim() else it }
        } else trimmed
        return body.takeIf { it.startsWith('{') && it.endsWith('}') }
    }

    private fun targetLabel(weight: Double?, min: Int?, max: Int?, seconds: Int?, meters: Double?): String {
        val target = when {
            seconds != null -> "${seconds}秒"
            meters != null -> "${meters}米"
            min != null && max != null && max != min -> "$min-${max}次"
            else -> "${min ?: 8}次"
        }
        return weight?.let { "${Invariants.formatWeight(it)}kg · $target" } ?: target
    }

    private fun formatRounds(min: Int, max: Int): String = if (min == max) "${min}轮" else "$min-${max}轮"

    private fun parseMetric(raw: String?): MetricType? =
        raw?.trim()?.uppercase()?.let { runCatching { MetricType.valueOf(it) }.getOrNull() }

    private fun parseLaterality(raw: String?): Laterality? =
        raw?.trim()?.uppercase()?.let { runCatching { Laterality.valueOf(it) }.getOrNull() }

    private fun parseBlockType(raw: String?): BlockType? =
        raw?.trim()?.uppercase()?.let { runCatching { BlockType.valueOf(it) }.getOrNull() }
}
