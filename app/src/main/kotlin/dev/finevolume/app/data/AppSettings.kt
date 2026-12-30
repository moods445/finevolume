package dev.finevolume.app.data

data class AppSettings(
    val mediaResolution: Int = 120,
    val mediaIncrement: Int = 1,
    val longPressRepeatIntervalMs: Int = 60,
    val hapticLevel: Int = 1,
    val isEnabled: Boolean = true
)
