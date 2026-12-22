package cc0.temporalfractions.a0he7vjet48

import android.app.Notification
import android.app.NotificationManager
import android.media.session.MediaController
import android.media.session.MediaSession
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val SERVICE_ALARM = "cc0.temporalfractions.a0he7vjet48.SERVICE_TEST_FIRE"
private const val SERVICE_NOTICE = 18317
private const val TEXT_NOTICE = 18321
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
    internal override val preparationBudget:Long get()=rig?.budget?:PREPARATION_TIMEOUT_MS
    internal override fun preparationStage(stage:String){rig?.stall(stage)}
    internal override fun preparationLogger(): (String)->Unit {
        val current=rig
        return {message->current?.record(message)}
    }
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
        val rig=ServiceTestRegistry.current?:return
        if(intent.action==TimerNotifications.RESTART||intent.action==TimerNotifications.DISMISS){
            if(!rig.closed&&!rig.canceled.get()&&intent.dataString?.startsWith("${rig.prefix}/notice/")==true){
                rig.receiveNotice(intent)
            }
            return
        }
        if(intent.action!=SERVICE_ALARM)return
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
    private val loseRouteDuringSeek:Boolean=false,
    private val stallAt:String?=null,
    val budget:Long=PREPARATION_TIMEOUT_MS
):AutoCloseable{
    private val stalled=AtomicBoolean(false)
    private val stallGate=CountDownLatch(1)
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
    // Deliberately ignore interrupts to model a provider or native operation
    // that does not cooperate with cancellation. A hard test-only ceiling and
    // close() both release the injected stall.
    fun stall(stage:String){
        if(stage!=stallAt||!stalled.compareAndSet(false,true))return
        record("PREPARATION_STALL $stage")
        val until=SystemClock.elapsedRealtime()+30000
        while(stallGate.count!=0L&&SystemClock.elapsedRealtime()<until){
            try{stallGate.await(100,TimeUnit.MILLISECONDS)}catch(_:InterruptedException){}
        }
        record("PREPARATION_STALL_RETURN $stage")
    }
    fun releaseStall(){stallGate.countDown()}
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
    fun create(file:File,clock:TimerSnapshot=TimerScheduler.snapshot(context),name:String="Silent self-test",effects:Int=TimerEffectsNative.AUDIO):TimerRun=store().use{db->
        val p=Preset(0,name,0,2,14,Uri.fromFile(file).toString(),file.name,effects)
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
    private val textChannel="temporal_text_selftest"
    private val noticeActions=mutableListOf<PendingIntent>()
    @Suppress("DEPRECATION")
    fun mediaPause(){
        onMain{
            available()
            val notice=notices.activeNotifications.firstOrNull{it.id==SERVICE_NOTICE}?.notification
                ?:throw ServiceProbeSkipped("Media notification not visible")
            val session=notice.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
                ?:error("Media notification has no session token")
            MediaController(context,session).transportControls.pause()
        }
    }
    fun postText(run:TimerRun):PendingIntent{
        if(!TimerScheduler.authorized(context))throw ServiceProbeSkipped("Exact-alarm permission unavailable")
        if(TimerScheduler.bootCount(context)<0)throw ServiceProbeSkipped("Boot identity unavailable")
        return onMain{
            available()
            if(!TimerNotifications.available(context,textChannel,"Timer notification self-tests"))
                throw ServiceProbeSkipped("Silent test notifications unavailable")
            val n=store().use{checkNotNull(it.notice(run.id))}
            val notice=TimerNotifications.build(context,n,run,textChannel,SelfTestPlaybackAlarmReceiver::class.java,"$prefix/notice")
            val action=checkNotNull(notice.actions?.singleOrNull()){"Missing Restart action"}
            check(action.title.toString()=="Restart")
            noticeActions.add(action.actionIntent)
            notice.deleteIntent?.let{noticeActions.add(it)}
            notices.notify(TEXT_NOTICE,notice)
            check(store().use{it.markNotice(n,"posted")})
            action.actionIntent
        }.also{
            await("Text notification posted"){notices.activeNotifications.any{it.id==TEXT_NOTICE}}
        }
    }
    fun receiveNotice(intent:Intent){
        if(PlaybackService.playing){record("PRIORITY_DENIED");return}
        TimerNotifications.receiveAction(intent,{store()},{TimerScheduler.snapshot(context)},
            {notices.cancel(TEXT_NOTICE)},{id->service?.stopMatchingRun(id)},{controller.arm(it)},::record)
        record("NOTICE_ACTION_HANDLED")
    }
    fun successor(run:TimerRun):TimerRun{
        await("Restart armed"){store().use{it.activeRuns().any{r->r.id!=run.id&&r.state=="armed"}}}
        return store().use{it.activeRuns().single()}
    }
    fun textVisible()=notices.activeNotifications.any{it.id==TEXT_NOTICE}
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
        releaseStall()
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
            notices.cancel(SERVICE_NOTICE);notices.cancel(18320);notices.cancel(TEXT_NOTICE);noticeActions.forEach{it.cancel()}
        }
        val noticeDeadline=SystemClock.elapsedRealtime()+2000
        while(notices.activeNotifications.any{it.id==SERVICE_NOTICE||it.id==18320||it.id==TEXT_NOTICE}&&SystemClock.elapsedRealtime()<noticeDeadline)Thread.sleep(50)
        check(notices.activeNotifications.none{it.id==SERVICE_NOTICE||it.id==18320||it.id==TEXT_NOTICE}){"Test notification remained active"}
        val retirementDeadline=SystemClock.elapsedRealtime()+6000
        while(events.count{it.startsWith("Playback ACQUIRE ")}!=events.count{it.startsWith("Playback RELEASE ")}&&
            SystemClock.elapsedRealtime()<retirementDeadline)Thread.sleep(50)
        cleanupEvidence=ledger()+"; test notifications absent"
        check(dir.deleteRecursively()){"Failed to delete isolated service workspace"}
    }
}

internal fun runServiceTests(context:Context,canceled:AtomicBoolean,focusOptIn:Boolean):List<TestResult>{
    val results=mutableListOf<TestResult>()
    fun test(name:String,restricted:Boolean=false,focus:Boolean=false,loseRoute:Boolean=false,
        stallAt:String?=null,budget:Long=PREPARATION_TIMEOUT_MS,body:ServiceRig.()->String){
        results+=try{
            val rig=ServiceRig(context,canceled,restricted,focus,loseRoute,stallAt,budget)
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
    test("Notification controls: Android media Pause stops audio, Restart remains usable"){
        val first=create(wav,effects=5)
        start(first);awaitState(first,"playing")
        val restart=postText(first)
        mediaPause();awaitState(first,"stopped");waitDestroyed()
        check(textVisible()&&store().use{it.notice(first.id)?.state}=="posted")
        onMain{restart.send()}
        val next=successor(first)
        check(next.effects==first.effects&&next.uri==first.uri)
        check(store().use{it.notice(first.id)?.state}=="consumed")
        await("Text removed"){!textVisible()}
        awaitState(next,"playing")
        stopCurrent();awaitState(next,"stopped")
        "Actual Android MediaController pause; text card remained; real Restart PendingIntent armed and delivered a new audio run"
    }
    test("Notification controls: foreground Stop action stops audio only"){
        val first=create(wav,effects=5)
        start(first);awaitState(first,"playing")
        postText(first)
        val stop=oldNotificationAction()?:throw ServiceProbeSkipped("Playback Stop PendingIntent not visible")
        onMain{stop.send()}
        awaitState(first,"stopped");waitDestroyed()
        check(textVisible()&&store().use{it.notice(first.id)?.state}=="posted")
        "Real current foreground notification Stop PendingIntent stopped audio while preserving the text card"
    }
    test("Notification controls: Restart during playing stops only matching run"){
        val first=create(wav,effects=5)
        start(first);awaitState(first,"playing")
        val restart=postText(first)
        val pressed=SystemClock.elapsedRealtime()
        onMain{restart.send()}
        awaitState(first,"stopped")
        val next=successor(first)
        check(next.startElapsed>=pressed&&next.deadlineElapsed-next.startElapsed==TimeMath.millisCeil(first.durationNs))
        await("Text removed"){!textVisible()}
        awaitState(next,"playing")
        val handled=events.count{it=="NOTICE_ACTION_HANDLED"}
        onMain{restart.send()}
        await("Duplicate action delivered"){events.count{it=="NOTICE_ACTION_HANDLED"}>handled}
        check(state(next)=="playing"&&store().use{it.activeRuns()}.isEmpty())
        stopCurrent();awaitState(next,"stopped")
        "Real Restart PendingIntent stopped active audio; fresh countdown delivered; duplicate old action did not stop the successor"
    }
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
        await("Decoder worker retired"){events.any{it=="Playback RELEASE wavpack-worker"}}
        val count=events.count{it.startsWith("Playback BEGIN ")}
        send(command("ALARM").putExtra("run",r.id))
        await("Terminal run replay rejected"){events.any{it.startsWith("Playback ALARM_REJECTED run=${r.id} ")}}
        check(state(r)=="failed"&&events.count{it.startsWith("Playback BEGIN ")}==count)
        "Native decode failure persisted, worker joined, terminal run not restarted"
    }
    test("Playback recovery: obsolete service commands rejected"){
        val fired=create(wav)
        val playing=create(wv)
        store().use{db->
            check(db.fire(fired.id,fired.generation)!=null)
            check(db.fire(playing.id,playing.generation)!=null)
            db.updateRun(playing.id,"playing","Playing")
        }
        check(ProcessPlaybackRecovery().run{store()}==2)
        for(run in listOf(fired,playing)){
            send(command("ALARM").putExtra("run",run.id))
            await("Recovered run rejected"){
                events.contains("Playback ALARM_REJECTED run=${run.id} state=interrupted")
            }
            waitDestroyed()
            check(state(run)=="interrupted")
        }
        check(events.none{it.startsWith("Playback BEGIN ")||it.startsWith("Playback ACQUIRE ")})
        "Actual service rejected both stale requests after simulated startup recovery, without acquiring playback resources"
    }
    test("Playback recovery: ordinary resume reconciliation preserves live playback"){
        val recovery=ProcessPlaybackRecovery()
        check(recovery.run{store()}==0)
        val run=create(wav)
        start(run);awaitState(run,"playing")
        val pending=create(wv)
        store().use{check(it.fire(pending.id,pending.generation)!=null)}
        val activeService=checkNotNull(service)
        val prior=store().use{checkNotNull(it.getRun(run.id))}
        val pendingBefore=store().use{checkNotNull(it.getRun(pending.id))}
        // Same production countdown controller operation used by Activity.onResume.
        onMain{controller.restore()}
        check(recovery.run{error("Startup recovery ran twice in the same process")}==0)
        check(store().use{it.getRun(run.id)}==prior)
        check(store().use{it.getRun(pending.id)}==pendingBefore)
        check(service===activeService)
        check(events.none{it.startsWith("Playback END ")})
        stopCurrent();awaitState(run,"stopped")
        "Live silent service and pending fired handoff survived ordinary countdown restore; startup guard was not reopened"
    }
    test("Preparation: stalled MediaPlayer document opening",stallAt="document",budget=2000){
        val r=create(wav)
        val startedAt=SystemClock.elapsedRealtime()
        start(r)
        await("Injected document stall"){events.contains("PREPARATION_STALL document")}
        // The call must execute on main while the injected operation is blocked.
        val ping=SystemClock.elapsedRealtime()
        onMain{check(service!=null)}
        check(SystemClock.elapsedRealtime()-ping<1000){"Main looper unresponsive during stall"}
        awaitState(r,"failed");waitDestroyed()
        check(detail(r).contains("timed out",ignoreCase=true))
        check(SystemClock.elapsedRealtime()-startedAt<6000){"Timeout was not bounded"}
        check(events.none{it=="Playback STATE run=${r.id} Playing"})
        releaseStall()
        await("Canceled preparation retired"){events.contains("Playback RELEASE preparation-slot")}
        check(state(r)=="failed")
        "Injected non-cooperative opening stall; main responsive, failed before worker returned, late worker retired"
    }
    test("Preparation: stalled WavPack decoder initialization",stallAt="decoder",budget=2000){
        val r=create(wv)
        start(r);await("Injected decoder stall"){events.contains("PREPARATION_STALL decoder")}
        awaitState(r,"failed");waitDestroyed()
        check(detail(r).contains("timed out",ignoreCase=true))
        check(events.contains("Playback PREPARATION_CLEANUP_PENDING wavpack-worker"))
        check(events.none{it=="Playback STATE run=${r.id} Playing"})
        releaseStall()
        await("WavPack preparation retired"){events.contains("Playback RELEASE wavpack-worker")}
        check(state(r)=="failed")
        "Real descriptor opened; simulated non-cooperative decoder entry; timeout withheld PCM and tracked worker until cleanup"
    }
    test("Preparation: explicit STOP while opening",stallAt="document",budget=8000){
        val r=create(wav)
        start(r);await("Injected opening stall"){events.contains("PREPARATION_STALL document")}
        stopCurrent();awaitState(r,"stopped");waitDestroyed()
        releaseStall()
        await("Stopped preparation retired"){events.contains("Playback RELEASE preparation-slot")}
        check(events.none{it=="Playback STATE run=${r.id} Playing"})
        "Stopped before readiness; canceled worker retired without subsequent playback"
    }
    test("Preparation: competing timer waits for canceled predecessor",stallAt="document",budget=8000){
        val first=create(wav,name="Stalled first run")
        start(first);await("Injected opening stall"){events.contains("PREPARATION_STALL document")}
        val second=create(wav,name="Replacement run")
        start(second);awaitState(first,"interrupted")
        await("Replacement admitted"){events.any{it.startsWith("Playback BEGIN run=${second.id} ")}}
        check(events.count{it=="Playback ACQUIRE preparation-slot"}==1)
        releaseStall()
        awaitState(second,"playing")
        val released=events.indexOf("Playback RELEASE preparation-slot")
        val acquired=events.lastIndexOf("Playback ACQUIRE preparation-slot")
        check(released in 0 until acquired){"Overlapping preparation ownership"}
        check(events.none{it=="Playback STATE run=${first.id} Playing"})
        stopCurrent();awaitState(second,"stopped")
        "Replacement waited for old worker retirement, then prepared normally; obsolete run never played"
    }
    test("Preparation: repeated deadlines do not accumulate workers",stallAt="document",budget=2000){
        val first=create(wav)
        start(first);await("Injected opening stall"){events.contains("PREPARATION_STALL document")}
        awaitState(first,"failed");waitDestroyed()
        val second=create(wav)
        start(second);awaitState(second,"failed");waitDestroyed()
        check(detail(second).contains("timed out",ignoreCase=true))
        check(events.count{it=="Playback ACQUIRE preparation-slot"}==1){"Second worker started while prior worker remained stalled"}
        releaseStall()
        await("Retired sole worker"){events.contains("Playback RELEASE preparation-slot")}
        val third=create(wav)
        start(third);awaitState(third,"playing")
        stopCurrent();awaitState(third,"stopped")
        check(events.count{it=="Playback ACQUIRE preparation-slot"}==2)
        "Two failed sessions, only one outstanding worker; later session recovered once the slot retired"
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
    results.addAll(runPreparationLaneTests(context,canceled))
    return results
}

private fun waitPreparationTest(canceled:AtomicBoolean,label:String,timeout:Long=7000,condition:()->Boolean){
    val until=SystemClock.elapsedRealtime()+timeout
    while(!condition()){
        if(canceled.get())throw ServiceProbeSkipped("Self-test dialog closed")
        check(SystemClock.elapsedRealtime()<until){"$label timed out"}
        Thread.sleep(50)
    }
}
private fun holdPreparation(gate:CountDownLatch){
    val until=SystemClock.elapsedRealtime()+20000
    while(gate.count!=0L&&SystemClock.elapsedRealtime()<until){
        try{gate.await(100,TimeUnit.MILLISECONDS)}catch(_:InterruptedException){}
    }
}
private fun runPreparationLaneTests(context:Context,canceled:AtomicBoolean):List<TestResult>{
    val results=mutableListOf<TestResult>()
    fun test(name:String,body:()->String){
        results+=try{passed(name,body())}
        catch(ex:ServiceProbeSkipped){notTested(name,ex.message?:"Unavailable")}
        catch(ex:Exception){failed(name,ex)}
        catch(ex:LinkageError){failed(name,ex)}
        catch(ex:AssertionError){failed(name,ex)}
    }
    test("Rust preparation deadline and late-result policy"){
        val p=AudioPolicyNative
        val deadline=p.preparationDeadline(1000,15000)
        check(deadline==16000L)
        check(p.preparationState(15999,deadline,false,false)==0)
        check(p.preparationState(15999,deadline,false,true)==1)
        check(p.preparationState(16000,deadline,false,true)==2)
        check(p.preparationState(17000,deadline,true,true)==3)
        check(p.preparationDeadline(Long.MAX_VALUE,1)==-1L)
        "Installed JNI: deadline equality rejects readiness; cancellation and overflow fail closed"
    }
    test("Preparation lane: real MediaPlayer result returned after deadline"){
        val dir=File(context.cacheDir,"tf_prep_late_${UUID.randomUUID()}")
        check(dir.mkdir())
        val file=File(dir,"silent.wav")
        val lane=PreparationLane()
        val gate=CountDownLatch(1)
        val prepared=AtomicBoolean(false)
        val deliveries=AtomicInteger(0)
        val disposed=AtomicInteger(0)
        val failure=AtomicReference<Throwable>()
        var task:PreparationTask<android.media.MediaPlayer>?=null
        try{
            file.writeBytes(silentWav())
            onMain{
                task=checkNotNull(lane.start(PreparationControl(2000),{control->
                    val p=MediaPreparation.preparePlayer(context,Uri.fromFile(file),control)
                    prepared.set(true)
                    holdPreparation(gate)
                    p
                },{p->p.release();disposed.incrementAndGet()},
                {result->
                    deliveries.incrementAndGet()
                    failure.set(result.failure)
                    result.value?.release()
                }))
            }
            waitPreparationTest(canceled,"Actual player prepared"){prepared.get()}
            waitPreparationTest(canceled,"Timeout notification"){deliveries.get()==1}
            check(failure.get()?.message?.contains("timed out")==true)
            check(onMain{lane.busy()})
            gate.countDown()
            waitPreparationTest(canceled,"Late resource disposal"){disposed.get()==1&&!onMain{lane.busy()}}
            check(deliveries.get()==1)
            "Real prepared player returned after expiry; exactly one failure delivered and late resource released without adoption"
        }finally{
            gate.countDown()
            onMain{task?.cancel()}
            waitPreparationTest(AtomicBoolean(false),"Preparation cleanup"){!onMain{lane.busy()}}
            check(dir.deleteRecursively())
        }
    }
    test("Audio selection: stalled validation preserves previous file and recovers"){
        val dir=File(context.cacheDir,"tf_prep_selection_${UUID.randomUUID()}")
        check(dir.mkdir())
        val replacement=File(dir,"replacement.wav")
        val lane=PreparationLane()
        val validator=SelectionValidation(lane)
        val old=SelectedAudio("content://previous/selection","previous.wv")
        val selection=AtomicReference(old)
        val gate=CountDownLatch(1)
        val entered=AtomicBoolean(false)
        val responses=AtomicInteger(0)
        val failure=AtomicReference<Throwable>()
        fun receive(result:PreparationOutcome<SelectedAudio>){
            result.value?.let{selection.set(it)}
            failure.set(result.failure)
            responses.incrementAndGet()
        }
        try{
            replacement.writeBytes(silentWav())
            val uri=Uri.fromFile(replacement)
            onMain{check(validator.start(context,uri,2000,{stage->
                if(stage=="decoder"){entered.set(true);holdPreparation(gate)}
            },::receive))}
            waitPreparationTest(canceled,"Validation decoder entry"){entered.get()}
            waitPreparationTest(canceled,"Validation timeout"){responses.get()==1}
            check(failure.get()?.message?.contains("timed out")==true&&selection.get()==old)
            check(!onMain{validator.start(context,uri,deliver=::receive)}){"Unretired validation accepted another worker"}
            gate.countDown()
            waitPreparationTest(canceled,"Validation retirement"){!onMain{lane.busy()}}
            check(selection.get()==old&&responses.get()==1)
            onMain{check(validator.start(context,uri,deliver=::receive))}
            waitPreparationTest(canceled,"Replacement validation"){responses.get()==2}
            check(failure.get()==null&&selection.get()==SelectedAudio(uri.toString(),replacement.name))
            "Same editor validation controller; timed-out replacement did not change selection, admission stayed bounded, subsequent real validation succeeded"
        }finally{
            gate.countDown()
            onMain{validator.cancel()}
            waitPreparationTest(AtomicBoolean(false),"Selection cleanup"){!onMain{lane.busy()}}
            check(dir.deleteRecursively())
        }
    }
    return results
}
