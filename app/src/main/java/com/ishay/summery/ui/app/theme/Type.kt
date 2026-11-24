package com.ishay.summery.ui.app.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.unit.sp

// System font stack (Roboto + Noto Sans Hebrew fallback) renders Hebrew well; line heights are
// raised because Hebrew with niqqud/mixed Latin clips at the Material defaults.
private val base = Typography()

internal val SummeryTypography = Typography(
    displaySmall = base.displaySmall.copy(lineHeight = 48.sp),
    headlineLarge = base.headlineLarge.copy(lineHeight = 44.sp),
    headlineMedium = base.headlineMedium.copy(lineHeight = 40.sp),
    headlineSmall = base.headlineSmall.copy(lineHeight = 36.sp),
    titleLarge = base.titleLarge.copy(lineHeight = 34.sp),
    titleMedium = base.titleMedium.copy(lineHeight = 26.sp),
    titleSmall = base.titleSmall.copy(lineHeight = 22.sp),
    bodyLarge = base.bodyLarge.copy(lineHeight = 28.sp),
    bodyMedium = base.bodyMedium.copy(lineHeight = 24.sp),
    bodySmall = base.bodySmall.copy(lineHeight = 20.sp),
    labelLarge = base.labelLarge.copy(lineHeight = 22.sp),
    labelMedium = base.labelMedium.copy(lineHeight = 20.sp),
    labelSmall = base.labelSmall.copy(lineHeight = 18.sp),
)
