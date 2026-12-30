package com.suyi.fit.domain.ai

import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.MuscleGroup

data class ReadinessInput(
    val sleepQuality: Int = 3,
    val fatigueLevel: Int = 2,
    val availableMinutes: Int = 60,
    val sorenessNote: String = "",
    val trainingGoalNote: String = ""
)

data class AiContextSummary(
    val payloadText: String,
    val approxTokens: Int,
    val includedSections: List<String>,
    val visibleDays: List<com.suyi.fit.domain.PlanDay> = emptyList()
)

sealed interface AiPlanOperation {
    data class UpdateBlock(
        val blockId: String,
        val roundsMin: Int? = null,
        val roundsMax: Int? = null,
        val restAfterRoundSec: Int? = null
    ) : AiPlanOperation

    data class UpdateSlot(
        val slotId: String,
        val targetWeightKg: Double? = null,
        val repsMin: Int? = null,
        val repsMax: Int? = null,
        val durationMin: Int? = null,
        val distanceMeters: Double? = null,
        val cueText: String? = null
    ) : AiPlanOperation

    data class ReplaceSlot(
        val slotId: String,
        val newExerciseName: String,
        val metric: MetricType = MetricType.WEIGHT_REPS,
        val laterality: Laterality = Laterality.BILATERAL,
        val muscleGroup: MuscleGroup = MuscleGroup.OTHER,
        val targetWeightKg: Double? = null,
        val repsMin: Int? = null,
        val repsMax: Int? = null,
        val durationMin: Int? = null,
        val distanceMeters: Double? = null
    ) : AiPlanOperation

    data class AddSlot(
        val blockId: String,
        val exerciseName: String,
        val metric: MetricType = MetricType.WEIGHT_REPS,
        val laterality: Laterality = Laterality.BILATERAL,
        val muscleGroup: MuscleGroup = MuscleGroup.OTHER,
        val targetWeightKg: Double? = null,
        val repsMin: Int? = null,
        val repsMax: Int? = null,
        val durationMin: Int? = null,
        val distanceMeters: Double? = null
    ) : AiPlanOperation

    data class RemoveSlot(
        val slotId: String
    ) : AiPlanOperation

    data class ReorderBlocks(
        val dayId: String,
        val blockIdsInOrder: List<String>
    ) : AiPlanOperation

    data class CreateDay(
        val title: String,
        val subtitle: String,
        val blocks: List<NewBlockSpec>
    ) : AiPlanOperation

    data class NewBlockSpec(
        val type: BlockType = BlockType.STRAIGHT,
        val roundsMin: Int = 3,
        val roundsMax: Int = 3,
        val restAfterRoundSec: Int = 90,
        val slots: List<NewSlotSpec>
    )

    data class NewSlotSpec(
        val exerciseName: String,
        val metric: MetricType = MetricType.WEIGHT_REPS,
        val laterality: Laterality = Laterality.BILATERAL,
        val muscleGroup: MuscleGroup = MuscleGroup.OTHER,
        val targetWeightKg: Double? = null,
        val repsMin: Int? = null,
        val repsMax: Int? = null,
        val durationMin: Int? = null,
        val distanceMeters: Double? = null
    )
}

data class AiPlanProposal(
    val explanation: String,
    val operations: List<AiPlanOperation>
)

data class AiPlanDiff(
    val scope: String,
    val before: String,
    val after: String
)

sealed interface AiValidationResult {
    data class Valid(
        val proposal: AiPlanProposal,
        val diffs: List<AiPlanDiff>
    ) : AiValidationResult

    data class Invalid(val reason: String) : AiValidationResult
}
