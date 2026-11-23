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
    fun load(file: File, format: LabelsFormat = LabelsFormat.BirdNetUnderscore): List<Label> =
        if (format == LabelsFormat.BirdNetV3Csv) {
            parseBirdNetV3(file.readLines())
        } else {
            file.readLines()
                .map { it.trim() }
                .let { lines ->
                    when (format) {
                        LabelsFormat.BirdNetUnderscore -> parseBirdNet(lines)
                        LabelsFormat.PerchScientificName -> parsePerch(lines)
                        LabelsFormat.BirdNetV3Csv -> error("handled above")
                    }
                }
        }

    /**
     * BirdNET v2.4: `Scientific name_Common Name`, no header. Blank lines
     * are dropped (positional indexing happens after the drop because the
     * file ships without blanks anyway).
     */
    private fun parseBirdNet(lines: List<String>): List<Label> = lines
        .filter { it.isNotEmpty() }
        .map { line ->
            val sep = line.indexOf('_')
            if (sep < 0) {
                Label(line, null)
            } else {
                Label(
                    scientificName = line.substring(0, sep),
                    commonName = line.substring(sep + 1).ifBlank { null },
                )
            }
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

    /** BirdNET+ V3 labels CSV: one row per output neuron, in output order. */
    private fun parseBirdNetV3(lines: List<String>): List<Label> {
        val header = splitCsv(lines.first())
        val sci = header.indexOf("scientific_name")
        val common = header.indexOf("common_name")
        val group = header.indexOf("taxon_group")
        require(sci >= 0 && common >= 0 && group >= 0) { "Not a BirdNET V3 labels CSV: $header" }
        return lines.drop(1).filter { it.isNotBlank() }.map { line ->
            val f = splitCsv(line)
            Label(f[sci], f[common].ifBlank { null }, isSpecies = f[group] !in NON_ORGANISM_GROUPS)
        }
    }

    /** RFC 4180 field split for one line: quoted fields may hold commas and doubled quotes. */
    private fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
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
        out += cur.toString()
        return out
    }
}
