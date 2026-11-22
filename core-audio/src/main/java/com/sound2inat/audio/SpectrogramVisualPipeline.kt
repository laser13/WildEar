package com.sound2inat.audio

/**
 * Merlin Sound ID's UI spectrogram (ui_spectrogram.tflite: 512-point frame,
 * 256 hop at 22.05 kHz) carried over to 48 kHz: the same frame and hop
 * durations, absolute amplitude from [DB_FLOOR] to 0 dB mapped linearly to
 * ink, linear frequency axis up to [MAX_FREQUENCY_HZ]. Shared by the live view
 * and the review / iNaturalist renderer so both draw the same picture.
 */
object SpectrogramVisualPipeline {

    const val FFT_SIZE = 1024 // 21 ms at 48 kHz
    const val HOP_SIZE = 512 // 10.7 ms
    const val MAX_FREQUENCY_HZ = 11_025
    const val DB_FLOOR = -100f

    fun newSpectrogram(sampleRateHz: Int) =
        Spectrogram(FFT_SIZE, HOP_SIZE, sampleRateHz, dbFloor = DB_FLOOR, amplitudeScale = true)

    /** Merlin-style absolute ink: [floorDb] → 0, 0 dB → 1, linear in between. */
    fun absoluteInk(db: Float, floorDb: Float): Float = ((db - floorDb) / -floorDb).coerceIn(0f, 1f)

    /** Number of linear FFT bins covering 0..[maxFrequencyHz]. */
    fun binCountUpTo(maxFrequencyHz: Int, fftSize: Int, sampleRateHz: Int): Int =
        (maxFrequencyHz.toLong() * fftSize / sampleRateHz + 1).toInt().coerceAtMost(fftSize / 2 + 1)

    fun binCount(sampleRateHz: Int): Int = binCountUpTo(MAX_FREQUENCY_HZ, FFT_SIZE, sampleRateHz)
}
