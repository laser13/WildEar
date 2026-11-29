package com.sound2inat.app.ui.review

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SheetSummaryTest {
    private val row = SpeciesRow(
        detectionId = 1,
        taxonScientificName = "Phylloscopus collybita",
        taxonCommonName = null,
        maxConfidence = 0.4846f,
        detectedWindows = 2,
        firstSeenMs = 90_000,
        lastSeenMs = 96_000,
        isSelected = false,
    )

    @Test
    fun `summary joins confidence, windows and the models that heard it`() {
        assertThat(sheetSummary(row, "2 windows", listOf("Perch"))).isEqualTo("48% · 2 windows · Perch")
        assertThat(sheetSummary(row, "2 windows", listOf("BirdNET", "Perch")))
            .isEqualTo("48% · 2 windows · BirdNET · Perch")
    }
}
