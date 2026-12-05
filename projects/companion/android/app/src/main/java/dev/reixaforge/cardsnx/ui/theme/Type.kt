package dev.reixaforge.cardsnx.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.reixaforge.cardsnx.R

/** One weight of the bundled variable Lexend (`res/font/lexend.ttf`), set through its `wght` axis. */
@OptIn(ExperimentalTextApi::class)
private fun lexend(weight: FontWeight) = Font(
    resId = R.font.lexend,
    weight = weight,
    // A font that can't be read falls back to the system font instead of failing the screen.
    loadingStrategy = FontLoadingStrategy.OptionalLocal,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val Lexend = FontFamily(
    lexend(FontWeight.Light),
    lexend(FontWeight.Normal),
    lexend(FontWeight.Medium),
    lexend(FontWeight.SemiBold),
    lexend(FontWeight.Bold),
    lexend(FontWeight.ExtraBold),
)

private fun style(size: Int, weight: FontWeight, line: Int, spacing: Double = 0.0) = TextStyle(
    fontFamily = Lexend,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = spacing.em,
)

/** Sizes follow the page: 24 header, 21–22 big names, 18 sections, 15–16 body, 12–13 labels. */
val CardsTypography = Typography(
    displaySmall = style(34, FontWeight.Bold, 40, -0.02),
    headlineLarge = style(28, FontWeight.Bold, 34, -0.02),
    headlineMedium = style(24, FontWeight.Bold, 30, -0.02),
    headlineSmall = style(21, FontWeight.Bold, 26, -0.01),
    titleLarge = style(19, FontWeight.Bold, 24),
    titleMedium = style(17, FontWeight.SemiBold, 22),
    titleSmall = style(15, FontWeight.SemiBold, 20),
    bodyLarge = style(16, FontWeight.Normal, 23),
    bodyMedium = style(14, FontWeight.Normal, 20),
    bodySmall = style(13, FontWeight.Normal, 18),
    labelLarge = style(15, FontWeight.SemiBold, 20),
    labelMedium = style(12, FontWeight.Bold, 16, 0.1),
    labelSmall = style(11, FontWeight.SemiBold, 14),
)
