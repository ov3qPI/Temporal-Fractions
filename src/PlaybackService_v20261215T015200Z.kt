package cc0.temporalfractions.a0he7vjet48
import android.app.*
import android.content.*
import android.graphics.drawable.Icon
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.*
import java.io.IOException
import java.util.Locale
import java.util.UUID

// One implementation, separate instance environments. Only the ordinary service
// publishes the Home-screen state. All ownership changes occur on the main looper.
open class PlaybackService:Service() {
companion object {
    const val SOURCE_ID="PlaybackService_v20261215T015200Z"
    const val CHANNEL="temporal_playback"
    @Volatile var playing=false
        private set
    @Volatile var nowPlaying=""
        private set
    private var owner:PlaybackService?=null
    internal fun stopRun(id:Long){owner?.let{if(!it.isolated)it.stopMatchingRun(id)}}
    private val retiring=mutableListOf<WavPackStreamer>()
    private val reaper=Handler(Looper.getMainLooper())
    private fun retirePreparation(w:WavPackStreamer,log:(String)->Unit,reportRelease:Boolean){
        retiring.add(w)
        val task=object:Runnable{
            override fun run(){
                if(w.workerAlive()){reaper.postDelayed(this,50);return}
                retiring.remove(w)
                if(reportRelease){
                    if(w.cleanupSucceeded())log("Playback RELEASE wavpack-worker")
                    else log("Playback CLEANUP_FAILED wavpack-worker")
                }
            }
        }
        reaper.post(task)
    }
}
internal open val isolated=false
internal open val notificationId=8317
internal open val failureNotificationId=8320
internal open val notificationChannel=CHANNEL
internal open val requestFocus=true
internal open fun openStore()=TimerStore(this)
internal open fun restricted()=OutputRouteGuard.enabled(this)
internal open fun routeEligible(obj:Any)=OutputRouteGuard.routed(obj)
internal open fun event(message:String)=AudioDiagnostics.event(this,message)
internal open fun onReleased() {}
internal open val preparationBudget=PREPARATION_TIMEOUT_MS
internal open fun preparationStage(stage:String) {}
internal open fun preparationLogger(): (String)->Unit {
    val context=applicationContext
    return { message->AudioDiagnostics.event(context,message) }
}
private val main=Handler(Looper.getMainLooper())
private val instance=UUID.randomUUID()
private var active=false
private var player:MediaPlayer?=null
private var wavpack:WavPackStreamer?=null
private var session:MediaSession?=null
private var audio:AudioManager?=null
private var focus:AudioFocusRequest?=null
private var focusGranted=false
private var currentRun=-1L
private var currentName=""
private var generation=0L
private var checked=false
private var seeking=false
private var routeDeadline=0L
private var checkCount=0
private var restrict=false
private var deviceCallback:AudioDeviceCallback?=null
private var checkTask:Runnable?=null
private var stopAction:PendingIntent?=null
private var routeObject:AudioRouting?=null
private var routeListener:AudioRouting.OnRoutingChangedListener?=null
private var foreground=false
private var preparation:PreparationControl?=null
private var preparationTask:PreparationTask<MediaPlayer>?=null
private var preparationWake:PowerManager.WakeLock?=null
private fun key()="$instance:$generation"
private fun stopMatches(raw:String?):Boolean{
    val value=raw?:return false
    val split=value.lastIndexOf(':')
    if(split<=0)return false
    val otherGeneration=value.substring(split+1).toLongOrNull()?:return false
    val other=try{UUID.fromString(value.substring(0,split))}catch(_:IllegalArgumentException){return false}
    return AudioPolicyNative.sameSession(instance.mostSignificantBits,instance.leastSignificantBits,
        other.mostSignificantBits,other.leastSignificantBits,generation,otherGeneration,active)
}
private fun audit(message:String)=event("Playback $message")
private fun current(token:Long)=AudioPolicyNative.current(generation,token,active)
private fun publish(on:Boolean,name:String=""){
    active=on
    if(!isolated){playing=on;nowPlaying=name}
}
private fun watchRoute(obj:AudioRouting,token:Long){
    if(!restrict)return
    val listener=AudioRouting.OnRoutingChangedListener {main.post {if(current(token))verifyRoute()}}
    obj.addOnRoutingChangedListener(listener,main)
    routeObject=obj;routeListener=listener
    audit("ACQUIRE route-listener")
}
override fun onCreate(){
    super.onCreate()
    (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
        NotificationChannel(notificationChannel,if(isolated)"Playback self-tests" else "Timer audio",NotificationManager.IMPORTANCE_LOW))
}
private fun createSession(token:Long){
    val s=MediaSession(this,if(isolated)"TemporalFractionsSelfTest" else "TemporalFractions")
    session=s
    audit("ACQUIRE media-session")
    s.setCallback(object:MediaSession.Callback(){
        override fun onStop(){sessionAction(token,"Stopped")}
        override fun onPause(){sessionAction(token,"Stopped")}
        override fun onSeekTo(pos:Long){sessionAction(token,"Stopped by seek")}
        override fun onSkipToNext(){sessionAction(token,"Stopped by skip")}
        override fun onSkipToPrevious(){sessionAction(token,"Stopped by skip")}
        override fun onPlay(){}
    },main)
    s.setActive(true)
}
internal fun stopMatchingRun(id:Long){if(active&&currentRun==id)finish("Stopped")}
internal fun sessionAction(token:Long,reason:String){
    if(current(token))finish(reason) else audit("STALE media-session generation=$token")
}
internal fun backendFinished(token:Long,outcome:String){
    if(current(token))finish(outcome) else audit("STALE backend generation=$token")
}
private fun focusChanged(token:Long,change:Int){
    if(AudioPolicyNative.focusInterrupt(change))main.post{
        if(current(token)){audit("FOCUS_LOSS change=$change");finish("Audio focus lost")}
        else audit("STALE audio-focus generation=$token")
    }
}
private fun notification(text:String):Notification{
    val token=key()
    val pi=stopAction?:PendingIntent.getService(this,0,
        Intent(this,javaClass).setAction("STOP").setData(Uri.parse("temporalstop://session/$token")).putExtra("token",token),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE).also{stopAction=it;audit("ACQUIRE stop-action")}
    val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    return Notification.Builder(this,notificationChannel).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
        .setColor(android.graphics.Color.RED).setContentTitle(if(isolated)"Temporal Fractions self-test" else "Temporal Fractions")
        .setContentText(text).setOngoing(true).setContentIntent(open)
        .addAction(Notification.Action.Builder(Icon.createWithResource(this,android.R.drawable.ic_media_pause),"Stop",pi).build())
        .setStyle(Notification.MediaStyle().setMediaSession(checkNotNull(session).sessionToken).setShowActionsInCompactView(0)).build()
}
private fun status(text:String){
    if(currentRun>0)openStore().use{it.updateRun(currentRun,if(text=="Playing")"playing" else "blocked",text)}
    audit("STATE run=$currentRun $text")
}
private fun playbackState(on:Boolean){
    session?.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_STOP or PlaybackState.ACTION_PAUSE)
        .setState(if(on)PlaybackState.STATE_PLAYING else PlaybackState.STATE_STOPPED,PlaybackState.PLAYBACK_POSITION_UNKNOWN,if(on)1f else 0f).build())
}
override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
    val action=intent?.action?:"STOP"
    if(action=="STOP"){
        if(intent==null||!intent.hasExtra("token")||
            stopMatches(intent.getStringExtra("token")))finish("Stopped")
        else{audit("STALE stop-action");if(!active)stopSelf()}
        return START_NOT_STICKY
    }
    if(action!="ALARM"&&action!="PREVIEW"){if(!active)stopSelf();return START_NOT_STICKY}
    if(action=="PREVIEW"&&!AudioPolicyNative.previewAllowed(active,currentRun)){
        audit("PREVIEW_REJECTED run=$currentRun");return START_NOT_STICKY
    }
    val runId=intent?.getLongExtra("run",-1L)?:-1L
    val r=if(action=="ALARM")openStore().use{it.getRun(runId)} else null
    if(action=="ALARM"&&(r==null||r.state!="fired"||r.effects and TimerEffectsNative.AUDIO==0||(active&&currentRun==runId))){
        audit("ALARM_REJECTED run=$runId state=${r?.state}")
        if(!active)stopSelf()
        return START_NOT_STICKY
    }
    val source=if(action=="PREVIEW")intent?.getStringExtra("uri")?:"" else r?.uri?:""
    val sourceName=if(action=="PREVIEW")intent?.getStringExtra("file")?:"Preview" else r?.file?:""
    val display=if(action=="PREVIEW")intent?.getStringExtra("name")?:"Audio test" else r?.name?:"Timer"
    if(source.isEmpty()){
        if(r!=null)openStore().use{it.updateRun(runId,"blocked","No audio file selected")}
        event("$action $display: No audio file selected")
        if(!active)stopSelf()
        return START_NOT_STICKY
    }
    val previous=owner
    if(!AudioPolicyNative.mayTakePlayback(isolated,previous!=null,previous?.isolated==true)){
        if(r!=null)openStore().use{it.updateRun(runId,"interrupted","Production playback has priority")}
        audit("PRIORITY_DENIED")
        if(!active)stopSelf()
        return START_NOT_STICKY
    }
    val preemptedClean=if(previous!=null&&previous!==this)previous.release("Interrupted by higher-priority playback",true) else true
    val clean=release("Interrupted by another timer",false)
    if(!preemptedClean||!clean){
        if(r!=null)openStore().use{it.updateRun(runId,"failed","Prior playback cleanup incomplete; replacement withheld")}
        audit("REPLACEMENT_WITHHELD")
        stopForeground(STOP_FOREGROUND_REMOVE);foreground=false;stopSelf()
        return START_NOT_STICKY
    }
    owner=this
    currentRun=if(action=="ALARM")runId else -1L
    currentName=display
    restrict=restricted()
    checked=false;seeking=false;checkCount=0
    val token=++generation
    val control=PreparationControl(preparationBudget)
    preparation=control
    publish(true,display)
    audit("BEGIN run=$currentRun generation=$token key=${key()} restricted=$restrict")
    event("$action started, name=$display, file=$sourceName, restricted=$restrict; ${AudioDiagnostics.routes(this).replace("\n"," | ")}")
    try{
        createSession(token)
        startForeground(notificationId,notification("Preparing $display"))
        foreground=true
        audit("ACQUIRE foreground")
        val power=getSystemService(Context.POWER_SERVICE) as PowerManager
        val wake=power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TemporalFractions:Preparation")
        // A timed wake lock lets the elapsed-realtime watchdog run with the screen off.
        wake.acquire(preparationBudget+1000L)
        preparationWake=wake
        audit("ACQUIRE preparation-wake")
        playbackState(false)
        val problem=OutputRouteGuard.prereq(this,restrict)
        if(problem!=null){finish("Audio blocked: $problem");return START_NOT_STICKY}
        audio=getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val attrs=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        if(requestFocus){
            val req=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener({change->focusChanged(token,change)},main).build()
            focus=req
            val result=audio?.requestAudioFocus(req)
            event("Audio focus request returned $result")
            if(result!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED)throw IOException("Audio focus unavailable: result $result")
            focusGranted=true
            audit("ACQUIRE audio-focus")
        }else audit("FOCUS_NOT_REQUESTED")
        beginPreparation(token,source,sourceName,attrs,control)
        watchPreparation(token,control)
    }catch(ex:Exception){finish("Playback error: ${ex.message}")}
    catch(ex:LinkageError){finish("Native decoder unavailable: ${ex.message}")}
    return START_NOT_STICKY
}
// Wait for a canceled predecessor to retire without blocking the service
// looper or queueing more workers. The new session has its own deadline.
private fun beginPreparation(token:Long,source:String,sourceName:String,attrs:AudioAttributes,control:PreparationControl){
    if(!current(token)||preparation!==control)return
    if(control.state()!=0){finish("Playback error: media preparation timed out");return}
    if(MediaPreparation.playback.busy()||retiring.isNotEmpty()){
        main.postDelayed({beginPreparation(token,source,sourceName,attrs,control)},50)
        return
    }
    try{
        val log=preparationLogger()
        if(sourceName.lowercase(Locale.ROOT).endsWith(".wv")){
            val w=WavPackStreamer(applicationContext,source,restrict,{track->main.post{
                if(current(token)&&preparation===control){
                    try{
                        val streamer=checkNotNull(wavpack)
                        if(!streamer.acceptPreparation()){
                            finish("Playback error: media preparation timed out")
                        }else{
                            preparation=null
                            watchRoute(track,token);startChecks(token);started();releasePreparationWake()
                        }
                    }catch(ex:Exception){finish("Playback error: ${ex.message}")}
                }
            }},{outcome->main.post{backendFinished(token,outcome)}},log,control,true,::preparationStage)
            wavpack=w
            audit("ACQUIRE wavpack-worker")
            w.start()
        }else{
            val context=applicationContext
            val restricted=restrict
            val stage=::preparationStage
            preparationTask=checkNotNull(MediaPreparation.playback.start(control,
                {guard->MediaPreparation.preparePlayer(context,Uri.parse(source),guard,{p->
                    p.setAudioAttributes(attrs)
                    p.setWakeMode(context,PowerManager.PARTIAL_WAKE_LOCK)
                    p.setVolume(if(restricted)0f else 1f,if(restricted)0f else 1f)
                },stage)},
                {p->p.release()},
                {result->
                    val p=result.value
                    if(!current(token)||preparation!==control){
                        p?.release()
                    }else if(p!=null){
                        preparationTask=null
                        // Lane delivery is serialized with stop/replacement on main.
                        // Assign ownership before any fallible post-prepare operation.
                        player=p
                        audit("ACQUIRE media-player")
                        if(control.state(true)!=1){
                            finish("Playback error: media preparation timed out")
                        }else{
                            preparation=null
                            try{
                                p.isLooping=restricted
                                if(restricted)audit("MUTED")
                                p.setOnCompletionListener{backendFinished(token,"Completed")}
                                p.setOnErrorListener{_,what,extra->backendFinished(token,"Media error $what/$extra");true}
                                if(restricted)OutputRouteGuard.preferred(this)?.let{p.setPreferredDevice(it)}
                                p.start()
                                event("MediaPlayer start called, isPlaying=${p.isPlaying}, restricted=$restrict; ${OutputRouteGuard.routeDetails(p)}")
                                main.postDelayed({if(current(token)&&player===p)event("MediaPlayer after 800ms: isPlaying=${p.isPlaying}; ${OutputRouteGuard.routeDetails(p)}")},800)
                                watchRoute(p,token);startChecks(token);started();releasePreparationWake()
                            }catch(ex:Exception){finish("Playback error: ${ex.message}")}
                        }
                    }else{
                        preparationTask=null
                        finish("Playback error: ${result.failure?.message?:"Media preparation failed"}")
                    }
                },
                {clean->log(if(clean)"Playback RELEASE preparation-slot" else "Playback CLEANUP_FAILED preparation-slot")}))
            audit("ACQUIRE preparation-slot")
        }
    }catch(ex:Exception){finish("Playback error: ${ex.message}")}
    catch(ex:LinkageError){finish("Native decoder unavailable: ${ex.message}")}
}
private fun releasePreparationWake(){
    val wake=preparationWake?:return
    if(wake.isHeld)wake.release()
    preparationWake=null
    audit("RELEASE preparation-wake")
}
private fun watchPreparation(token:Long,control:PreparationControl){
    if(!current(token)||preparation!==control)return
    if(control.state()!=0){
        audit("PREPARATION_TIMEOUT")
        finish("Playback error: media preparation timed out")
    }else main.postDelayed({watchPreparation(token,control)},50)
}
private fun started(){
    if(!restrict){
        val route=player?.let{OutputRouteGuard.routeDetails(it)}?:wavpack?.track?.let{OutputRouteGuard.routeDetails(it)}?:"No audio object"
        event("Unrestricted playback started; route=$route")
        markPlaying()
    }
}
private fun markPlaying(){
    status("Playing");playbackState(true)
    (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(notificationId,notification("Playing $currentName"))
}
private fun startChecks(token:Long){
    if(!restrict)return
    routeDeadline=SystemClock.elapsedRealtime()+9000L
    val callback=object:AudioDeviceCallback(){
        override fun onAudioDevicesAdded(added:Array<AudioDeviceInfo>){main.post{if(current(token))verifyRoute()}}
        override fun onAudioDevicesRemoved(removed:Array<AudioDeviceInfo>){main.post{if(current(token))verifyRoute()}}
    }
    audio?.registerAudioDeviceCallback(callback,main)
    deviceCallback=callback;audit("ACQUIRE device-callback")
    val task=object:Runnable{
        override fun run(){if(!current(token)||!restrict)return;verifyRoute();if(current(token))main.postDelayed(this,150)}
    }
    checkTask=task;audit("ACQUIRE route-check");main.postDelayed(task,60)
}
private fun authorizeOutput(obj:Any){
    if(!routeEligible(obj)){finish("Audio blocked: route lost before authorization");return}
    player?.let{it.isLooping=false;it.setVolume(1f,1f)}
    wavpack?.track?.setVolume(1f);wavpack?.authorize()
    checked=true;seeking=false
    audit("AUTHORIZED")
    event("Eligible output confirmed; ${OutputRouteGuard.routeDetails(obj)}")
    markPlaying()
}
private fun verifyRoute(){
    if(!active||!restrict)return
    val obj:Any=player?:wavpack?.track?:return
    try{
        when(AudioPolicyNative.routeStep(checked,seeking,routeEligible(obj),SystemClock.elapsedRealtime()>=routeDeadline)){
            0->{checkCount++;if(checkCount==1||checkCount%10==0)event("Waiting for eligible audio route or seek; attempt $checkCount; ${OutputRouteGuard.routeDetails(obj)}")}
            1->{
                val p=player
                if(p==null){authorizeOutput(obj);return}
                val token=generation
                seeking=true
                p.setOnSeekCompleteListener{finishedPlayer->
                    if(current(token)&&player===finishedPlayer&&seeking)try{
                        finishedPlayer.setOnSeekCompleteListener(null)
                        audit("SEEK_COMPLETE")
                        if(SystemClock.elapsedRealtime()>=routeDeadline)finish("Audio blocked: seek authorization timed out")
                        else authorizeOutput(finishedPlayer)
                    }catch(ex:Exception){finish("Playback error: ${ex.message}")}
                }
                audit("SEEK_REQUEST")
                p.seekTo(0)
            }
            2->{
                try{player?.setVolume(0f,0f)}catch(_:Exception){}
                try{wavpack?.track?.setVolume(0f)}catch(_:Exception){}
                finish("Audio blocked: eligible output lost or authorization timed out; ${OutputRouteGuard.routeDetails(obj)}")
            }
        }
    }catch(ex:Exception){finish("Playback error: ${ex.message}")}
}
private fun release(reason:String,terminate:Boolean):Boolean{
    val prior=currentRun;val previousName=currentName;val wasActive=active
    val oldKey=key()
    currentRun=-1;generation++;publish(false)
    if(owner===this)owner=null
    main.removeCallbacksAndMessages(null)
    val pending=preparation
    preparation=null
    preparationTask?.cancel()
    preparationTask=null
    var clean=true
    fun cleanup(label:String,body:()->Unit){
        try{body();audit("RELEASE $label")}catch(ex:Exception){clean=false;audit("CLEANUP_FAILED $label: ${ex.message}")}
    }
    if(preparationWake!=null)try{releasePreparationWake()}catch(ex:Exception){clean=false;audit("CLEANUP_FAILED preparation-wake: ${ex.message}")}
    if(checkTask!=null){checkTask=null;audit("RELEASE route-check")}
    deviceCallback?.let{cb->cleanup("device-callback"){audio?.unregisterAudioDeviceCallback(cb)}}
    deviceCallback=null
    val obj=routeObject;val listener=routeListener
    if(obj!=null&&listener!=null){
        // The WavPack worker can already have released its AudioTrack on natural EOF.
        // The listener is freed by track release in that case.
        try{obj.removeOnRoutingChangedListener(listener);audit("RELEASE route-listener")}
        catch(ex:Exception){if(obj is AudioTrack&&wavpack?.track==null)audit("RELEASE route-listener (track released)") else {clean=false;audit("CLEANUP_FAILED route-listener: ${ex.message}")}}
    }
    routeObject=null;routeListener=null
    val w=wavpack;wavpack=null
    if(w!=null){
        if(pending!=null&&!w.preparationAccepted()){
            w.stop()
            if(w.cleanupSucceeded())audit("RELEASE wavpack-worker")
            else if(w.workerAlive()){
                audit("PREPARATION_CLEANUP_PENDING wavpack-worker")
                retirePreparation(w,preparationLogger(),true)
            }else{clean=false;audit("CLEANUP_FAILED wavpack-worker")}
        }else if(w.stopAndAwait(1000)){audit("RELEASE wavpack-worker")}
        else{
            clean=false
            if(w.workerAlive())retirePreparation(w,preparationLogger(),false)
            audit("CLEANUP_FAILED wavpack-worker")
        }
    }
    val p=player;player=null
    if(p!=null)cleanup("media-player"){
        try{
            try{p.setVolume(0f,0f)}catch(_:Exception){}
            p.setOnPreparedListener(null);p.setOnCompletionListener(null);p.setOnErrorListener(null);p.setOnSeekCompleteListener(null)
            try{p.stop()}catch(_:Exception){}
        }finally{p.release()}
    }
    val req=focus;focus=null
    if(req!=null){
        if(focusGranted)cleanup("audio-focus"){check(audio?.abandonAudioFocusRequest(req)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED){"Focus abandon failed"}}
        else try{audio?.abandonAudioFocusRequest(req)}catch(_:Exception){}
    }
    focusGranted=false;audio=null
    stopAction?.let{pi->cleanup("stop-action"){pi.cancel()}};stopAction=null
    session?.let{s->cleanup("media-session"){try{playbackState(false);s.setCallback(null);s.setActive(false)}finally{s.release()}}}
    session=null
    if(foreground){cleanup("foreground"){stopForeground(STOP_FOREGROUND_REMOVE)};foreground=false}
    val blocked=reason.startsWith("Audio blocked")
    val failed=reason.startsWith("Playback error")||reason.startsWith("Media error")||reason.startsWith("Native decoder")||reason.startsWith("Native WavPack error")||!clean
    val state=if(!clean)"failed" else when(AudioPolicyNative.terminalState(reason=="Completed",reason=="Stopped",blocked,failed)){
        0->"completed";1->"stopped";2->"blocked";3->"failed";else->"interrupted"
    }
    if(prior>0)openStore().use{it.updateRun(prior,state,if(clean)reason else "$reason; resource cleanup incomplete")}
    if(wasActive){audit("END run=$prior key=$oldKey state=$state clean=$clean reason=$reason");onReleased()}
    if(terminate){
        stopSelf()
        if(prior>0&&(blocked||failed)&&!isolated){
            val heading=if(blocked)"Timer audio blocked" else "Timer audio failed"
            val notice=Notification.Builder(this,notificationChannel).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setColor(android.graphics.Color.RED).setContentTitle(heading).setContentText("$previousName · $reason").setAutoCancel(true).build()
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(failureNotificationId,notice)
        }
    }
    return clean
}
private fun finish(reason:String){release(reason,true)}
override fun onDestroy(){release("Service destroyed",false);super.onDestroy()}
override fun onBind(i:Intent?):IBinder?=null
}
