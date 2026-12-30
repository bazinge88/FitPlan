package com.suyi.fit.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.WarmupPlanner
import com.suyi.fit.domain.rpeLabel
import com.suyi.fit.platform.Haptics
import com.suyi.fit.ui.chart.ProgressionChart
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.FitTopBar
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.IconAction
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.SectionHeader
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens

/**
 * In-situ Peek：不打断当前训练状态机，半屏查看该动作曲线与上次逐组战绩。
 * 3.0 增强：PR 概览与热身建议只读展示，不写任何数据。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExercisePeekSheet(
    peek: PeekUi,
    haptics: Haptics,
    onDismiss: () -> Unit
) {
    val workingWeight = remember(peek.lastSets) {
        peek.lastSets.lastOrNull { (it.actualWeightKg ?: 0.0) > 0.0 }?.actualWeightKg
    }
    val warmups = remember(workingWeight) {
        workingWeight?.let { WarmupPlanner.plan(it) } ?: emptyList()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FitDimens.ScreenPadding)
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            FitTopBar(
                title = peek.exerciseName,
                subtitle = metricLabel(peek.metric),
                actions = { IconAction(FitIcon.CLOSE, "关闭动作预览", onDismiss) }
            )

            FitCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = FitDimens.CardPadding, vertical = 12.dp)
            ) {
                Row(Modifier.fillMaxWidth()) {
                    peek.prTiles().forEachIndexed { index, tile ->
                        Column(Modifier.weight(1f)) {
                            MicroLabel(tile.label, color = FitColors.TextTertiary)
                            Spacer(Modifier.height(2.dp))
                            NumericText(
                                text = tile.value + (tile.unit?.let { " $it" } ?: ""),
                                size = 16,
                                color = if (index == 0) FitColors.Pr else FitColors.TextPrimary
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(FitDimens.GapMd))

            ProgressionChart(
                points = peek.points,
                metricType = peek.metric,
                haptics = haptics,
                chartHeight = 180
            )

            Spacer(Modifier.height(FitDimens.GapMd))
            Hairline()
            Spacer(Modifier.height(FitDimens.GapMd))

            if (warmups.isNotEmpty()) {
                SectionHeader(
                    title = "建议热身",
                    subtitle = "按 ${formatNumber(workingWeight ?: 0.0)}kg 估算"
                )
                Spacer(Modifier.height(FitDimens.GapXs))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    warmups.forEach { set ->
                        Text(
                            text = "${set.percent}% · ${formatNumber(set.weightKg)}kg × ${set.reps}",
                            style = MaterialTheme.typography.labelMedium,
                            color = FitColors.TextSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(FitDimens.SmallRadius))
                                .background(FitColors.Surface)
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                Spacer(Modifier.height(FitDimens.GapMd))
            }

            SectionHeader(
                title = "上次战绩",
                subtitle = if (peek.lastSets.isEmpty()) null else "${peek.lastSets.size} 组"
            )
            Spacer(Modifier.height(FitDimens.GapXs))
            if (peek.lastSets.isEmpty()) {
                MicroLabel("还没有历史记录，这次就是基线", color = FitColors.TextSecondary)
            } else {
                FitCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = FitDimens.CardPadding, vertical = 6.dp)
                ) {
                    peek.lastSets.forEachIndexed { index, set ->
                        if (index > 0) Hairline()
                        SetRow(set)
                    }
                }
            }
            Spacer(Modifier.height(FitDimens.GapMd))
        }
    }
}

private data class PrTile(val label: String, val value: String, val unit: String?)

private fun PeekUi.prTiles(): List<PrTile> = when (metric) {
    MetricType.WEIGHT_REPS -> listOf(
        PrTile("最大负重", pr.maxWeightKg?.let(::formatNumber) ?: "—", "kg"),
        PrTile("估算极限", pr.bestE1RmKg?.let(::formatNumber) ?: "—", "kg"),
        PrTile("累计组数", pr.totalSets.toString(), "组")
    )
    MetricType.ISOMETRIC_SEC -> listOf(
        PrTile("最长保持", pr.maxDurationSec?.toString() ?: "—", "秒"),
        PrTile("最大负重", pr.maxWeightKg?.let(::formatNumber) ?: "—", "kg"),
        PrTile("累计组数", pr.totalSets.toString(), "组")
    )
    MetricType.DISTANCE_M -> listOf(
        PrTile("最远距离", pr.maxDistanceMeters?.let(::formatNumber) ?: "—", "米"),
        PrTile("最大负重", pr.maxWeightKg?.let(::formatNumber) ?: "—", "kg"),
        PrTile("累计组数", pr.totalSets.toString(), "组")
    )
}

@Composable
private fun SetRow(set: LoggedSetEntity) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        NumericText(text = "R" + set.roundIndex, size = 13, color = FitColors.TextTertiary)
        Spacer(Modifier.width(12.dp))
        NumericText(text = setSummary(set), size = 15, color = FitColors.TextPrimary)
        Spacer(Modifier.weight(1f))
        val rpe = set.rpe
        if (rpe != null) {
            val label = rpeLabel(rpe)
            Text(
                text = (if (label.isNotBlank()) label + " · " else "") + "RPE " + rpe,
                style = MaterialTheme.typography.bodySmall,
                color = FitColors.Info
            )
        }
    }
}

private fun setSummary(set: LoggedSetEntity): String = when (set.primaryMetricSnapshot) {
    MetricType.WEIGHT_REPS -> {
        val weight = set.actualWeightKg?.let { formatNumber(it) + "kg" } ?: "待填"
        val reps = set.clusterSplitsDone ?: set.actualReps?.toString().orEmpty()
        weight + " × " + reps
    }
    MetricType.ISOMETRIC_SEC -> {
        val weight = set.actualWeightKg?.let { formatNumber(it) + "kg " } ?: ""
        weight + (set.actualDurationSec ?: 0) + " 秒"
    }
    MetricType.DISTANCE_M -> {
        val weight = set.actualWeightKg?.let { formatNumber(it) + "kg " } ?: ""
        val distance = set.actualDistanceMeters?.let { formatNumber(it) } ?: "0"
        weight + distance + " 米"
    }
}

private fun formatNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

private fun metricLabel(metric: MetricType): String = when (metric) {
    MetricType.WEIGHT_REPS -> "负重 × 次数"
    MetricType.ISOMETRIC_SEC -> "等长保持"
    MetricType.DISTANCE_M -> "负重 / 距离"
}
