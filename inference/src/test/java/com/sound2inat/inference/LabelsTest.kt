package com.sound2inat.inference

import com.google.common.truth.Truth.assertThat
import com.sound2inat.modelmanager.LabelsFormat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LabelsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `v3 csv keeps row order, reads quoted names and flags non-animal rows`() {
        val file = tmp.newFile("v3.csv").apply {
            writeText(
                """
                ix,birdnet_id,scientific_name,common_name,taxon_group,inat_id,ebird_code,common_name_en
                0,BN1,Erithacus rubecula,European Robin,Aves,13094,eurrob1,European Robin
                1,BN2,Foo bar,"Robin, Large",Aves,1,,"Robin, Large"
                2,BN3,Engine,Engine,Anthropogenic,,,Engine
                """.trimIndent() + "\n",
            )
        }

        val labels = Labels.load(file, LabelsFormat.BirdNetV3Csv)

        assertThat(labels).hasSize(3)
        assertThat(labels[0]).isEqualTo(Label("Erithacus rubecula", "European Robin", isSpecies = true))
        assertThat(labels[1].scientificName).isEqualTo("Foo bar")
        assertThat(labels[1].commonName).isEqualTo("Robin, Large")
        assertThat(labels[2].isSpecies).isFalse()
    }

    @Test
    fun `human speech is not reported as a species`() {
        val file = tmp.newFile("human.csv").apply {
            writeText("ix,birdnet_id,scientific_name,common_name,taxon_group\n0,BN9,Homo sapiens,Human,Mammalia\n")
        }

        assertThat(Labels.load(file, LabelsFormat.BirdNetV3Csv).single().isSpecies).isFalse()
    }
}
