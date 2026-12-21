package com.sabeer.stagecalm

import org.junit.Assert.assertEquals
import org.junit.Test

class CalmEngineTest {

    private fun engineWithBaseline(): CalmEngine {
        val engine = CalmEngine()
        // Three calm samples across the minimum baseline window.
        engine.onSamples(14.0, 72.0, 0L)
        engine.onSamples(14.0, 73.0, 8_000L)
        engine.onSamples(15.0, 72.0, 16_000L)
        return engine
    }

    @Test
    fun `stays checking until baseline is collected`() {
        val engine = CalmEngine()
        val decision = engine.onSamples(14.0, 72.0, 0L)
        assertEquals(CalmPhase.Checking, decision.phase)
    }

    @Test
    fun `fast breathing moves to calm down`() {
        val engine = engineWithBaseline()
        val decision = engine.onSamples(24.0, 74.0, 20_000L)
        assertEquals(CalmPhase.CalmDown, decision.phase)
    }

    @Test
    fun `fast heartbeat moves to calm down`() {
        val engine = engineWithBaseline()
        val decision = engine.onSamples(14.0, 96.0, 20_000L)
        assertEquals(CalmPhase.CalmDown, decision.phase)
    }

    @Test
    fun `ready only after settled signal holds`() {
        val engine = engineWithBaseline()
        engine.onSamples(24.0, 96.0, 20_000L)
        val firstSettled = engine.onSamples(14.0, 73.0, 24_000L)
        assertEquals(CalmPhase.CalmDown, firstSettled.phase)
        val held = engine.onSamples(14.0, 73.0, 33_000L)
        assertEquals(CalmPhase.ReadyToPresent, held.phase)
    }

    @Test
    fun `one missing signal falls back instead of blocking forever`() {
        val engine = CalmEngine()
        engine.onSamples(14.0, null, 0L)
        engine.onSamples(14.0, null, 20_000L)
        val decision = engine.onSamples(14.0, null, 46_000L)
        assertEquals(SignalMode.BreathingOnly, decision.mode)
    }

    @Test
    fun `null samples never invent a ready decision`() {
        val engine = engineWithBaseline()
        val decision = engine.onSamples(null, null, 60_000L)
        assertEquals(CalmPhase.Checking, decision.phase)
    }
}
