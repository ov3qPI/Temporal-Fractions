package cc0.temporalfractions.a0he7vjet48

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import java.io.File
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val SERVICE_ALARM = "cc0.temporalfractions.a0he7vjet48.SERVICE_TEST_FIRE"
private const val SERVICE_NOTICE = 18317
private class ServiceProbeSkipped(message:String):Exception(message)
private val main = Handler(Looper.getMainLooper())
private fun <T> onMain(body:()->T):T {
    if(Looper.myLooper()==Looper.getMainLooper())return body()
    val task=FutureTask(Callable{body()})
    check(main.post(task)){"Main looper rejected task"}
    try{return task.get(10,TimeUnit.SECONDS)}
    catch(ex:ExecutionException){throw ex.cause?:ex}
    finally{if(!task.isDone)task.cancel(false)}
}
private object ServiceTestRegistry {
    @Volatile var current:ServiceRig?=null
}

// Non-exported, development-only subclass of the actual production service.
// No configuration from an untrusted intent can select a database or fixture.
class SelfTestPlaybackService:PlaybackService(){
    private var rig:ServiceRig?=null
    internal override val isolated=true
    internal override val notificationId=SERVICE_NOTICE
    internal override val failureNotificationId=18320
    internal override val notificationChannel="temporal_playback_selftest"
    internal override val requestFocus:Boolean get()=rig?.useFocus==true
    internal override fun openStore()=checkNotNull(rig).store()
    internal override fun restricted()=checkNotNull(rig).restricted
    internal override fun routeEligible(obj:Any)=OutputRouteGuard.routed(obj)&&rig?.denyRoute!=true
    internal override fun event(message:String){rig?.record(message)}
    internal override fun onReleased(){rig?.releaseRival()}
    override fun onCreate(){
        rig=ServiceTestRegistry.current
        super.onCreate()
        rig?.service=this
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        val r=rig
        val noticeStop=intent!=null&&intent.action=="STOP"&&intent.hasExtra("token")
        if(r==null||r!==ServiceTestRegistry.current||r.closed||
            (!noticeStop&&intent?.getStringExtra("harness")!=r.token)){
            stopSelf();return START_NOT_STICKY
        }
        return super.onStartCommand(intent,flags,startId)
    }
    override fun onDestroy(){
        val r=rig
        try{super.onDestroy()}finally{
            r?.releaseRival()
            if(r!=null&&r.service===this)r.service=null
            r?.record("SERVICE_DESTROYED")
            rig=null
        }
    }
}

class SelfTestPlaybackAlarmReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action!=SERVICE_ALARM)return
        val rig=ServiceTestRegistry.current?:return
        val id=intent.getLongExtra("run",-1)
        val generation=intent.getLongExtra("generation",-1)
        if(rig.closed||intent.dataString!="${rig.prefix}/$id/$generation")return
        if(PlaybackService.playing||rig.canceled.get()){
            rig.record("PRIORITY_DENIED")
            return
        }
        dispatchTimerAlarm(id,generation,
            rig.controller::acceptAlarm,
            { run ->
                rig.record("ALARM_DELIVERED run=${run.id}")
                context.startForegroundService(rig.command("ALARM").putExtra("run",run.id))
            },
            { run,ex->rig.store().use{it.updateRun(run.id,"blocked","Foreground service launch failed: ${ex.message}")} },
            rig::record)
    }
}

private class ServiceRig(
    val context:Context,
    val canceled:AtomicBoolean,
    forceRestricted:Boolean=false,
    val useFocus:Boolean=false,
    private val loseRouteDuringSeek:Boolean=false
):AutoCloseable{
    val token=UUID.randomUUID().toString()
    val prefix="fractiontimer://service-selftest/$token"
    private val dir=File(context.cacheDir,"tf_service_$token")
    private val database=File(dir,"runs.sqlite").absolutePath
    val events=CopyOnWriteArrayList<String>()
    @Volatile var service:SelfTestPlaybackService?=null
    @Volatile var closed=false
    @Volatile var denyRoute=false
        private set
    val restricted=forceRestricted||OutputRouteGuard.enabled(context)
    private val manager=context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notices=context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private var rival:AudioFocusRequest?=null
    private val installed=mutableListOf<TimerRun>()
    private val transport=AlarmTransport(context,SelfTestPlaybackAlarmReceiver::class.java,
        SERVICE_ALARM,prefix,"$prefix/show",false,::record)
    val controller=TimerController(TimerEnvironment(
        {store()}, {TimerScheduler.snapshot(context)}, {TimerScheduler.authorized(context)},transport::cancel,
        {run,trigger->installed.add(run);transport.install(run,trigger)},::record
    ))
    val wav=File(dir,"silent.wav")
    val wv=File(dir,"silent.wv")
    val invalid=File(dir,"invalid.wv")
    init{
        available()
        OutputRouteGuard.prereq(context,restricted)?.let{throw ServiceProbeSkipped(it)}
        check(dir.mkdir()){"Cannot create isolated service workspace"}
        try{
            wav.writeBytes(silentWav(8))
            wv.writeBytes(Base64.decode(AudioFixtures.SILENT,Base64.DEFAULT))
            invalid.writeBytes(byteArrayOf(1,2,3,4,5,6,7,8))
            onMain{
                available()
                if(ServiceTestRegistry.current!=null)throw ServiceProbeSkipped("Another service test is running")
                ServiceTestRegistry.current=this
            }
        }catch(ex:Exception){dir.deleteRecursively();throw ex}
    }
    fun record(message:String){
        events.add(message)
        if(loseRouteDuringSeek&&message=="Playback SEEK_REQUEST")denyRoute=true
    }
    fun available(){
        if(canceled.get())throw ServiceProbeSkipped("Self-test dialog closed")
        if(PlaybackService.playing||events.any{it=="PRIORITY_DENIED"||it=="Playback PRIORITY_DENIED"||it.contains("Interrupted by higher-priority playback")})
            throw ServiceProbeSkipped("Production timer or preview took priority")
    }
    fun store()=TimerStore(context,database)
    fun create(file:File,clock:TimerSnapshot=TimerScheduler.snapshot(context),name:String="Silent self-test"):TimerRun=store().use{db->
        val p=Preset(0,name,0,2,14,Uri.fromFile(file).toString(),file.name)
        val id=db.savePreset(p)
        db.createRun(p.copy(id=id),clock.wall,clock.elapsed,clock.boot)
    }
    fun command(action:String)=Intent(context,SelfTestPlaybackService::class.java)
        .setAction(action).putExtra("harness",token)
    fun send(intent:Intent){
        onMain{available();context.startService(intent)}
    }
    fun start(run:TimerRun){
        store().use{check(it.fire(run.id,run.generation)!=null){"Could not create isolated fired state"}}
        send(command("ALARM").putExtra("run",run.id))
    }
    fun schedule(vararg runs:TimerRun){
        if(!TimerScheduler.authorized(context))throw ServiceProbeSkipped("Exact-alarm permission unavailable")
        if(TimerScheduler.bootCount(context)<0)throw ServiceProbeSkipped("Boot identity unavailable")
        onMain{
            available()
            for(run in runs){
                controller.arm(run)
                check(state(run)=="armed"){"Real test alarm not armed"}
            }
        }
    }
    fun state(run:TimerRun)=store().use{it.getRun(run.id)?.state?:error("Isolated run missing")}
    fun detail(run:TimerRun)=store().use{it.getRun(run.id)?.detail?:error("Isolated run missing")}
    fun await(message:String,ms:Long=15000,condition:()->Boolean){
        val deadline=SystemClock.elapsedRealtime()+ms
        while(true){
            available()
            if(condition())return
            check(SystemClock.elapsedRealtime()<deadline){"$message timed out; ${events.takeLast(14).joinToString(" | ")}"}
            Thread.sleep(50)
        }
    }
    fun awaitState(run:TimerRun,wanted:String){
        await("Run ${run.id} -> $wanted"){
            val current=state(run)
            check(current==wanted||current !in setOf("completed","stopped","blocked","failed","interrupted")){"Run ${run.id}: expected $wanted, got $current: ${detail(run)}"}
            current==wanted
        }
    }
    fun begin(run:TimerRun)=events.lastOrNull{it.startsWith("Playback BEGIN run=${run.id} ")}?:error("Missing session start")
    fun key(run:TimerRun)=begin(run).substringAfter(" key=").substringBefore(" ")
    fun generation(run:TimerRun)=begin(run).substringAfter(" generation=").substringBefore(" ").toLong()
    fun stopToken(token:String){send(command("STOP").putExtra("token",token))}
    fun stopCurrent(){send(command("STOP"))}
    fun destroy(){onMain{context.stopService(command("STOP"))}}
    fun waitDestroyed(){await("Service destruction"){service==null}}
    fun oldNotificationAction():PendingIntent?=onMain{
        notices.activeNotifications.firstOrNull{it.id==SERVICE_NOTICE}?.notification?.actions?.firstOrNull()?.actionIntent
    }
    fun replayOldNotice(old:PendingIntent?):String{
        if(old==null)return "old notification PendingIntent NOT TESTED (not visible to notification manager)"
        val staleCount=events.count{it=="Playback STALE stop-action"}
        try{old.send()}catch(_:PendingIntent.CanceledException){return "old notification PendingIntent canceled"}
        await("Delivered obsolete notification rejected",2000){events.count{it=="Playback STALE stop-action"}>staleCount}
        return "delivered obsolete notification rejected"
    }
    fun requestRival(gain:Int){
        onMain{
            available()
            val request=AudioFocusRequest.Builder(gain)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener({_->},main).build()
            if(manager.requestAudioFocus(request)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){
                manager.abandonAudioFocusRequest(request)
                throw ServiceProbeSkipped("Android denied competing audio-focus request")
            }
            rival=request
            record("RIVAL_FOCUS_GRANTED")
        }
    }
    fun releaseRival(){
        val request=rival?:return
        rival=null
        val granted=try{manager.abandonAudioFocusRequest(request)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED}catch(_:Exception){false}
        record(if(granted)"RIVAL_FOCUS_RELEASED" else "CLEANUP_FAILED rival-focus")
    }
    private fun ledger():String{
        val counts=mutableMapOf<String,Int>()
        for(event in events){
            val delta=when{
                event.startsWith("Playback ACQUIRE ")->1
                event.startsWith("Playback RELEASE ")->-1
                else->continue
            }
            val resource=event.substringAfter(if(delta==1)"ACQUIRE " else "RELEASE ").substringBefore(" ")
            val n=(counts[resource]?:0)+delta
            check(n in 0..1){"Resource overlap or underflow: $resource=$n"}
            counts[resource]=n
        }
        check(counts.values.all{it==0}){"Resource ledger not balanced: $counts"}
        check(events.none{it.contains("CLEANUP_FAILED")||it.contains("alarm cleanup failed")||it.contains("WavPack cleanup:")&&it.endsWith("success=false")}){"Cleanup failure: ${events.filter{it.contains("CLEANUP_FAILED")||it.contains("cleanup")}.takeLast(10)}"}
        val begun=events.count{it.startsWith("Playback BEGIN ")}
        val ended=events.count{it.startsWith("Playback END ")&&it.contains(" clean=true ")}
        check(begun==ended){"Session begin/end imbalance: $begun/$ended"}
        check(events.count{it=="RIVAL_FOCUS_GRANTED"}==events.count{it=="RIVAL_FOCUS_RELEASED"}){"Competing focus not released"}
        return "Balanced $begun session(s); resources=${counts.keys.sorted()}"
    }
    var cleanupEvidence=""
        private set
    override fun close(){
        closed=true
        // Never touch production service, production database, or real user alarms.
        onMain{
            installed.forEach{run->
                transport.cancel(run)
                val show=Intent(context,MainActivity::class.java).setAction("OPEN_TIMER").setData(Uri.parse("$prefix/show/${run.id}"))
                PendingIntent.getActivity(context,0,show,PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.cancel()
            }
            releaseRival()
            context.stopService(command("STOP"))
        }
        val deadline=SystemClock.elapsedRealtime()+6000
        while(service!=null&&SystemClock.elapsedRealtime()<deadline)Thread.sleep(50)
        check(service==null){"Service did not finish; isolated fixtures retained at ${dir.name}"}
        onMain{
            if(ServiceTestRegistry.current===this)ServiceTestRegistry.current=null
            notices.cancel(SERVICE_NOTICE);notices.cancel(18320)
        }
        val noticeDeadline=SystemClock.elapsedRealtime()+2000
        while(notices.activeNotifications.any{it.id==SERVICE_NOTICE||it.id==18320}&&SystemClock.elapsedRealtime()<noticeDeadline)Thread.sleep(50)
        check(notices.activeNotifications.none{it.id==SERVICE_NOTICE||it.id==18320}){"Test notification remained active"}
        cleanupEvidence=ledger()+"; test notifications absent"
        check(dir.deleteRecursively()){"Failed to delete isolated service workspace"}
    }
}

internal fun runServiceTests(context:Context,canceled:AtomicBoolean,focusOptIn:Boolean):List<TestResult>{
    val results=mutableListOf<TestResult>()
    fun test(name:String,restricted:Boolean=false,focus:Boolean=false,loseRoute:Boolean=false,body:ServiceRig.()->String){
        results+=try{
            val rig=ServiceRig(context,canceled,restricted,focus,loseRoute)
            val detail=rig.use{it.body()}
            passed(name,"$detail; ${rig.cleanupEvidence}")
        }catch(ex:ServiceProbeSkipped){notTested(name,ex.message?:"Unavailable")}
        catch(ex:Exception){failed(name,ex)}
        catch(ex:LinkageError){failed(name,ex)}
        catch(ex:AssertionError){failed(name,ex)}
    }
    results+=try{
        val p=AudioPolicyNative
        check(!p.mayTakePlayback(true,true,false)&&p.mayTakePlayback(false,true,true)&&p.mayTakePlayback(true,false,false))
        check(p.sameSession(5,7,5,7,2,2,true)&&!p.sameSession(5,7,6,7,2,2,true)&&!p.sameSession(5,7,5,7,2,2,false))
        check(p.terminalState(false,false,false,false)==4&&p.terminalState(true,false,false,false)==0)
        passed("Rust production priority, session identity and terminal decisions","Installed JNI rejects an isolated claimant while production owns playback, rejects obsolete UUIDs and inactive sessions, and classifies terminal states")
    }catch(ex:Exception){failed("Rust production priority, session identity and terminal decisions",ex)}
    catch(ex:LinkageError){failed("Rust production priority, session identity and terminal decisions",ex)}
    test("Production service: real alarm → WavPack → completed"){
        val r=create(wv)
        schedule(r)
        awaitState(r,"playing")
        awaitState(r,"completed")
        check(events.count{it=="ALARM_DELIVERED run=${r.id}"}==1)
        check(events.any{it.startsWith("WavPack drain complete:")})
        check(events.any{it=="Playback RELEASE wavpack-worker"})
        "Actual AlarmManager broadcast, shared receiver handoff, real service, native decode, AudioTrack drain and persisted completion"
    }
    test("Production service: competing runs, stale controls and rejected preview"){
        val first=create(wv,name="First silent run")
        start(first);awaitState(first,"playing")
        val previous=checkNotNull(service)
        val oldKey=key(first);val oldGeneration=generation(first)
        val oldNotice=oldNotificationAction()
        val second=create(wav,name="Second silent run")
        start(second);awaitState(second,"playing");awaitState(first,"interrupted")
        check(service===previous){"Expected replacement within the same service instance"}
        check(events.indexOf("Playback RELEASE wavpack-worker") in 0 until events.indexOf(begin(second))){"Replacement started before prior worker termination"}
        send(command("PREVIEW").putExtra("uri",Uri.fromFile(wav).toString()).putExtra("file",wav.name))
        await("Preview rejection"){events.any{it=="Playback PREVIEW_REJECTED run=${second.id}"}}
        stopToken(oldKey)
        await("Stale STOP rejected"){events.contains("Playback STALE stop-action")}
        val noticeEvidence=replayOldNotice(oldNotice)
        onMain{
            previous.backendFinished(oldGeneration,"Completed")
            previous.sessionAction(oldGeneration,"Stopped")
        }
        check(events.contains("Playback STALE backend generation=$oldGeneration"))
        check(events.contains("Playback STALE media-session generation=$oldGeneration"))
        Thread.sleep(250);check(state(second)=="playing")
        stopCurrent();awaitState(second,"stopped")
        "Prior worker joined before replacement, preview rejected, stale STOP and injected late backend/media-session callbacks ignored; $noticeEvidence"
    }
    test("Production service: simultaneous real alarm deliveries"){
        val now=TimerScheduler.snapshot(context)
        val first=create(wav,now,"Simultaneous A")
        val second=create(wav,now,"Simultaneous B")
        check(first.deadlineElapsed==second.deadlineElapsed)
        schedule(first,second)
        await("Both simultaneous alarms delivered"){
            events.contains("ALARM_DELIVERED run=${first.id}")&&events.contains("ALARM_DELIVERED run=${second.id}")
        }
        await("Exactly one survivor"){
            setOf(state(first),state(second))==setOf("interrupted","playing")
        }
        val survivor=if(state(first)=="playing")first else second
        awaitState(survivor,"completed")
        check(events.count{it.startsWith("Playback BEGIN run=")}==2)
        "Equal monotonic deadlines; two real deliveries, exactly one surviving playback session, then completion"
    }
    test("Production service: obsolete STOP after destruction and recreation"){
        val first=create(wav)
        start(first);awaitState(first,"playing")
        val oldService=checkNotNull(service)
        val oldKey=key(first);val oldGeneration=generation(first)
        val oldNotice=oldNotificationAction()
        stopCurrent();awaitState(first,"stopped");waitDestroyed()
        val second=create(wav)
        start(second);awaitState(second,"playing")
        check(service!==oldService&&key(second)!=oldKey){"Session identity reused"}
        stopToken(oldKey)
        await("Old service token rejected"){events.contains("Playback STALE stop-action")}
        val noticeEvidence=replayOldNotice(oldNotice)
        onMain{oldService.backendFinished(oldGeneration,"Completed");oldService.sessionAction(oldGeneration,"Stopped")}
        Thread.sleep(250);check(state(second)=="playing")
        stopCurrent();awaitState(second,"stopped")
        "Old service UUID/generation cannot stop recreated service; callbacks to destroyed instance are inert; $noticeEvidence"
    }
    test("Production service: restricted MediaPlayer seek and authorization",restricted=true){
        val r=create(wav)
        start(r);awaitState(r,"playing")
        val order=listOf("Playback MUTED","Playback SEEK_REQUEST","Playback SEEK_COMPLETE","Playback AUTHORIZED","Playback STATE run=${r.id} Playing").map{events.indexOf(it)}
        check(order.all{it>=0}&&order.zipWithNext().all{(a,b)->a<b}){"Authorization order invalid: $order"}
        awaitState(r,"completed")
        "Actual eligible Android route; volume set to zero, real seek callback, route recheck and unmute in that order; silent fixture"
    }
    test("Production service: route loss injected during pending seek",restricted=true,loseRoute=true){
        val r=create(wav)
        start(r);awaitState(r,"blocked")
        check(events.contains("Playback MUTED")&&events.contains("Playback SEEK_REQUEST"))
        check(events.none{it=="Playback AUTHORIZED"||it=="Playback STATE run=${r.id} Playing"})
        "Real MediaPlayer seek on eligible route; injected deny-only route loss prevented authorization"
    }
    test("Production service: destruction and repeated backend cycles"){
        repeat(3){i->
            val r=create(if(i%2==0)wv else wav)
            start(r);awaitState(r,"playing")
            destroy();awaitState(r,"interrupted");waitDestroyed()
        }
        check(events.count{it.startsWith("Playback BEGIN ")}==3)
        check(events.count{it=="Playback RELEASE wavpack-worker"}==2)
        "Three separate Android service lifecycles; two joined decoder workers and one MediaPlayer"
    }
    test("Production service: corrupt source and duplicate terminal command"){
        val r=create(invalid)
        start(r);awaitState(r,"failed");waitDestroyed()
        check(events.any{it=="Playback RELEASE wavpack-worker"})
        val count=events.count{it.startsWith("Playback BEGIN ")}
        send(command("ALARM").putExtra("run",r.id))
        await("Terminal run replay rejected"){events.any{it.startsWith("Playback ALARM_REJECTED run=${r.id} ")}}
        check(state(r)=="failed"&&events.count{it.startsWith("Playback BEGIN ")}==count)
        "Native decode failure persisted, worker joined, terminal run not restarted"
    }
    for((name,gain,loss) in listOf(Triple("permanent",AudioManager.AUDIOFOCUS_GAIN,AudioManager.AUDIOFOCUS_LOSS),
        Triple("transient",AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,AudioManager.AUDIOFOCUS_LOSS_TRANSIENT))){
        val label="Production service: actual $name audio-focus loss"
        if(!focusOptIn){results.add(notTested(label,"Opt in using RUN SELF-TESTS + FOCUS; may interrupt other apps"));continue}
        test(label,focus=true){
            val r=create(wav)
            start(r);awaitState(r,"playing")
            check(events.contains("Playback ACQUIRE audio-focus"))
            requestRival(gain)
            awaitState(r,"interrupted")
            check(events.contains("Playback FOCUS_LOSS change=$loss")){"Expected OS callback $loss; ${events.filter{it.contains("FOCUS")}}"}
            waitDestroyed()
            Thread.sleep(500);check(state(r)=="interrupted"&&service==null)
            "Real Android focus request and loss callback $loss; released focus, no automatic resumption"
        }
    }
    return results
}
