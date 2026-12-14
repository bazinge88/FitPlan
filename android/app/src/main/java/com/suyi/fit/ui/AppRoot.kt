package com.suyi.fit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.suyi.fit.di.AppContainer
import com.suyi.fit.ui.history.HistoryScreen
import com.suyi.fit.ui.history.HistoryViewModel
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.numericStyle
import com.suyi.fit.ui.workout.TodayScreen
import com.suyi.fit.ui.workout.WorkoutViewModel

private const val TAB_TODAY = 0
private const val TAB_HISTORY = 1

@Composable
fun AppRoot(container: AppContainer) {
    var tab by rememberSaveable { mutableIntStateOf(TAB_TODAY) }

    val workoutViewModel: WorkoutViewModel = viewModel(
        factory = viewModelFactory { initializer { WorkoutViewModel(container) } }
    )
    val historyViewModel: HistoryViewModel = viewModel(
        factory = viewModelFactory { initializer { HistoryViewModel(container) } }
    )

    Scaffold(
        containerColor = FitColors.Black,
        bottomBar = {
            BottomTabs(tab = tab, onSelect = { tab = it })
        }
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .background(FitColors.Black)
                .padding(padding)
        ) {
            when (tab) {
                TAB_TODAY -> TodayScreen(vm = workoutViewModel, haptics = container.haptics)
                else -> HistoryScreen(vm = historyViewModel, haptics = container.haptics)
            }
        }
    }
}

@Composable
private fun BottomTabs(tab: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(FitColors.Black)
            .navigationBarsPadding()
            .height(56.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TabItem("今日训练", tab == TAB_TODAY, Modifier.weight(1f)) { onSelect(TAB_TODAY) }
        TabItem("历史 / 曲线", tab == TAB_HISTORY, Modifier.weight(1f)) { onSelect(TAB_HISTORY) }
    }
}

@Composable
private fun TabItem(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = numericStyle(13),
            color = if (active) FitColors.TextPrimary else FitColors.TextSecondary
        )
        if (active) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(0.4f)
                    .height(2.dp)
                    .background(FitColors.Signal)
            )
        }
    }
}
