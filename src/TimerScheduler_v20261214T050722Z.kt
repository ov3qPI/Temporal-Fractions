package cc0.temporalfractions.a0he7vjet48

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

// All deadline decisions are performed by the Rust module. Kotlin only samples
// Android clocks, persists conditional transitions and calls framework services.
private object CountdownNative {
    init { System.loadLibrary("temporalcountdown") }
    external fun evaluate(priorWall: Long, priorElapsed: Long, generation: Long, state: Int,
        wall: Long, elapsed: Long, continuity: Int, permitted: Int,
        event: Int, deliveredGeneration: Long, field: Int): Long
    external fun remaining(priorWall: Long, priorElapsed: Long, wall: Long, elapsed: Long,
        continuity: Int): Long
}

object TimerScheduler {
    const val SOURCE_ID = "TimerScheduler_v20261214T050722Z"
    const val ACTION_FIRE = "cc0.temporalfractions.a0he7vjet48.FIRE"
    private const val RECONCILE = 0
    private const val GRANT = 1
    private const val ALARM = 2
    private val recoverable = setOf("armed", "awaiting_permission", "awaiting_schedule", "awaiting_clock")

    fun bootCount(c: Context): Int = try {
        Settings.Global.getInt(c.contentResolver, "boot_count", -1)
    } catch (_: Exception) { -1 }

    private fun manager(c: Context) = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    fun authorized(c: Context): Boolean = manager(c).canScheduleExactAlarms()

    private data class Snapshot(val wall: Long, val elapsed: Long, val boot: Int)
    private fun clock(c: Context) = Snapshot(System.currentTimeMillis(), SystemClock.elapsedRealtime(), bootCount(c))
    private fun continuity(r: TimerRun, now: Snapshot, fromBoot: Boolean): Int = when {
        now.boot < 0 -> 2
        r.bootCount >= 0 -> if (r.bootCount == now.boot) 0 else 1
        fromBoot -> 1
        else -> 2
    }

    fun remaining(c: Context, r: TimerRun): Long? {
        val now = clock(c)
        val ms = CountdownNative.remaining(r.deadlineWall, r.deadlineElapsed, now.wall, now.elapsed, continuity(r, now, false))
        return if (ms == Long.MIN_VALUE) null else ms
    }

    private fun alarmIntent(c: Context, r: TimerRun, legacy: Boolean = false): Intent {
        val identity = if (legacy) "fractiontimer://run/${r.id}" else "fractiontimer://run/${r.id}/${r.generation}"
        return Intent(c, TimerAlarmReceiver::class.java).setAction(ACTION_FIRE)
            .setData(Uri.parse(identity)).putExtra("run", r.id).putExtra("generation", r.generation)
    }

    private fun cancelAlarm(c: Context, r: TimerRun) {
        // Do not create or update an obsolete PendingIntent just to cancel it.
        for (legacy in listOf(false, true)) {
            try {
                val p = PendingIntent.getBroadcast(c, 0, alarmIntent(c, r, legacy),
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                if (p != null) { manager(c).cancel(p); p.cancel() }
            } catch (ex: Exception) {
                AudioDiagnostics.event(c, "Timer ${r.id}: old alarm cleanup failed: ${ex.javaClass.simpleName}")
            }
        }
    }

    fun cancel(c: Context, r: TimerRun) {
        val canceled = TimerStore(c).use { store ->
            val latest = store.getRun(r.id) ?: return@use null
            if (store.cancel(latest.id)) latest else null
        }
        canceled?.let { cancelAlarm(c, it) }
    }

    private fun transition(c: Context, old: TimerRun, next: TimerRun): Boolean {
        val ok = TimerStore(c).use { it.reconcileRun(old, next) }
        if (ok) {
            cancelAlarm(c, old)
            AudioDiagnostics.event(c, "Timer ${old.id}: ${old.state} -> ${next.state}; generation=${next.generation}; ${next.detail}")
        }
        return ok
    }

    private fun reconcile(c: Context, r: TimerRun, event: Int, delivered: Long = -1,
        fromBoot: Boolean = false): TimerRun? {
        if (r.state !in recoverable) return null
        // A matching callback proves installation even if the process died before recording armed.
        if (event == ALARM && (r.state !in setOf("armed", "awaiting_schedule") || r.generation != delivered)) return null
        val now = clock(c)
        val bootRelation = continuity(r, now, fromBoot)
        val allowed = authorized(c)
        fun evaluate(field: Int) = CountdownNative.evaluate(
            r.deadlineWall, r.deadlineElapsed, r.generation,
            if (r.state == "awaiting_permission") 1 else 0,
            now.wall, now.elapsed, bootRelation, if (allowed) 1 else 0, event, delivered, field
        )
        when (val decision = evaluate(0)) {
            0L -> return null
            1L -> {
                transition(c, r, r.copy(state = if (r.state == "awaiting_permission") r.state else "awaiting_clock",
                    detail = "Boot continuity unavailable; alarm withheld"))
            }
            3L, 4L -> {
                val why = if (decision == 3L) "Expired before reboot recovery; sound skipped"
                    else "Expired without exact-alarm permission; sound skipped"
                transition(c, r, r.copy(state = "missed", detail = why))
            }
            2L, 5L -> {
                val wall = evaluate(1)
                val elapsed = evaluate(2)
                val generation = evaluate(3)
                val trigger = if (decision == 5L) evaluate(4) else 0
                require(wall != Long.MIN_VALUE && elapsed >= 0 && generation > r.generation &&
                    trigger != Long.MIN_VALUE) { "Invalid countdown decision" }
                val waiting = decision == 2L
                val next = r.copy(deadlineWall = wall, deadlineElapsed = elapsed, bootCount = now.boot,
                    generation = generation, state = if (waiting) "awaiting_permission" else "awaiting_schedule",
                    detail = if (waiting) "Awaiting exact-alarm permission" else "Installing alarm")
                if (!transition(c, r, next) || waiting) return null
                try {
                    val show = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java)
                        .setAction("OPEN_TIMER").setData(Uri.parse("fractiontimer://show/${r.id}")),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    val pending = PendingIntent.getBroadcast(c, 0, alarmIntent(c, next),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    manager(c).setAlarmClock(AlarmManager.AlarmClockInfo(trigger, show), pending)
                    // Receivers and Activity run on the main looper, so a due
                    // broadcast cannot be handled before this state is committed.
                    if (!TimerStore(c).use { it.reconcileRun(next, next.copy(state = "armed", detail = "Armed")) }) {
                        cancelAlarm(c, next)
                    }
                } catch (ex: Exception) {
                    val permissionMissing = ex is SecurityException || !authorized(c)
                    transition(c, next, next.copy(state = if (permissionMissing) "awaiting_permission" else "awaiting_schedule",
                        detail = if (permissionMissing) "Awaiting exact-alarm permission" else "Alarm scheduling failed: ${ex.javaClass.simpleName}: ${ex.message}"))
                }
            }
            6L -> return TimerStore(c).use { it.fire(r.id, delivered) }
            else -> transition(c, r, r.copy(state = if (r.state == "awaiting_permission") r.state else "awaiting_clock",
                detail = "Countdown decision failed; alarm withheld"))
        }
        return null
    }

    fun arm(c: Context, r: TimerRun): String {
        reconcile(c, r, RECONCILE)
        return TimerStore(c).use { it.getRun(r.id)?.detail ?: "Timer unavailable" }
    }

    fun restore(c: Context, fromBoot: Boolean = false, permissionGranted: Boolean = false) {
        val runs = TimerStore(c).use { it.activeRuns() }
        for (r in runs) {
            try {
                reconcile(c, r, if (permissionGranted) GRANT else RECONCILE, fromBoot = fromBoot)
            } catch (ex: Exception) {
                AudioDiagnostics.event(c, "Timer ${r.id} recovery failed: ${ex.javaClass.simpleName}: ${ex.message}")
            }
        }
    }

    fun acceptAlarm(c: Context, id: Long, generation: Long): TimerRun? {
        val r = TimerStore(c).use { it.getRun(id) } ?: return null
        return reconcile(c, r, ALARM, generation)
    }
}

class TimerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != TimerScheduler.ACTION_FIRE) return
        val id = i.getLongExtra("run", -1)
        val generation = i.getLongExtra("generation", -1)
        val run = try { TimerScheduler.acceptAlarm(c, id, generation) } catch (ex: Exception) {
            AudioDiagnostics.event(c, "Timer $id callback rejected: ${ex.javaClass.simpleName}: ${ex.message}")
            null
        } ?: return
        AudioDiagnostics.event(c, "Timer alarm accepted: run=${run.id}, name=${run.name}, file=${run.file}")
        val service = Intent(c, PlaybackService::class.java).setAction("ALARM").putExtra("run", run.id)
        try {
            c.startForegroundService(service)
        } catch (ex: Exception) {
            TimerStore(c).use { it.updateRun(run.id, "blocked", "Playback service could not start: ${ex.message}") }
            AudioDiagnostics.event(c, "Foreground playback service launch failed: ${ex.javaClass.simpleName}: ${ex.message}")
            Log.e("TemporalFractions", "Foreground start failed", ex)
        }
    }
}

class TimerSystemReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            Intent.ACTION_BOOT_COMPLETED -> TimerScheduler.restore(c, fromBoot = true)
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                TimerScheduler.restore(c)
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ->
                TimerScheduler.restore(c, permissionGranted = TimerScheduler.authorized(c))
        }
    }
}
