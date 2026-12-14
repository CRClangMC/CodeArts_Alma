package com.alma.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// 温暖背景（米黄）+ 浅绿容器 + 深灰前景（对比度≥4.5:1），spec 5.10
val WarmBg = Color(0xFFFFF8E7)
val WarmGreen = Color(0xFFE8F5E9)
val WarmPrimary = Color(0xFF0B4FBF)
val WarmText = Color(0xFF111111)

private val AlmaColors = lightColorScheme(
    primary = WarmPrimary,
    onPrimary = Color.White,
    background = WarmBg,
    surface = WarmGreen,
    onBackground = WarmText,
    onSurface = WarmText,
)

private val AlmaTypography = Typography(
    titleLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold),
    bodyLarge = TextStyle(fontSize = 26.sp),
    bodyMedium = TextStyle(fontSize = 22.sp),
)

@Composable
fun AlmaWarmTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AlmaColors, typography = AlmaTypography, content = content)
}