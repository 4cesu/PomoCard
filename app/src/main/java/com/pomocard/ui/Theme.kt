package com.pomocard.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.pomocard.R
import com.pomocard.data.AppTheme

/** The approved colours, from section 5 of plan.md and design/mockups.html. */
data class Palette(
    val background: Color,
    val card: Color,
    val text: Color,
    val softText: Color,
    val main: Color,
    val onMain: Color,
    val pale: Color,
    val line: Color,
    val leaf: Color,
    val danger: Color,
    val isDark: Boolean = false,
)

val AppTheme.palette: Palette
    get() = when (this) {
        AppTheme.White -> Palette(
            Color(0xFFFFFFFF), Color(0xFFF5F5F7), Color(0xFF1D1B20), Color(0xFF5E5963), Color(0xFFC22A45),
            Color(0xFFFFFFFF), Color(0xFFFBE3E7), Color(0xFFDCDAE0), Color(0xFF23744A), Color(0xFFB3261E),
        )
        AppTheme.Dark -> Palette(
            Color(0xFF121316), Color(0xFF1D1F24), Color(0xFFECEDEF), Color(0xFFA9ACB5), Color(0xFFFF8A9B),
            Color(0xFF3B0711), Color(0xFF43262D), Color(0xFF383B43), Color(0xFF6FCE9B), Color(0xFFFFB4AB),
            isDark = true,
        )
        AppTheme.Blue -> Palette(
            Color(0xFFEAF2FF), Color(0xFFFFFFFF), Color(0xFF0F2344), Color(0xFF43587C), Color(0xFF1F57C8),
            Color(0xFFFFFFFF), Color(0xFFCFE0FF), Color(0xFFC0D2EF), Color(0xFF1F6D47), Color(0xFFB3261E),
        )
        AppTheme.Pink -> Palette(
            Color(0xFFFFEFF3), Color(0xFFFFFFFF), Color(0xFF3D1422), Color(0xFF76485A), Color(0xFFB8275A),
            Color(0xFFFFFFFF), Color(0xFFFFD5E0), Color(0xFFF1C3D0), Color(0xFF236C47), Color(0xFFB3261E),
        )
    }

@OptIn(ExperimentalTextApi::class)
private fun family(resource: Int, vararg weights: Int) = FontFamily(
    weights.map { weight ->
        Font(
            resource,
            FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
        )
    },
)

private val Gabarito = family(R.font.gabarito, 600, 700)
private val Atkinson = family(R.font.atkinson_next, 400, 600, 700)

private val PomocardType = Typography().run {
    fun TextStyle.body(size: Int, line: Int, weight: Int = 400) = copy(
        fontFamily = Atkinson, fontWeight = FontWeight(weight),
        fontSize = size.sp, lineHeight = line.sp, letterSpacing = 0.sp,
    )
    fun TextStyle.heading(size: Int, line: Int, weight: Int = 700) = copy(
        fontFamily = Gabarito, fontWeight = FontWeight(weight),
        fontSize = size.sp, lineHeight = line.sp, letterSpacing = 0.sp,
    )
    copy(
        displaySmall = displaySmall.heading(36, 40),
        headlineMedium = headlineMedium.heading(30, 35),
        headlineSmall = headlineSmall.heading(24, 30),
        titleLarge = titleLarge.heading(20, 25, 600),
        titleMedium = titleMedium.body(17, 23, 600),
        bodyLarge = bodyLarge.body(17, 25),
        bodyMedium = bodyMedium.body(16, 23),
        bodySmall = bodySmall.body(15, 21),
        labelLarge = labelLarge.body(17, 22, 600),
        labelMedium = labelMedium.body(14, 18, 600),
        labelSmall = labelSmall.body(14, 18),
    )
}

@Composable
fun PomocardTheme(theme: AppTheme, content: @Composable () -> Unit) {
    val p = theme.palette
    val base = if (p.isDark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = p.main,
            onPrimary = p.onMain,
            primaryContainer = p.pale,
            onPrimaryContainer = p.text,
            secondary = p.main,
            onSecondary = p.onMain,
            secondaryContainer = p.pale,
            onSecondaryContainer = p.text,
            tertiary = p.leaf,
            background = p.background,
            onBackground = p.text,
            surface = p.background,
            onSurface = p.text,
            onSurfaceVariant = p.softText,
            surfaceContainerLowest = p.card,
            surfaceContainerLow = p.card,
            surfaceContainer = p.card,
            surfaceContainerHigh = p.card,
            surfaceContainerHighest = p.card,
            outline = p.softText,
            outlineVariant = p.line,
            error = p.danger,
        ),
        typography = PomocardType,
        content = content,
    )
}
