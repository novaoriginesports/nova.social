package com.music.bitchord.recognition

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Estimates a singer's fundamental frequency from a mono PCM frame and optionally
 * compares it with a reference note. This is deliberately local/offline: audio
 * samples are analysed in memory and are never uploaded or persisted.
 */
object SingingPitchAnalyzer {
    data class Result(
        val frequencyHz: Double?,
        val confidence: Double,
        val rms: Double,
        val centsFromTarget: Double?,
        val inTune: Boolean?,
    )

    fun analyze(
        samples: FloatArray,
        sampleRate: Int,
        targetFrequencyHz: Double? = null,
        minFrequencyHz: Double = 70.0,
        maxFrequencyHz: Double = 1000.0,
    ): Result {
        require(sampleRate > 0) { "Sample rate must be positive" }
        require(minFrequencyHz > 0.0 && maxFrequencyHz > minFrequencyHz)
        require(targetFrequencyHz == null || targetFrequencyHz > 0.0)
        if (samples.isEmpty()) return Result(null, 0.0, 0.0, null, null)

        var energy = 0.0
        for (sample in samples) {
            val value = sample.toDouble()
            energy += value * value
        }
        val rms = sqrt(energy / samples.size)
        if (samples.size < 32 || rms < 0.008) {
            return Result(null, 0.0, rms, null, null)
        }

        val minLag = max(2, (sampleRate / maxFrequencyHz).toInt())
        val maxLag = min(samples.size / 2, (sampleRate / minFrequencyHz).toInt())
        if (maxLag <= minLag) return Result(null, 0.0, rms, null, null)

        // Mean-removed, normalized autocorrelation; the first strong local peak
        // avoids selecting a harmonic when the fundamental is present.
        var mean = 0.0
        for (sample in samples) mean += sample
        mean /= samples.size
        val centered = DoubleArray(samples.size) { samples[it] - mean }
        var bestLag = -1
        var bestCorrelation = 0.0
        for (lag in minLag..maxLag) {
            var cross = 0.0
            var left = 0.0
            var right = 0.0
            for (i in 0 until samples.size - lag) {
                val a = centered[i]
                val b = centered[i + lag]
                cross += a * b
                left += a * a
                right += b * b
            }
            val denominator = sqrt(left * right)
            val correlation = if (denominator > 0.0) cross / denominator else 0.0
            if (correlation > bestCorrelation) {
                bestCorrelation = correlation
                bestLag = lag
            }
        }
        if (bestLag < 0 || bestCorrelation < 0.55) {
            return Result(null, bestCorrelation.coerceIn(0.0, 1.0), rms, null, null)
        }

        val frequency = sampleRate.toDouble() / bestLag
        val cents = targetFrequencyHz?.let { 1200.0 * ln(frequency / it) / ln(2.0) }
        return Result(
            frequencyHz = frequency,
            confidence = bestCorrelation.coerceIn(0.0, 1.0),
            rms = rms,
            centsFromTarget = cents,
            inTune = cents?.let { abs(it) <= 50.0 },
        )
    }
}
