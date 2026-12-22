package com.medusko.lagatron.model

enum class ThemeMode(val title: String) {
    SYSTEM("System"),
    DARK("Dark"),
    OLED("Dark OLED"),
    LIGHT("Light");

    fun nextQuickToggle(systemInDark: Boolean): ThemeMode = when (this) {
        DARK -> OLED
        OLED -> LIGHT
        LIGHT -> DARK
        SYSTEM -> if (systemInDark) OLED else DARK
    }
}
