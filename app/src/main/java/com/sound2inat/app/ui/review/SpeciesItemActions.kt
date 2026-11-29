package com.sound2inat.app.ui.review

/** Callbacks shared by both species layouts. */
class SpeciesItemActions(
    val onOpen: (SpeciesRow) -> Unit,
    val onToggle: (SpeciesRow, Boolean) -> Unit,
    val onToggleHabitatPhoto: (SpeciesRow) -> Unit,
)
