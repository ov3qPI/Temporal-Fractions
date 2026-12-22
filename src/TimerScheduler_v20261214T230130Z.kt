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

// The Android transport is shared by normal alarms and the isolated development
// probe. The explicit receiver and URI namespace define separate alarm identities.
internal class AlarmTransport(
    private val context: Context,
    private val receiver: Class<out BroadcastReceiver>,
    private val action: String,
    private val runPrefix: String,
    private val showPrefix: String,
    private val cancelLegacy: Boolean,
    private val log: (String) -> Unit
) {
    private fun alarmIntent(r: TimerRun, legacy: Boolean = false): Intent {
        val identity = if (legacy) "$runPrefix/${r.id}" else "$runPrefix/${r.id}/${r.generation}"
        return Intent(context, receiver).setAction(action).setData(Uri.parse(identity))
            .putExtra("run", r.id).putExtra("generation", r.generation)
    }

    private fun manager() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun install(r: TimerRun, trigger: Long) {
        val show = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .setAction("OPEN_TIMER").setData(Uri.parse("$showPrefix/${r.id}")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val pending = PendingIntent.getBroadcast(context, 0, alarmIntent(r),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager().setAlarmClock(AlarmManager.AlarmClockInfo(trigger, show), pending)
    }

    fun cancel(r: TimerRun) {
        for (legacy in if (cancelLegacy) listOf(false, true) else listOf(false)) {
            try {
                val p = PendingIntent.getBroadcast(context, 0, alarmIntent(r, legacy),
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                if (p != null) { manager().cancel(p); p.cancel() }
            } catch (ex: Exception) {
                log("Timer ${r.id}: old alarm cleanup failed: ${ex.javaClass.simpleName}: ${ex.message}")
            }
        }
    }
}

internal data class TimerSnapshot(val wall: Long, val elapsed: Long, val boot: Int)

// No mutable global test hooks: each controller owns its environment. Production
// uses the real store/clock/transport; tests use a separate store and explicit inputs.
internal class TimerEnvironment(
    val openStore: () -> TimerStore,
    val clock: () -> TimerSnapshot,
    val authorized: () -> Boolean,
    val cancelAlarm: (TimerRun) -> Unit,
    val installAlarm: (TimerRun, Long) -> Unit,
    val log: (String) -> Unit
)

internal class TimerController(private val environment: TimerEnvironment) {
    private val RECONCILE = 0
    private val GRANT = 1
    private val ALARM = 2
    private val recoverable = setOf("armed", "awaiting_permission", "awaiting_schedule", "awaiting_clock")

    private fun continuity(r: TimerRun, now: TimerSnapshot, fromBoot: Boolean): Int = when {
        now.boot < 0 -> 2
        r.bootCount >= 0 -> if (r.bootCount == now.boot) 0 else 1
        fromBoot -> 1
        else -> 2
    }

    fun remaining(r: TimerRun): Long? {
        val now = environment.clock()
        val ms = CountdownNative.remaining(r.deadlineWall, r.deadlineElapsed, now.wall, now.elapsed, continuity(r, now, false))
        return if (ms == Long.MIN_VALUE) null else ms
    }

    fun cancel(r: TimerRun) {
        val canceled = environment.openStore().use { store ->
            val latest = store.getRun(r.id) ?: return@use null
            if (store.cancel(latest.id)) latest else null
        }
        canceled?.let { environment.cancelAlarm(it) }
    }

    private fun transition(old: TimerRun, next: TimerRun): Boolean {
        val ok = environment.openStore().use { it.reconcileRun(old, next) }
        if (ok) {
            environment.cancelAlarm(old)
            environment.log("Timer ${old.id}: ${old.state} -> ${next.state}; generation=${next.generation}; ${next.detail}")
        }
        return ok
    }

    private fun expire(r:TimerRun,now:TimerSnapshot,bootRelation:Int,missed:String?=null):TimerRun?{
        val next=if(r.effects and TimerEffectsNative.REPEAT!=0){
            fun field(i:Int)=TimerEffectsNative.next(r.deadlineWall,r.deadlineElapsed,now.wall,now.elapsed,bootRelation,r.durationNs,r.roundingNs,i)
            val wall=field(0);val elapsed=field(1);val rounding=field(2)
            if(wall==Long.MIN_VALUE||elapsed<=now.elapsed||rounding !in 0L..999999L||now.boot<0)null else RepeatDeadline(wall,elapsed,rounding)
        }else null
        val expired=environment.openStore().use{it.expire(r,now,next,missed)}?:return null
        if(missed!=null)environment.cancelAlarm(r)
        expired.successor?.let{
            try{arm(it)}catch(ex:Exception){environment.log("Timer ${it.id}: repeat scheduling deferred: ${ex.message}")}
        }
        return if(missed==null)expired.run else null
    }
    private fun reconcile(r: TimerRun, event: Int, delivered: Long = -1,
        fromBoot: Boolean = false): TimerRun? {
        if (r.state !in recoverable) return null
        // A matching callback proves installation even if the process died before recording armed.
        if (event == ALARM && (r.state !in setOf("armed", "awaiting_schedule") || r.generation != delivered)) return null
        val now = environment.clock()
        val bootRelation = continuity(r, now, fromBoot)
        val allowed = environment.authorized()
        fun evaluate(field: Int) = CountdownNative.evaluate(
            r.deadlineWall, r.deadlineElapsed, r.generation,
            if (r.state == "awaiting_permission") 1 else 0,
            now.wall, now.elapsed, bootRelation, if (allowed) 1 else 0, event, delivered, field
        )
        when (val decision = evaluate(0)) {
            0L -> return null
            1L -> {
                transition(r, r.copy(state = if (r.state == "awaiting_permission") r.state else "awaiting_clock",
                    detail = "Boot continuity unavailable; alarm withheld"))
            }
            3L, 4L -> {
                val why = if (decision == 3L) "Expired before reboot recovery; sound skipped"
                    else "Expired without exact-alarm permission; sound skipped"
                expire(r,now,bootRelation,why)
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
                if (!transition(r, next) || waiting) return null
                try {
                    environment.installAlarm(next, trigger)
                    // Receivers and Activity run on the main looper, so a due
                    // broadcast cannot be handled before this state is committed.
                    if (!environment.openStore().use { it.reconcileRun(next, next.copy(state = "armed", detail = "Armed")) }) {
                        environment.cancelAlarm(next)
                    }
                } catch (ex: Exception) {
                    val permissionMissing = ex is SecurityException || !environment.authorized()
                    transition(next, next.copy(state = if (permissionMissing) "awaiting_permission" else "awaiting_schedule",
                        detail = if (permissionMissing) "Awaiting exact-alarm permission" else "Alarm scheduling failed: ${ex.javaClass.simpleName}: ${ex.message}"))
                }
            }
            6L -> return expire(r,now,bootRelation)
            else -> transition(r, r.copy(state = if (r.state == "awaiting_permission") r.state else "awaiting_clock",
                detail = "Countdown decision failed; alarm withheld"))
        }
        return null
    }

    fun arm(r: TimerRun): String {
        reconcile(r, RECONCILE)
        return environment.openStore().use { it.getRun(r.id)?.detail ?: "Timer unavailable" }
    }

    fun restore(fromBoot: Boolean = false, permissionGranted: Boolean = false) {
        val runs = environment.openStore().use { it.activeRuns() }
        for (r in runs) {
            try {
                reconcile(r, if (permissionGranted) GRANT else RECONCILE, fromBoot = fromBoot)
            } catch (ex: Exception) {
                environment.log("Timer ${r.id} recovery failed: ${ex.javaClass.simpleName}: ${ex.message}")
            }
        }
    }

    fun acceptAlarm(id: Long, generation: Long): TimerRun? {
        val r = environment.openStore().use { it.getRun(id) } ?: return null
        return reconcile(r, ALARM, generation)
    }
}

object TimerScheduler {
    const val SOURCE_ID = "TimerScheduler_v20261214T230130Z"
    const val ACTION_FIRE = "cc0.temporalfractions.a0he7vjet48.FIRE"

    fun bootCount(c: Context): Int = try {
        Settings.Global.getInt(c.contentResolver, "boot_count", -1)
    } catch (_: Exception) { -1 }

    fun authorized(c: Context): Boolean =
        (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()

    internal fun snapshot(c: Context) =
        TimerSnapshot(System.currentTimeMillis(), SystemClock.elapsedRealtime(), bootCount(c))

    private fun controller(c: Context): TimerController {
        val log: (String) -> Unit = { AudioDiagnostics.event(c, it) }
        val transport = AlarmTransport(c, TimerAlarmReceiver::class.java, ACTION_FIRE,
            "fractiontimer://run", "fractiontimer://show", true, log)
        return TimerController(TimerEnvironment({ TimerStore(c) }, { snapshot(c) },
            { authorized(c) }, transport::cancel, transport::install, log))
    }

    fun remaining(c: Context, r: TimerRun): Long? = controller(c).remaining(r)
    fun cancel(c: Context, r: TimerRun) = controller(c).cancel(r)
    fun arm(c: Context, r: TimerRun): String = controller(c).arm(r)
    fun restore(c: Context, fromBoot: Boolean = false, permissionGranted: Boolean = false) {
        controller(c).restore(fromBoot, permissionGranted)
        TimerNotifications.restore(c,fromBoot)
    }
    fun acceptAlarm(c: Context, id: Long, generation: Long): TimerRun? =
        controller(c).acceptAlarm(id, generation)
}

// The same acceptance-to-service handoff is used by the real receiver and a
// separately registered receiver in development builds. Callers own the store
// and receiver identity; no test alarm can enter the production database.
internal fun dispatchTimerAlarm(
    id: Long, generation: Long,
    accept: (Long, Long) -> TimerRun?,
    launch: (TimerRun) -> Unit,
    launchFailed: (TimerRun, Exception) -> Unit,
    log: (String) -> Unit
) {
    val run = try { accept(id, generation) } catch (ex: Exception) {
        log("Timer $id callback rejected: ${ex.javaClass.simpleName}: ${ex.message}")
        null
    } ?: return
    log("Timer alarm accepted: run=${run.id}, name=${run.name}, file=${run.file}")
    try { launch(run) } catch (ex: Exception) {
        launchFailed(run, ex)
        log("Foreground playback service launch failed: ${ex.javaClass.simpleName}: ${ex.message}")
    }
}

class TimerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != TimerScheduler.ACTION_FIRE) return
        dispatchTimerAlarm(i.getLongExtra("run", -1), i.getLongExtra("generation", -1),
            { id, generation -> TimerScheduler.acceptAlarm(c, id, generation) },
            { run -> deliverTimerEffects(c,run) },
            { run, ex ->
                TimerStore(c).use { it.updateRun(run.id, "blocked", "Playback service could not start: ${ex.message}") }
                Log.e("TemporalFractions", "Foreground start failed", ex)
            },
            { AudioDiagnostics.event(c, it) })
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
