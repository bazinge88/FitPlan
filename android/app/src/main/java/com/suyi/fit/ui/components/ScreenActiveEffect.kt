package com.suyi.fit.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * 只在页面可见且 App 处于前台（STARTED）时允许 ViewModel 订阅 Room / 遥测 Flow。
 * 切 Tab、进后台、锁屏都会取消上游订阅，避免空闲 CPU 与内存抖动；不改变任何显示。
 */
@Composable
internal fun ScreenActiveEffect(setActive: (Boolean) -> Unit) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val lifecycle = owner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> setActive(true)
                Lifecycle.Event.ON_STOP -> setActive(false)
                else -> Unit
            }
        }
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) setActive(true)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            setActive(false)
        }
    }
}
