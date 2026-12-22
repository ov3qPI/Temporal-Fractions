package cc0.temporalfractions.a0he7vjet48

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

// Development-only diagnostic actions. The release build supplies an empty registry.
internal object DiagnosticsActions {
    val entries: List<Pair<String, (Activity) -> Unit>> =
        listOf(
            "RUN SELF-TESTS" to { activity: Activity -> CountdownSelfTests.show(activity,false) },
            "RUN SELF-TESTS + FOCUS" to { activity: Activity ->
                AlertDialog.Builder(activity).setTitle("Include real audio-focus tests?")
                    .setMessage("These additional silent tests request Android audio focus and may interrupt audio from other applications. Existing timers retain priority.")
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton("Run tests"){_,_->CountdownSelfTests.show(activity,true)}
                    .show()
            }
        )
}

private const val PROBE_ACTION = "cc0.temporalfractions.a0he7vjet48.SELF_TEST_FIRE"

internal data class TestResult(val name: String, val status: String, val detail: String)
internal fun passed(name: String, detail: String) = TestResult(name, "PASS", detail)
internal fun failed(name: String, ex: Throwable) =
    TestResult(name, "FAIL", "${ex.javaClass.simpleName}: ${ex.message ?: "(no message)"}")
internal fun notTested(name: String, detail: String) = TestResult(name, "NOT TESTED", detail)

// A new random database name per fixture; never open or clear the production DB.
// SQLite is real, and reopening uses the same production SQLiteOpenHelper/schema.
private class Fixture(private val context: Context) : AutoCloseable {
    private val database = File(context.cacheDir, "tf_selftest_${UUID.randomUUID()}.sqlite").absolutePath
    val scheduled = mutableMapOf<Pair<Long, Long>, Long>()
    val log = mutableListOf<String>()
    var now = TimerSnapshot(100_000, 50_000, 10)
    var permitted = true
    var rejectInstall = false
    val controller = TimerController(TimerEnvironment(
        { store() }, { now }, { permitted },
        { run -> scheduled.remove(run.id to run.generation) },
        { run, trigger ->
            if (rejectInstall) throw IllegalStateException("Injected alarm installation failure")
            scheduled[run.id to run.generation] = trigger
        }, { log.add(it) }
    ))

    fun store() = TimerStore(context, database)
    fun create(): TimerRun = store().use { db ->
        val p = Preset(0, "Self-test", 0, 2, 14, "", "")
        val id = db.savePreset(p)
        db.createRun(p.copy(id = id), now.wall, now.elapsed, now.boot)
    }
    fun get(id: Long): TimerRun = store().use { it.getRun(id) } ?: error("Missing isolated run $id")
    fun active() = store().use { it.activeRuns() }
    fun expectArmed(id: Long): TimerRun = get(id).also { run ->
        check(run.state == "armed") { "Expected armed, got ${run.state}: ${run.detail}" }
        check(scheduled.keys == setOf(run.id to run.generation)) { "Unexpected scheduled generations: ${scheduled.keys}" }
    }
    override fun close() {
        scheduled.clear()
        if (context.getDatabasePath(database).exists()) {
            check(context.deleteDatabase(database)) { "Could not delete isolated database $database" }
        }
    }
}

private fun runSimulations(context: Context): List<TestResult> {
    val results = mutableListOf<TestResult>()
    fun test(name: String, body: Fixture.() -> String) {
        results += try {
            val detail = Fixture(context).use { it.body() }
            passed(name, detail)
        } catch (ex: Exception) { failed(name, ex) }
        catch (ex: LinkageError) { failed(name, ex) }
        catch (ex: AssertionError) { failed(name, ex) }
    }

    results += try {
        // Execute the original build-time math checks against the installed code.
        FractionMathTest.main(emptyArray())
        passed("Fixed-duration arithmetic and local timestamps", "Existing fraction and DST/timezone assertions executed in the installed APK")
    } catch (ex: Exception) { failed("Fixed-duration arithmetic and local timestamps", ex) }
    catch (ex: LinkageError) { failed("Fixed-duration arithmetic and local timestamps", ex) }

    test("Timer effects: installed JNI and immutable snapshot") {
        for (mask in -16..31) check(TimerEffectsNative.valid(mask)==(mask in 1..7 || mask in 12..15))
        val first=create()
        check(first.effects==TimerEffectsNative.AUDIO)
        store().use { db ->
            val p=checkNotNull(db.preset(first.presetId))
            db.savePreset(p.copy(effects=15))
            check(db.preset(p.id)?.effects==15)
            check(db.getRun(first.id)?.effects==TimerEffectsNative.AUDIO)
            val combined=db.createRun(p.copy(effects=15),now.wall,now.elapsed,now.boot)
            check(db.getRun(combined.id)?.effects==15)
            check(combined.roundingNs==(1000000L-combined.durationNs%1000000L)%1000000L)
        }
        check(TimerEffectsNative.next(20000,10000,90000,10500,0,2000000000,0,0)==91500L)
        check(TimerEffectsNative.next(20000,10000,90000,10500,2,2000000000,0,0)==Long.MIN_VALUE)
        "All effect combinations validated; persisted snapshot independent of preset edits; installed native repeat calculation checked"
    }
    test("Timer effects: version-one SQLite migration") {
        val path=File(context.cacheDir,"tf_migration_${UUID.randomUUID()}.sqlite").absolutePath
        try {
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(path,null).use { db ->
                db.execSQL("CREATE TABLE presets(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,period INTEGER NOT NULL,radix INTEGER NOT NULL,level INTEGER NOT NULL,uri TEXT NOT NULL,file TEXT NOT NULL)");db.execSQL("CREATE TABLE runs(id INTEGER PRIMARY KEY AUTOINCREMENT,preset_id INTEGER NOT NULL,name TEXT NOT NULL,period INTEGER NOT NULL,radix INTEGER NOT NULL,level INTEGER NOT NULL,duration_ns INTEGER NOT NULL,uri TEXT NOT NULL,file TEXT NOT NULL,start_wall INTEGER NOT NULL,start_elapsed INTEGER NOT NULL,deadline_wall INTEGER NOT NULL,deadline_elapsed INTEGER NOT NULL,boot_count INTEGER NOT NULL,generation INTEGER NOT NULL DEFAULT 1,state TEXT NOT NULL,detail TEXT NOT NULL DEFAULT '')")
                db.execSQL("INSERT INTO presets VALUES(5,'Legacy',2,2,3,'content://legacy/audio','legacy.wv')")
                db.execSQL("INSERT INTO runs VALUES(9,5,'Legacy',2,2,3,3944621597292000,'content://legacy/audio','legacy.wv',1000,500,3944622598,3944622098,10,7,'armed','Armed')")
                db.version=1
            }
            TimerStore(context,path).use { db ->
                val p=checkNotNull(db.preset(5))
                val r=checkNotNull(db.getRun(9))
                check(db.readableDatabase.version==3)
                check(p==Preset(5,"Legacy",2,2,3,"content://legacy/audio","legacy.wv"))
                check(r==TimerRun(9,5,"Legacy",2,2,3,3944621597292000L,"content://legacy/audio","legacy.wv",1000,500,3944622598L,3944622098L,10,7,"armed","Armed",1,708000))
                check(db.activeRuns().single()==r)
            }
            "Actual version-one SQLite file migrated in place; legacy row values and identities preserved"
        } finally {
            check(context.deleteDatabase(path))
        }
    }
    test("Notification-only expiration and single manual restart") {
        val r=store().use{it.createRun(Preset(0,"Text",0,2,14,"","",4),now.wall,now.elapsed,now.boot)}
        controller.arm(r)
        val armed=expectArmed(r.id)
        now=now.copy(wall=armed.deadlineWall,elapsed=armed.deadlineElapsed)
        check(controller.acceptAlarm(armed.id,armed.generation)!=null)
        check(get(r.id).state=="completed")
        val notice=store().use{checkNotNull(it.notice(r.id))}
        check(notice.state=="pending")
        now=now.copy(wall=now.wall+700,elapsed=now.elapsed+700)
        val next=store().use{checkNotNull(it.restart(notice,now))}
        check(next.effects==4&&next.startWall==now.wall&&next.deadlineElapsed==now.elapsed+TimeMath.millisCeil(r.durationNs))
        check(store().use{it.restart(notice,now)}==null)
        check(store().use{it.notices()}.isEmpty())
        controller.arm(next)
        check(active().single().id==next.id)
        "Notification-only expiration completed without a playback state; duplicate restart rejected"
    }
    test("Combined automatic recurrence and obsolete notice dismissal") {
        val r=store().use{it.createRun(Preset(0,"Combined",0,2,14,"silent","silent",15),now.wall,now.elapsed,now.boot)}
        controller.arm(r)
        val first=expectArmed(r.id)
        now=now.copy(wall=first.deadlineWall+500,elapsed=first.deadlineElapsed+500)
        check(controller.acceptAlarm(first.id,first.generation)!=null)
        check(get(r.id).state=="fired")
        val old=store().use{checkNotNull(it.notice(r.id))}
        val next=active().single()
        check(next.seriesId==r.id&&next.effects==15&&next.deadlineElapsed>now.elapsed)
        val expected=TimerEffectsNative.next(first.deadlineWall,first.deadlineElapsed,now.wall,now.elapsed,0,r.durationNs,r.roundingNs,1)
        check(next.deadlineElapsed==expected)
        check(store().use{it.restart(old,now)}==null)
        check(controller.acceptAlarm(first.id,first.generation)==null)
        now=now.copy(wall=next.deadlineWall,elapsed=next.deadlineElapsed)
        check(controller.acceptAlarm(next.id,next.generation)!=null)
        check(!store().use{it.markNotice(old,"dismissed")})
        val latest=store().use{checkNotNull(it.notice(r.id))}
        check(latest.runId==next.id&&latest.state=="pending")
        check(store().use{it.markNotice(latest,"dismissed")})
        check(active().size==1)
        controller.cancel(active().single())
        check(active().isEmpty())
        "Repeat successors atomic; stale notification cannot dismiss replacement; swipe does not stop repetition"
    }
    test("Automatic recurrence skips missed reboot and permission intervals") {
        val r=store().use{it.createRun(Preset(0,"Repeat",0,2,14,"","",12),now.wall,now.elapsed,now.boot)}
        controller.arm(r)
        val first=expectArmed(r.id)
        now=TimerSnapshot(first.deadlineWall+TimeMath.millisCeil(r.durationNs)*4,100,11)
        controller.restore(fromBoot=true)
        check(get(r.id).state=="missed"&&store().use{it.notices()}.isEmpty())
        val next=active().single()
        check(next.deadlineWall>now.wall&&next.seriesId==r.id)
        permitted=false
        now=now.copy(wall=next.deadlineWall,elapsed=next.deadlineElapsed)
        controller.restore()
        check(get(next.id).state=="missed")
        check(active().single().state=="awaiting_permission")
        permitted=true
        controller.restore(permissionGranted=true)
        check(active().single().state=="armed")
        "No missed-effect backlog; future repeat survives permission loss and reboot"
    }
    test("Simulated forward/backward clock jumps and timezone change") {
        val first = create()
        controller.arm(first)
        val initial = expectArmed(first.id)
        for (wall in listOf(1_000_000L, 10_000L)) {
            now = now.copy(wall = wall, elapsed = now.elapsed + 500)
            controller.restore()
            val next = expectArmed(first.id)
            check(next.deadlineElapsed == first.deadlineElapsed)
            check(next.deadlineWall == wall + first.deadlineElapsed - now.elapsed)
            check(controller.remaining(next) == first.deadlineElapsed - now.elapsed)
            check(next.startWall == first.startWall && next.startElapsed == first.startElapsed)
            check(next.generation > initial.generation)
            check(scheduled.values.single() == next.deadlineWall)
        }
        val beforeZoneChange = expectArmed(first.id)
        now = now.copy(wall = now.wall + 500, elapsed = now.elapsed + 500)
        controller.restore()
        val afterZoneChange = expectArmed(first.id)
        check(afterZoneChange.deadlineWall == beforeZoneChange.deadlineWall)
        check(afterZoneChange.deadlineElapsed == beforeZoneChange.deadlineElapsed)
        "Production JNI and controller preserve the monotonic deadline; zone-change reconciliation with unchanged clock relation preserves UTC"
    }
    test("Simulated premature, obsolete and duplicate callbacks") {
        val first = create()
        controller.arm(first)
        val old = expectArmed(first.id)
        now = now.copy(wall = 1_000_000, elapsed = first.deadlineElapsed - 1)
        check(controller.acceptAlarm(old.id, old.generation) == null)
        val next = expectArmed(first.id)
        check(next.generation > old.generation && next.deadlineElapsed == first.deadlineElapsed)
        check(controller.acceptAlarm(old.id, old.generation) == null)
        check(get(old.id) == next)
        now = now.copy(wall = next.deadlineWall, elapsed = next.deadlineElapsed)
        check(controller.acceptAlarm(next.id, next.generation) != null)
        check(get(next.id).state == "fired")
        check(controller.acceptAlarm(next.id, next.generation) == null)
        check(active().isEmpty())
        "Early alarm rearmed; stale/duplicate delivery rejected; exactly one fired transition"
    }
    test("Simulated same-boot timer already due during recovery") {
        val first = create()
        controller.arm(first)
        val old = expectArmed(first.id)
        now = now.copy(wall = old.deadlineWall + 1_000, elapsed = old.deadlineElapsed + 1_000)
        controller.restore()
        val due = expectArmed(first.id)
        check(due.deadlineElapsed == first.deadlineElapsed)
        check(due.deadlineWall == old.deadlineWall)
        check(scheduled.values.single() == now.wall)
        check(controller.acceptAlarm(due.id, due.generation) != null)
        check(get(first.id).state == "fired")
        "Already-due same-boot run retained its deadline and scheduled immediate delivery"
    }
    test("Simulated repeated reboot and persisted start history") {
        val first = create()
        controller.arm(first)
        val prior = expectArmed(first.id)
        now = TimerSnapshot(prior.deadlineWall - 3_000, 100, 11)
        controller.restore(fromBoot = true)
        val second = expectArmed(first.id)
        check(second.deadlineElapsed == 3_100L && second.bootCount == 11)
        check(second.startElapsed == first.startElapsed && second.startElapsed > now.elapsed)
        now = TimerSnapshot(prior.deadlineWall - 1_000, 25, 12)
        controller.restore(fromBoot = true)
        val third = expectArmed(first.id)
        check(third.deadlineElapsed == 1_025L && third.deadlineWall == prior.deadlineWall)
        check(third.startWall == first.startWall && third.startElapsed == first.startElapsed)
        now = now.copy(wall = now.wall + 60_000, elapsed = 125)
        controller.restore()
        val fourth = expectArmed(first.id)
        check(fourth.deadlineElapsed == third.deadlineElapsed)
        check(controller.remaining(fourth) == 900L)
        "SQLite reopened across each recovery; no old-boot elapsed-time comparison"
    }
    test("Simulated expired timer after reboot") {
        val first = create()
        controller.arm(first)
        val old = expectArmed(first.id)
        now = TimerSnapshot(old.deadlineWall + 1, 10, 11)
        controller.restore(fromBoot = true)
        check(get(first.id).state == "missed" && active().isEmpty() && scheduled.isEmpty())
        check(controller.acceptAlarm(old.id, old.generation) == null)
        "Expired timer marked missed without requesting playback"
    }
    test("Simulated permission loss and timely restoration") {
        val first = create()
        controller.arm(first)
        val old = expectArmed(first.id)
        now = now.copy(elapsed = now.elapsed + 500, wall = now.wall + 500)
        permitted = false
        controller.restore()
        val waiting = get(first.id)
        check(waiting.state == "awaiting_permission" && waiting.deadlineElapsed == first.deadlineElapsed)
        check(scheduled.isEmpty() && active().single() == waiting)
        check(controller.acceptAlarm(old.id, old.generation) == null)
        permitted = true
        now = now.copy(elapsed = now.elapsed + 500, wall = now.wall + 90_000)
        controller.restore(permissionGranted = true)
        val recovered = expectArmed(first.id)
        check(recovered.deadlineElapsed == first.deadlineElapsed)
        check(recovered.generation > waiting.generation)
        check(recovered.deadlineWall == now.wall + first.deadlineElapsed - now.elapsed)
        "Permission restoration recovered the unexpired timer with a new generation"
    }
    test("Simulated permission restored after expiration") {
        val first = create()
        controller.arm(first)
        val old = expectArmed(first.id)
        // No observed revocation: Android may kill the app when access is revoked.
        now = now.copy(wall = old.deadlineWall + 1, elapsed = old.deadlineElapsed + 1)
        controller.restore(permissionGranted = true)
        check(get(first.id).state == "missed" && scheduled.isEmpty())
        check(controller.acceptAlarm(old.id, old.generation) == null)
        val second = create()
        controller.arm(second)
        val armed = expectArmed(second.id)
        permitted = false
        controller.restore()
        check(get(second.id).state == "awaiting_permission")
        now = now.copy(wall = armed.deadlineWall + 1, elapsed = armed.deadlineElapsed + 1)
        permitted = true
        controller.restore(permissionGranted = true)
        check(get(second.id).state == "missed" && active().isEmpty())
        "Both observed and unobserved permission-loss histories skipped overdue sound"
    }
    test("Simulated permission missing when timer is already due") {
        val first = create()
        controller.arm(first)
        val armed = expectArmed(first.id)
        now = now.copy(wall = armed.deadlineWall, elapsed = armed.deadlineElapsed)
        permitted = false
        controller.restore()
        check(get(first.id).state == "missed" && scheduled.isEmpty() && active().isEmpty())
        "Expired timer with permission unavailable stayed terminal"
    }
    test("Simulated unknown boot identity and deadline overflow") {
        val first = create()
        controller.arm(first)
        val old = expectArmed(first.id)
        now = now.copy(boot = -1)
        check(controller.remaining(old) == null)
        check(controller.acceptAlarm(old.id, old.generation) == null)
        check(get(first.id).state == "awaiting_clock" && scheduled.isEmpty())
        now = now.copy(boot = 10, wall = Long.MAX_VALUE)
        controller.restore()
        check(get(first.id).state == "awaiting_clock" && scheduled.isEmpty())
        "Uncertain clock and arithmetic overflow withheld alarm"
    }
    test("Simulated installation failure, retry and interrupted installation") {
        val first = create()
        rejectInstall = true
        controller.arm(first)
        val waiting = get(first.id)
        check(waiting.state == "awaiting_schedule" && scheduled.isEmpty())
        rejectInstall = false
        controller.restore()
        val next = expectArmed(first.id)
        check(next.generation > waiting.generation)
        // Model a process interrupted after setAlarmClock but before the armed commit.
        store().use { db ->
            check(db.reconcileRun(next, next.copy(state = "awaiting_schedule", detail = "Installing alarm")))
        }
        now = now.copy(wall = next.deadlineWall, elapsed = next.deadlineElapsed)
        check(controller.acceptAlarm(next.id, next.generation) != null)
        check(get(next.id).state == "fired")
        check(controller.acceptAlarm(next.id, next.generation) == null)
        "Retried failed installation and accepted only one matching due callback after interruption"
    }
    test("SQLite persistence, immutable preset snapshot and cancellation") {
        val first = create()
        controller.arm(first)
        val armed = expectArmed(first.id)
        store().use { db ->
            val preset = db.preset(first.presetId) ?: error("Preset not persisted")
            db.savePreset(preset.copy(name = "Changed", level = 1))
        }
        val reopened = get(first.id)
        check(reopened == armed)
        store().use { db -> check(!db.reconcileRun(first, first.copy(state = "missed"))) }
        controller.cancel(reopened)
        check(get(first.id).state == "canceled" && active().isEmpty() && scheduled.isEmpty())
        check(controller.acceptAlarm(first.id, armed.generation) == null)
        controller.restore()
        check(get(first.id).state == "canceled")
        "Real isolated SQLite; stale compare-and-set rejected and canceled run stayed terminal"
    }
    results += try {
        val app = context.applicationContext as? TemporalFractionsApplication
            ?: error("Production Application not registered")
        check(app.startupRecoveryComplete) { "Startup recovery has not completed" }
        passed("Playback recovery: installed application startup", "Manifest-selected Application completed recovery before the diagnostic Activity ran")
    } catch (ex: Exception) { failed("Playback recovery: installed application startup", ex) }
    catch (ex: LinkageError) { failed("Playback recovery: installed application startup", ex) }
    catch (ex: AssertionError) { failed("Playback recovery: installed application startup", ex) }

    test("Playback recovery: process loss after alarm acceptance") {
        val run = create()
        controller.arm(run)
        val armed = expectArmed(run.id)
        now = now.copy(wall = armed.deadlineWall, elapsed = armed.deadlineElapsed)
        check(controller.acceptAlarm(armed.id, armed.generation) != null)
        val fired = get(run.id)
        check(fired.state == "fired")
        scheduled.clear() // The original one-shot alarm has been delivered.
        val recovery = ProcessPlaybackRecovery()
        check(recovery.run { store() } == 1 && recovery.completed)
        val after = get(run.id)
        check(after.state == "interrupted" && after.detail.contains("sound not replayed"))
        check(after == fired.copy(state = after.state, detail = after.detail))
        check(controller.acceptAlarm(run.id, fired.generation) == null)
        check(active().isEmpty() && scheduled.isEmpty())
        "Actual alarm acceptance transaction; new process-recovery instance and reopened SQLite marked the run interrupted without scheduling"
    }
    test("Playback recovery: process loss during preparation") {
        val run = create()
        controller.arm(run)
        val armed = expectArmed(run.id)
        now = now.copy(wall = armed.deadlineWall, elapsed = armed.deadlineElapsed)
        var requested = 0
        dispatchTimerAlarm(armed.id, armed.generation, controller::acceptAlarm,
            { requested++ }, { _, ex -> throw ex }, { log.add(it) })
        check(requested == 1)
        scheduled.clear()
        // The real service leaves the run fired until media/route readiness.
        // Simulate loss during this interval; no live service is destroyed.
        val before = get(run.id)
        check(before.state == "fired")
        check(ProcessPlaybackRecovery().run { store() } == 1)
        val after = get(run.id)
        check(after.state == "interrupted" && after.detail.contains("before playback was confirmed"))
        check(after == before.copy(state = after.state, detail = after.detail))
        dispatchTimerAlarm(run.id, armed.generation, controller::acceptAlarm,
            { requested++ }, { _, ex -> throw ex }, { log.add(it) })
        check(requested == 1 && scheduled.isEmpty())
        "Shared handoff accepted once; persisted preparation state recovered without repeating the launch request"
    }
    test("Playback recovery: process loss during playing") {
        val run = create()
        store().use { db ->
            check(db.fire(run.id, run.generation) != null)
            db.updateRun(run.id, "playing", "Playing")
        }
        val before = get(run.id)
        check(ProcessPlaybackRecovery().run { store() } == 1)
        val after = get(run.id)
        check(after.state == "interrupted" && after.detail.contains("during playback"))
        check(after == before.copy(state = after.state, detail = after.detail))
        check(controller.acceptAlarm(run.id, run.generation) == null)
        "Reopened persisted playing state; only state and detail changed, no playback request"
    }
    test("Playback recovery: preserve countdowns, terminal history and presets") {
        val preserved = listOf("armed", "awaiting_permission", "awaiting_schedule", "awaiting_clock",
            "completed", "stopped", "interrupted", "failed", "blocked", "canceled", "missed").map { state ->
            val run = create()
            store().use { it.updateRun(run.id, state, "Preserve $state") }
            get(run.id)
        }
        val priorPresets = store().use { it.presets(false) }
        val orphan = create()
        store().use { check(it.fire(orphan.id, orphan.generation) != null) }
        val presets = store().use { it.presets(false) }
        check(presets.containsAll(priorPresets))
        val activeBefore = active()
        check(ProcessPlaybackRecovery().run { store() } == 1)
        check(get(orphan.id).state == "interrupted")
        for (run in preserved) check(get(run.id) == run) { "Changed preserved state ${run.state}" }
        check(active() == activeBefore)
        check(store().use { it.presets(false) } == presets)
        check(scheduled.isEmpty())
        "All four recoverable countdown states, seven terminal states, preset snapshots and deadlines preserved exactly; startup sweep did not install alarms"
    }
    test("Playback recovery: idempotence and one sweep per process") {
        val abandoned = create()
        store().use { check(it.fire(abandoned.id, abandoned.generation) != null) }
        val recovery = ProcessPlaybackRecovery()
        check(recovery.run { store() } == 1)
        val recovered = get(abandoned.id)
        check(ProcessPlaybackRecovery().run { store() } == 0)
        check(get(abandoned.id) == recovered)
        val live = create()
        store().use {
            check(it.fire(live.id, live.generation) != null)
            it.updateRun(live.id, "playing", "Playing")
        }
        val before = get(live.id)
        check(recovery.run { error("A completed startup guard must not open the store again") } == 0)
        check(get(live.id) == before)
        check(ProcessPlaybackRecovery().run { store() } == 1)
        check(get(live.id).state == "interrupted" && get(abandoned.id) == recovered)
        "Repeated fresh recovery is idempotent; same-process guard never sweeps live playback; a simulated later process reconciles it"
    }
    test("Playback recovery: SQLite transaction rollback and retry") {
        val fired = create()
        val playing = create()
        store().use { db ->
            check(db.fire(fired.id, fired.generation) != null)
            check(db.fire(playing.id, playing.generation) != null)
            db.updateRun(playing.id, "playing", "Playing")
            // Abort the second state-group UPDATE, after the fired update ran.
            db.writableDatabase.execSQL(
                "CREATE TRIGGER fail_recovery BEFORE UPDATE OF state ON runs " +
                    "WHEN OLD.id = ${playing.id} AND NEW.state = 'interrupted' " +
                    "BEGIN SELECT RAISE(ABORT, 'injected recovery failure'); END")
        }
        val beforeFired = get(fired.id)
        val beforePlaying = get(playing.id)
        val recovery = ProcessPlaybackRecovery()
        var failedAsExpected = false
        try {
            recovery.run { store() }
        } catch (ex: SQLiteException) {
            check(ex.message?.contains("injected recovery failure") == true)
            failedAsExpected = true
        }
        check(failedAsExpected && !recovery.completed)
        check(get(fired.id) == beforeFired && get(playing.id) == beforePlaying)
        store().use { it.writableDatabase.execSQL("DROP TRIGGER fail_recovery") }
        check(recovery.run { store() } == 2 && recovery.completed)
        check(get(fired.id).state == "interrupted" && get(playing.id).state == "interrupted")
        "Real SQLite trigger aborted the second update; both rows rolled back, guard remained incomplete, retry committed both"
    }
    return results
}

// Declared only in the development manifest. No path to production playback or DB.
class SelfTestAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == PROBE_ACTION) deliver?.invoke(intent)
    }

    companion object {
        internal var deliver: ((Intent) -> Unit)? = null
    }
}

private class LiveProbe(
    private val context: Context,
    private val handler: Handler,
    private val completed: (TestResult) -> Unit
) {
    private val label = "Real Android exact-alarm scheduling and delivery"
    private val token = UUID.randomUUID().toString()
    private val database = File(context.cacheDir, "tf_selftest_$token.sqlite").absolutePath
    private val prefix = "fractiontimer://selftest/$token"
    private val attempts = mutableListOf<TimerRun>()
    private val events = mutableListOf<String>()
    private val transport = AlarmTransport(context, SelfTestAlarmReceiver::class.java,
        PROBE_ACTION, prefix, "$prefix/show", false) { events.add(it) }
    private var sampledClock: TimerSnapshot? = null
    private val controller = TimerController(TimerEnvironment(
        { TimerStore(context, database) }, { TimerScheduler.snapshot(context).also { sampledClock = it } },
        { TimerScheduler.authorized(context) }, transport::cancel,
        { run, trigger -> attempts.add(run); transport.install(run, trigger) },
        { events.add(it) }
    ))
    private var runId: Long? = null
    private var ownsReceiver = false
    private var closed = false
    private var deliveries = 0
    private val receiver: (Intent) -> Unit = { receive(it) }
    private val timeout = Runnable {
        val result = if (TimerScheduler.authorized(context)) {
            TestResult(label, "FAIL", "No accepted delivery in 30 seconds; callbacks=$deliveries")
        } else notTested(label, "Exact-alarm permission became unavailable")
        finish(result)
    }

    fun start() {
        try {
            if (!TimerScheduler.authorized(context)) {
                finish(notTested(label, "Exact-alarm permission is unavailable")); return
            }
            val clock = TimerScheduler.snapshot(context)
            if (clock.boot < 0) { finish(notTested(label, "Boot identity unavailable")); return }
            if (SelfTestAlarmReceiver.deliver != null) {
                finish(notTested(label, "Another probe is already running")); return
            }
            SelfTestAlarmReceiver.deliver = receiver
            ownsReceiver = true
            val run = TimerStore(context, database).use { db ->
                val p = Preset(0, "Silent self-test", 0, 2, 14, "", "")
                val id = db.savePreset(p)
                db.createRun(p.copy(id = id), clock.wall, clock.elapsed, clock.boot)
            }
            runId = run.id
            controller.arm(run)
            val installed = TimerStore(context, database).use { it.getRun(run.id) }
                ?: error("Probe run missing")
            check(installed.state == "armed") { "Probe not armed: ${installed.state}: ${installed.detail}" }
            handler.postDelayed(timeout, 30_000)
        } catch (ex: Exception) { finish(failed(label, ex)) }
        catch (ex: LinkageError) { finish(failed(label, ex)) }
    }

    private fun receive(intent: Intent) {
        val id = runId ?: return
        val generation = intent.getLongExtra("generation", -1)
        if (closed || intent.dataString != "$prefix/$id/$generation" ||
            intent.getLongExtra("run", -1) != id) return
        try {
            deliveries++
            val before = TimerStore(context, database).use { it.getRun(id) } ?: error("Probe row missing")
            val accepted = controller.acceptAlarm(id, generation)
            if (accepted != null) {
                val elapsed = sampledClock?.elapsed ?: error("Missing production clock sample")
                check(elapsed >= before.deadlineElapsed) { "Accepted before monotonic deadline" }
                check(TimerStore(context, database).use { it.getRun(id)?.state } == "fired")
                check(controller.acceptAlarm(id, generation) == null)
                finish(passed(label, "Real setAlarmClock broadcast; fired once, observed ${elapsed - before.deadlineElapsed} ms after deadline; callbacks=$deliveries"))
            } else {
                val current = TimerStore(context, database).use { it.getRun(id) } ?: error("Probe row lost")
                check(current.state == "armed") { "Probe stopped: ${current.state}: ${current.detail}" }
            }
        } catch (ex: Exception) { finish(failed(label, ex)) }
        catch (ex: LinkageError) { finish(failed(label, ex)) }
    }

    fun cancel() {
        if (closed) return
        finish(notTested(label, "Test dialog closed"))
    }

    private fun finish(result: TestResult) {
        if (closed) return
        closed = true
        handler.removeCallbacks(timeout)
        if (ownsReceiver && SelfTestAlarmReceiver.deliver === receiver) SelfTestAlarmReceiver.deliver = null
        var final = result
        try {
            attempts.forEach(transport::cancel)
            if (context.getDatabasePath(database).exists()) {
                check(context.deleteDatabase(database)) { "Could not remove isolated probe database" }
            }
            check(events.none { it.contains("alarm cleanup failed") }) { "Probe alarm cleanup failed" }
        } catch (ex: Exception) { final = failed(label, ex) }
        val detail = (listOf(final.detail) + events).joinToString("\n  ")
        completed(final.copy(detail = detail))
    }
}

private object CountdownSelfTests {
    @Suppress("DEPRECATION")
    fun show(activity: Activity, focusOptIn: Boolean) {
        val context = activity.applicationContext
        val handler = Handler(Looper.getMainLooper())
        val started = Instant.now()
        val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
        val dialog = Dialog(activity)
        dialog.setTitle("Temporal Fractions self-tests")
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(16, 16, 16, 16)
        }
        val display = TextView(activity).apply {
            setTextColor(Color.RED)
            textSize = 13f
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(activity).apply { addView(display) }
        val height = (activity.resources.displayMetrics.heightPixels * 0.55).toInt()
        panel.addView(scroll, LinearLayout.LayoutParams(-1, height))
        val results = mutableListOf<TestResult>()
        var pending = true
        var probe: LiveProbe? = null
        val canceled = AtomicBoolean(false)
        fun report(): String = buildString {
            append("Temporal Fractions — self-tests\n")
            append("Application ID: ").append(activity.packageName).append('\n')
            append("Version: ").append(info.versionName).append('\n')
            append("versionCode: ").append(info.longVersionCode).append('\n')
            append("Source revision: ").append(BuildInfo.SOURCE_REVISION).append('\n')
            append("Started UTC: ").append(started).append('\n')
            append("Real audio-focus tests: ").append(if(focusOptIn)"opted in" else "not requested").append('\n')
            append("Status: ").append(if (pending) "RUNNING" else "COMPLETE").append('\n')
            append("PASS: ").append(results.count { it.status == "PASS" })
                .append("   FAIL: ").append(results.count { it.status == "FAIL" })
                .append("   NOT TESTED: ").append(results.count { it.status == "NOT TESTED" }).append("\n\n")
            results.forEach { append(it.status).append(" — ").append(it.name).append("\n  ").append(it.detail).append("\n\n") }
            if (pending) append("Running tests…")
        }
        fun refresh() { display.text = report() }
        val buttons = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Button(activity).apply {
            text = "COPY"
            setTextColor(Color.RED)
            setBackgroundColor(Color.BLACK)
            setOnClickListener {
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Temporal Fractions self-tests", report()))
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(Button(activity).apply {
            text = "CLOSE"
            setTextColor(Color.RED)
            setBackgroundColor(Color.BLACK)
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(buttons)
        dialog.setContentView(panel)
        dialog.setOnDismissListener { canceled.set(true); probe?.cancel() }
        dialog.show()
        dialog.window?.setLayout((activity.resources.displayMetrics.widthPixels * 0.92).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT)
        refresh()

        // Run SQLite and simulated scheduling on a worker; real AlarmManager delivery
        // and its state commits remain on the main looper just like production.
        Thread {
            val simulated = runSimulations(context)
            handler.post {
                if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@post
                results.addAll(simulated)
                results.add(notTested("Actual device clock/timezone change", "System settings unchanged; only injected clock inputs tested"))
                results.add(notTested("Actual device reboot", "No privileged reboot attempted; boot recovery simulated"))
                results.add(notTested("Actual exact-alarm permission revocation/restoration", "System permission unchanged; permission histories simulated"))
                refresh()
                probe = LiveProbe(context, handler) { result ->
                    results.add(result)
                    if (dialog.isShowing) refresh()
                    if (!canceled.get()) Thread {
                        val audio = runAudioTests(context, canceled)
                        handler.post {
                            if (!canceled.get() && dialog.isShowing) {
                                results.addAll(audio)
                                refresh()
                            }
                        }
                        if (!canceled.get()) {
                            val serviceTests = runServiceTests(context, canceled, focusOptIn)
                            handler.post {
                                if (!canceled.get() && dialog.isShowing) {
                                    results.addAll(serviceTests)
                                    pending = false
                                    refresh()
                                }
                            }
                        }
                    }.start()
                }
                probe.start()
            }
        }.start()
    }
}
