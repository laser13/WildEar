package com.sound2inat.modelmanager

object ModelIds {
    const val BIRDNET = "birdnet_v3"
    const val BIRDNET_GEO = "birdnet_geo_v3"
    const val PERCH = "perch_v2"

    /** BirdNET v2.4 id — still the source key of detections stored before the V3 switch. */
    const val LEGACY_BIRDNET = "birdnet_v2_4"

    /** Model files of these ids are deleted on start. */
    val OBSOLETE_IDS = listOf(LEGACY_BIRDNET, "birdnet_v2_4_meta", "yamnet_v1")
}
