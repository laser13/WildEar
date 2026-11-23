package com.sound2inat.inference

import com.sound2inat.modelmanager.LabelsFormat
import java.io.File

/**
 * Single label parsed from a model's labels file. [isSpecies] is false for
 * classes that are not organisms (BirdNET V3's engine, gun, music…), which are
 * never reported as detections.
 */
data class Label(val scientificName: String, val commonName: String?, val isSpecies: Boolean = true)

object Labels {
    /**
     * Reads labels from [file] using the model's [format]. The file's row
     * order must match the model's output tensor order — index N here is
     * read directly from `output[N]`.
     */
    fun load(file: File, format: LabelsFormat): List<Label> = when (format) {
        LabelsFormat.BirdNetV3Csv -> parseBirdNetV3(file.readLines())
        LabelsFormat.PerchScientificName -> parsePerch(file.readLines().map { it.trim() })
    }

    /**
     * Perch v2: bare scientific name per row. Row 0 is a CSV header/dataset
     * tag (`inat2024_fsd50k`) that has no corresponding output neuron — drop
     * it so `labels.size` (14795) matches the model's output tensor shape.
     */
    private fun parsePerch(lines: List<String>): List<Label> = lines
        .drop(1)
        .filter { it.isNotEmpty() }
        .map { name -> Label(name, null) }

    private val NON_ORGANISM_GROUPS = setOf("Anthropogenic", "Geophony", "Music")

    // People talking near the mic would otherwise become uploadable "Human" observations.
    private val NOT_REPORTED_NAMES = setOf("Homo sapiens")

    /** BirdNET+ V3 labels CSV: one row per output neuron, in output order. */
    private fun parseBirdNetV3(lines: List<String>): List<Label> {
        val header = splitCsv(lines.first())
        val sci = header.indexOf("scientific_name")
        val common = header.indexOf("common_name")
        val group = header.indexOf("taxon_group")
        require(sci >= 0 && common >= 0 && group >= 0) { "Not a BirdNET V3 labels CSV: $header" }
        val needed = maxOf(sci, common, group) + 1 // skip the 36 translated-name columns
        return lines.drop(1).filter { it.isNotBlank() }.map { line ->
            val f = splitCsv(line, needed)
            Label(
                f[sci],
                f[common].ifBlank { null },
                isSpecies = f[group] !in NON_ORGANISM_GROUPS && f[sci] !in NOT_REPORTED_NAMES,
            )
        }
    }

    /** RFC 4180 field split for one line: quoted fields may hold commas and doubled quotes. */
    private fun splitCsv(line: String, limit: Int = Int.MAX_VALUE): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length && out.size < limit) {
            val c = line[i]
            when {
                quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                    cur.append('"')
                    i++
                }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> {
                    out += cur.toString()
                    cur.clear()
                }
                else -> cur.append(c)
            }
            i++
        }
        if (out.size < limit) out += cur.toString()
        return out
    }
}
