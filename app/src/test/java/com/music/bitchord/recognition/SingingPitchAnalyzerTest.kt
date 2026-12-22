package com.music.bitchord.recognition

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SingingPitchAnalyzerTest {
    private fun tone(hz: Double, sampleRate: Int = 16000, count: Int = 4096): FloatArray =
        FloatArray(count) { i -> (0.35 * sin(2.0 * PI * hz * i / sampleRate)).toFloat() }

    @Test fun detectsReferencePitchWithinTolerance() {
        val result = SingingPitchAnalyzer.analyze(tone(440.0), 16000, 440.0)
        assertNotNull(result.frequencyHz)
        assertEquals(440.0, result.frequencyHz!!, 3.0)
        assertTrue(result.confidence > 0.8)
        assertEquals(true, result.inTune)
    }

    @Test fun flagsPitchOutsideTolerance() {
        val result = SingingPitchAnalyzer.analyze(tone(494.0), 16000, 440.0)
        assertNotNull(result.centsFromTarget)
        assertFalse(result.inTune!!)
    }

    @Test fun silenceDoesNotProducePitch() {
        val result = SingingPitchAnalyzer.analyze(FloatArray(2048), 16000, 440.0)
        assertNull(result.frequencyHz)
        assertNull(result.inTune)
        assertEquals(0.0, result.confidence, 0.0)
    }
}
