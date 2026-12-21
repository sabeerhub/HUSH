package com.sabeer.stagecalm

/**
 * Pure decision logic for HUSH. No Android or SDK types in here, so
 * every rule is unit-testable without a phone.
 *
 * The system, not the user, decides readiness:
 * 1. Checking: collect a short personal baseline from live samples.
 * 2. CalmDown: breathing or heartbeat is fast compared with that baseline.
 * 3. ReadyToPresent: both signals settled back near baseline and stayed
 *    there. Only then does the app say "You can start your presentation."
 *
 * Wording rule: the app only ever says breathing or heartbeat became fast
 * or settled. It never claims to detect anxiety, stress, or any condition.
 *
 * Fallback lane: if one signal never arrives (for example heartbeat stays
 * empty on a weak phone camera) the engine can still finish a baseline on
 * the signal that works, and says so through [SignalMode]. It never
 * invents the missing number.
 */
enum class CalmPhase { Checking, CalmDown, ReadyToPresent }

enum class SignalMode { Both, BreathingOnly, HeartbeatOnly }

data class CalmDecision(
    val phase: CalmPhase,
    val baselineBreathing: Double?,
    val baselineHeartbeat: Double?,
    val mode: SignalMode,
)

class CalmEngine(
    private val minBaselineSamples: Int = 3,
    private val minBaselineMillis: Long = 15_000L,
    private val singleSignalFallbackMillis: Long = 45_000L,
    private val readyHoldMillis: Long = 8_000L,
) {
    private val breathingSamples = mutableListOf<Double>()
    private val heartbeatSamples = mutableListOf<Double>()
    private var startedAtMillis: Long? = null
    private var baselineBreathing: Double? = null
    private var baselineHeartbeat: Double? = null
    private var mode: SignalMode = SignalMode.Both
    private var settledSinceMillis: Long? = null
    private var everFast: Boolean = false

    fun reset() {
        breathingSamples.clear()
        heartbeatSamples.clear()
        startedAtMillis = null
        baselineBreathing = null
        baselineHeartbeat = null
        mode = SignalMode.Both
        settledSinceMillis = null
        everFast = false
    }

    /**
     * Feed the latest valid samples. Pass null for a signal with no new
     * sample in this payload; the caller keeps the last valid value for
     * display, the engine only learns from real new samples.
     */
    fun onSamples(
        breathingPerMinute: Double?,
        heartbeatPerMinute: Double?,
        nowMillis: Long,
    ): CalmDecision {
        if (startedAtMillis == null) startedAtMillis = nowMillis
        val elapsed = nowMillis - (startedAtMillis ?: nowMillis)

        if (baselineBreathing == null && baselineHeartbeat == null) {
            breathingPerMinute?.takeIf { it in 4.0..40.0 }?.let { breathingSamples += it }
            heartbeatPerMinute?.takeIf { it in 35.0..180.0 }?.let { heartbeatSamples += it }
            tryFinishBaseline(elapsed)
            if (baselineBreathing == null && baselineHeartbeat == null) {
                return decision(CalmPhase.Checking)
            }
        }

        val fast = isFast(breathingPerMinute, heartbeatPerMinute)
        if (fast) {
            everFast = true
            settledSinceMillis = null
            return decision(CalmPhase.CalmDown)
        }

        val settled = isSettled(breathingPerMinute, heartbeatPerMinute)
        if (!settled) {
            settledSinceMillis = null
            return decision(if (everFast) CalmPhase.CalmDown else CalmPhase.Checking)
        }

        // Settled. Require it to hold, so one lucky sample cannot say ready.
        if (settledSinceMillis == null) settledSinceMillis = nowMillis
        val heldFor = nowMillis - (settledSinceMillis ?: nowMillis)
        return if (heldFor >= readyHoldMillis) {
            decision(CalmPhase.ReadyToPresent)
        } else {
            decision(if (everFast) CalmPhase.CalmDown else CalmPhase.Checking)
        }
    }

    private fun tryFinishBaseline(elapsedMillis: Long) {
        val breathingReady = breathingSamples.size >= minBaselineSamples
        val heartbeatReady = heartbeatSamples.size >= minBaselineSamples
        if (elapsedMillis >= minBaselineMillis && breathingReady && heartbeatReady) {
            baselineBreathing = median(breathingSamples)
            baselineHeartbeat = median(heartbeatSamples)
            mode = SignalMode.Both
            return
        }
        // Fallback lane: one signal never arrived. After a fair wait, run on
        // the working signal instead of blocking the user forever.
        if (elapsedMillis >= singleSignalFallbackMillis) {
            when {
                breathingReady && !heartbeatReady -> {
                    baselineBreathing = median(breathingSamples)
                    mode = SignalMode.BreathingOnly
                }
                heartbeatReady && !breathingReady -> {
                    baselineHeartbeat = median(heartbeatSamples)
                    mode = SignalMode.HeartbeatOnly
                }
            }
        }
    }

    private fun isFast(breathing: Double?, heartbeat: Double?): Boolean {
        val baseBreathing = baselineBreathing
        if (baseBreathing != null && breathing != null) {
            if (breathing >= baseBreathing + FAST_BREATHING_RISE) return true
            if (breathing >= FAST_BREATHING_ABSOLUTE) return true
        }
        val baseHeartbeat = baselineHeartbeat
        if (baseHeartbeat != null && heartbeat != null) {
            if (heartbeat >= baseHeartbeat + FAST_HEARTBEAT_RISE) return true
            if (heartbeat >= FAST_HEARTBEAT_ABSOLUTE) return true
        }
        return false
    }

    private fun isSettled(breathing: Double?, heartbeat: Double?): Boolean {
        var checkedAny = false
        val baseBreathing = baselineBreathing
        if (baseBreathing != null) {
            if (breathing == null) return false
            checkedAny = true
            if (breathing > baseBreathing + SETTLED_BREATHING_RISE) return false
            if (breathing > SETTLED_BREATHING_ABSOLUTE) return false
        }
        val baseHeartbeat = baselineHeartbeat
        if (baseHeartbeat != null) {
            if (heartbeat == null) return false
            checkedAny = true
            if (heartbeat > baseHeartbeat + SETTLED_HEARTBEAT_RISE) return false
        }
        return checkedAny
    }

    private fun decision(phase: CalmPhase) = CalmDecision(
        phase = phase,
        baselineBreathing = baselineBreathing,
        baselineHeartbeat = baselineHeartbeat,
        mode = mode,
    )

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[middle]
        } else {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        }
    }

    companion object {
        // Conservative, documented thresholds. Relative rise from the
        // person's own baseline matters more than any absolute number,
        // because a nervous presenter may start high.
        const val FAST_BREATHING_RISE = 4.0
        const val FAST_BREATHING_ABSOLUTE = 22.0
        const val FAST_HEARTBEAT_RISE = 12.0
        const val FAST_HEARTBEAT_ABSOLUTE = 110.0
        const val SETTLED_BREATHING_RISE = 2.0
        const val SETTLED_BREATHING_ABSOLUTE = 19.0
        const val SETTLED_HEARTBEAT_RISE = 8.0
    }
}
