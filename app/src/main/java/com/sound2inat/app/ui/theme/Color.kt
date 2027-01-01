package com.sound2inat.app.ui.theme

import androidx.compose.ui.graphics.Color

// "Glade" palette: warm grass green on cream, tones from Material's HCT palettes.
// Hue/chroma: primary 118/38, secondary 104/28, tertiary 62/52, neutral 84/10, neutral variant 86/15.
// In light, cards (surfaceContainerLow) and dialogs (surfaceContainerHigh) are lighter than the
// background, so the container tones don't follow the usual Material order.

// iNaturalist brand green. The brand tone is too pale for text on light cards (2.6:1), so light is darker.
val iNatGreenLight = Color(0xFF507900)
val iNatGreenDark = Color(0xFF74AC00)

// Record button: the sand of the fox logo.
val recordButtonLight = Color(0xFFFFB866)
val recordButtonDark = Color(0xFFFEA93C)
val onRecordButton = Color(0xFF311A00)

// Semantic tints for detected-species cards in live recording and review screens.
// Light Green 100 (warm yellow-green) reads as natural foliage instead of the
// terracotta tertiaryContainer, which would look like a warning.
val detectionCardLikelyLight = Color(0xFFDCEDC8) // fresh-leaf warm green
val detectionCardUnlikelyLight = Color(0xFFFFDAD6) // same as errorContainerLight
val detectionCardLikelyDark = Color(0xFF3A4E2C) // warm olive-forest, more yellow than cool #2C4E38
val detectionCardUnlikelyDark = Color(0xFF4E2A2A) // muted wine/terracotta — softer than #93000A

/** Fixed white for content drawn over a dark scrim/gradient (status badge,
 *  backlog-hint pill). Theme-independent on purpose — these sit over an
 *  always-dark overlay, so onSurface (which flips with theme) would be wrong. */
val onScrimLight = Color(0xFFFFFFFF)

/** GPS fix-state status dots. Semantic traffic-light colours, identical in
 *  light and dark so the meaning stays stable. */
val gpsFixColor = Color(0xFF4CAF50) // green
val gpsAcquiringColor = Color(0xFFFFA000) // amber
val gpsNoFixColor = Color(0xFFE53935) // red

val primaryLight = Color(0xFF5A6319)
val onPrimaryLight = Color(0xFFFFFFFF)
val primaryContainerLight = Color(0xFFDEEA90)
val onPrimaryContainerLight = Color(0xFF434B00)
val secondaryLight = Color(0xFF665F28)
val onSecondaryLight = Color(0xFFFFFFFF)
val secondaryContainerLight = Color(0xFFEFE49F)
val onSecondaryContainerLight = Color(0xFF4E4812)
val tertiaryLight = Color(0xFF8D4F00)
val onTertiaryLight = Color(0xFFFFFFFF)
val tertiaryContainerLight = Color(0xFFFFDCC0)
val onTertiaryContainerLight = Color(0xFF6B3B00)
val errorLight = Color(0xFFBA1A1A)
val onErrorLight = Color(0xFFFFFFFF)
val errorContainerLight = Color(0xFFFFDAD6)
val onErrorContainerLight = Color(0xFF93000A)
val backgroundLight = Color(0xFFFBECD5)
val onBackgroundLight = Color(0xFF221B0D)
val surfaceLight = Color(0xFFFBECD5)
val onSurfaceLight = Color(0xFF221B0D)
val surfaceVariantLight = Color(0xFFEEDBB8)
val onSurfaceVariantLight = Color(0xFF52452C)
val outlineLight = Color(0xFF847558)
val outlineVariantLight = Color(0xFFD7C4A3)
val scrimLight = Color(0xFF000000)
val inverseSurfaceLight = Color(0xFF382F20)
val inverseOnSurfaceLight = Color(0xFFFEEFD8)
val inversePrimaryLight = Color(0xFFC2CD77)
val surfaceDimLight = Color(0xFFE7D8C2)
val surfaceBrightLight = Color(0xFFFFF8F2)
val surfaceContainerLowestLight = Color(0xFFFFFFFF)
val surfaceContainerLowLight = Color(0xFFFFF8F2)
val surfaceContainerLight = Color(0xFFEFE1CA)
val surfaceContainerHighLight = Color(0xFFFFF2DF)
val surfaceContainerHighestLight = Color(0xFFEADBC5)

val primaryDark = Color(0xFFC2CD77)
val onPrimaryDark = Color(0xFF2D3400)
val primaryContainerDark = Color(0xFF434B00)
val onPrimaryContainerDark = Color(0xFFDEEA90)
val secondaryDark = Color(0xFFD2C886)
val onSecondaryDark = Color(0xFF363100)
val secondaryContainerDark = Color(0xFF4E4812)
val onSecondaryContainerDark = Color(0xFFEFE49F)
val tertiaryDark = Color(0xFFFFB875)
val onTertiaryDark = Color(0xFF4B2800)
val tertiaryContainerDark = Color(0xFF6B3B00)
val onTertiaryContainerDark = Color(0xFFFFDCC0)
val errorDark = Color(0xFFFFB4AB)
val onErrorDark = Color(0xFF690005)
val errorContainerDark = Color(0xFF93000A)
val onErrorContainerDark = Color(0xFFFFDAD6)
val backgroundDark = Color(0xFF20190B)
val onBackgroundDark = Color(0xFFEFE1CA)
val surfaceDark = Color(0xFF20190B)
val onSurfaceDark = Color(0xFFEFE1CA)
val surfaceVariantDark = Color(0xFF52452C)
val onSurfaceVariantDark = Color(0xFFD7C4A3)
val outlineDark = Color(0xFF9F8F70)
val outlineVariantDark = Color(0xFF52452C)
val scrimDark = Color(0xFF000000)
val inverseSurfaceDark = Color(0xFFEFE1CA)
val inverseOnSurfaceDark = Color(0xFF382F20)
val inversePrimaryDark = Color(0xFF5A6319)
val surfaceDimDark = Color(0xFF20190B)
val surfaceBrightDark = Color(0xFF413828)
val surfaceContainerLowestDark = Color(0xFF161004)
val surfaceContainerLowDark = Color(0xFF2A2314)
val surfaceContainerDark = Color(0xFF31291A)
val surfaceContainerHighDark = Color(0xFF382F20)
val surfaceContainerHighestDark = Color(0xFF433A2A)
