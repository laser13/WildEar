package com.sound2inat.audio

import java.io.File
import java.io.IOException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How much louder the low-frequency rumble of cars and wind is at each moment
 * than is usual for the same recording. Measured below most bird voices, so a
 * bird close to the microphone does not count as noise.
 *
 * @param excessDb one value per [STEP_MS].
 */
class RumbleProfile(private val excessDb: FloatArray) {

    /** Decibels above the recording's median rumble at [ms]; 0 where it is not louder or past the end. */
    fun excessDbAt(ms: Long): Float = excessDb.getOrElse((ms / STEP_MS).toInt()) { 0f }

    companion object {
        val NONE = RumbleProfile(FloatArray(0))

        const val STEP_MS = 500L
        private const val LOW_HZ = 50.0
        private const val HIGH_HZ = 300.0

        /** Keeps digital silence finite in decibels; far below any microphone's own noise. */
        private const val SILENCE_POWER = 1e-3

        /** Measures [wav]; [NONE] when it cannot be read. */
        fun of(wav: File): RumbleProfile = try {
            measure(wav)
        } catch (_: IOException) {
            NONE
        } catch (_: IllegalArgumentException) {
            NONE
        }

        private fun measure(wav: File): RumbleProfile {
            val rate = WavPcmReader.readHeader(wav).sampleRateHz
            val stepSamples = (rate * STEP_MS / 1000L).toInt()
            val highPass = Biquad.highPass(LOW_HZ, rate)
            val lowPass = Biquad.lowPass(HIGH_HZ, rate)
            val levels = ArrayList<Float>()
            var energy = 0.0
            var count = 0
            WavPcmReader.stream(wav) { chunk, _ ->
                for (sample in chunk) {
                    val y = lowPass.next(highPass.next(sample.toDouble()))
                    energy += y * y
                    if (++count == stepSamples) {
                        levels += (10 * log10(energy / count + SILENCE_POWER)).toFloat()
                        energy = 0.0
                        count = 0
                    }
                }
            }
            if (levels.isEmpty()) return NONE
            val median = levels.sorted()[levels.size / 2]
            return RumbleProfile(FloatArray(levels.size) { (levels[it] - median).coerceAtLeast(0f) })
        }
    }

    /** Second-order Butterworth section (Audio EQ Cookbook). */
    private class Biquad(
        private val b0: Double,
        private val b1: Double,
        private val a1: Double,
        private val a2: Double,
    ) {
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        fun next(x: Double): Double {
            val y = b0 * x + b1 * x1 + b0 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }

        companion object {
            fun lowPass(hz: Double, rate: Int) = section(hz, rate) { cosW -> (1 - cosW) / 2 to (1 - cosW) }
            fun highPass(hz: Double, rate: Int) = section(hz, rate) { cosW -> (1 + cosW) / 2 to -(1 + cosW) }

            private fun section(hz: Double, rate: Int, numerator: (Double) -> Pair<Double, Double>): Biquad {
                val w = 2 * PI * hz / rate
                val alpha = sin(w) / sqrt(2.0)
                val a0 = 1 + alpha
                val (b0, b1) = numerator(cos(w))
                return Biquad(b0 / a0, b1 / a0, -2 * cos(w) / a0, (1 - alpha) / a0)
            }
        }
    }
}
