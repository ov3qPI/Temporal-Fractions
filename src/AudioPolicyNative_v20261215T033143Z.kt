package cc0.temporalfractions.a0he7vjet48
internal object AudioPolicyNative {
    init { System.loadLibrary("temporalcountdown") }
    external fun allowedType(device: Int): Boolean
    external fun allowedRoutes(api: Int, count: Int, allowed: Int): Boolean
    external fun current(generation: Long, token: Long, active: Boolean): Boolean
    external fun previewAllowed(active: Boolean, run: Long): Boolean
    external fun focusInterrupt(change: Int): Boolean
    external fun routeStep(verified: Boolean, seeking: Boolean, eligible: Boolean, timedOut: Boolean): Int
    external fun drainFrames(primerSamples: Long, contentSamples: Long, channels: Int): Long
    external fun mayTakePlayback(isolated: Boolean, occupied: Boolean, ownerIsolated: Boolean): Boolean
    external fun terminalState(completed: Boolean, stopped: Boolean, blocked: Boolean, failed: Boolean): Int
    external fun sameSession(instanceHi: Long, instanceLo: Long, otherHi: Long, otherLo: Long, generation: Long, otherGeneration: Long, active: Boolean): Boolean
    external fun preparationDeadline(now: Long, budget: Long): Long
    external fun preparationState(now: Long, deadline: Long, canceled: Boolean, ready: Boolean): Int
    external fun abandonedPlayback(fired: Boolean, playing: Boolean): Int
}
