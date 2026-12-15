package cc0.temporalfractions.a0he7vjet48

import android.app.Application
import android.util.Log

// A fresh instance represents a fresh application process. No owner exists
// yet. Never call the database sweep from Activity.onResume, system receiver
// recovery, or normal service start: fired/playing may then be live.
internal class ProcessPlaybackRecovery {
    @Volatile var completed = false
        private set

    @Synchronized fun run(openStore: () -> TimerStore): Int {
        if (completed) return 0
        val recovered = openStore().use { it.recoverAbandonedPlayback() }
        completed = true
        return recovered
    }
}

class TemporalFractionsApplication : Application() {
    private val recovery = ProcessPlaybackRecovery()
    internal val startupRecoveryComplete: Boolean get() = recovery.completed

    override fun onCreate() {
        super.onCreate()
        // All production components share this process, and no provider is
        // registered. Android invokes Application.onCreate before their work.
        // A failed transaction must not let stale fired records reach a service.
        val count = try {
            recovery.run { TimerStore(this) }
        } catch (ex: Exception) {
            Log.e("TemporalFractions", "Startup playback recovery failed; startup withheld", ex)
            throw ex
        } catch (ex: LinkageError) {
            Log.e("TemporalFractions", "Startup playback recovery unavailable; startup withheld", ex)
            throw ex
        }
        if (count > 0) Log.i("TemporalFractions", "Recovered $count abandoned playback run(s); no replay")
    }
}
