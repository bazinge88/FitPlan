package com.suyi.fit.ui.workout

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.domain.MetricType
import com.suyi.fit.platform.Haptics
import com.suyi.fit.ui.chart.ProgressionChart
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.numericStyle

/**
 * In-situ Peek：不打断当前训练状态机，半屏查看该动作曲线与上次逐组战绩。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExercisePeekSheet(
    peek: PeekUi,
    haptics: Haptics,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text(
                text = peek.exerciseName,
                style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
                color = FitColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            MicroLabel(metricLabel(peek.metric), color = FitColors.TextSecondary)
            Spacer(Modifier.height(16.dp))

            ProgressionChart(
                points = peek.points,
                metricType = peek.metric,
                haptics = haptics,
                chartHeight = 180
            )

            Spacer(Modifier.height(20.dp))
            Hairline()
            Spacer(Modifier.height(12.dp))
            MicroLabel("上次完整战绩")
            Spacer(Modifier.height(8.dp))
            if (peek.lastSets.isEmpty()) {
                MicroLabel("还没有历史记录，这次就是基线", color = FitColors.TextSecondary)
            } else {
                peek.lastSets.forEach { set ->
                    SetRow(set)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SetRow(set: LoggedSetEntity) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MicroLabel("R" + set.roundIndex, color = FitColors.TextSecondary)
        Spacer(Modifier.width(12.dp))
        NumericText(text = setSummary(set), size = 15, color = FitColors.TextPrimary)
    }
}

private fun setSummary(set: LoggedSetEntity): String = when (set.primaryMetricSnapshot) {
    MetricType.WEIGHT_REPS -> {
        val weight = set.actualWeightKg?.let { formatNumber(it) } ?: "自重"
        val reps = set.clusterSplitsDone ?: set.actualReps?.toString().orEmpty()
        weight + "kg × " + reps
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
