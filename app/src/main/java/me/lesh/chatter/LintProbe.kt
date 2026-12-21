package me.lesh.chatter

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf

fun probeOwnClass(activity: MainActivity) {
    activity.overrideActivityTransition(0, 0, 0)
}

@Composable
fun ProbeCompose() {
    val state = mutableStateOf(1)
    Text("${state.value}")
}

@Composable
fun probeLowercase() {
    Text("x")
}

fun probeDetekt() {
    try {
        println("x")
    } catch (e: Exception) {
    }
}
