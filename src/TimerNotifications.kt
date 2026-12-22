package cc0.temporalfractions.a0he7vjet48
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.media.AudioAttributes
import android.util.Log
internal object TimerNotifications {
    private const val CHANNEL="timer_text_v1"
    private const val PREFIX="timer-text:"
    private const val ID=1
    private const val EXTRA_RUN="tf_notice_run"
    private const val EXTRA_GENERATION="tf_notice_generation"
    const val RESTART="cc0.temporalfractions.a0he7vjet48.RESTART_NOTICE"
    const val DISMISS="cc0.temporalfractions.a0he7vjet48.DISMISS_NOTICE"
    private fun manager(c:Context)=checkNotNull(c.getSystemService(NotificationManager::class.java))
    private fun tag(n:TimerNotice)=PREFIX+n.series
    private fun action(c:Context,n:TimerNotice,action:String,receiver:Class<out BroadcastReceiver>,prefix:String)=PendingIntent.getBroadcast(c,0,
        Intent(c,receiver).setAction(action).setData(Uri.parse("$prefix/${n.series}/${n.runId}/${n.generation}/$action"))
            .putExtra("series",n.series).putExtra("run",n.runId).putExtra("generation",n.generation),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    fun available(c:Context,channelId:String=CHANNEL,label:String="Timer notifications"):Boolean{
        val nm=manager(c)
        nm.createNotificationChannel(NotificationChannel(channelId,label,NotificationManager.IMPORTANCE_LOW).apply{
            setSound(null,null);enableVibration(false);enableLights(false)
        })
        val channel=nm.getNotificationChannel(channelId)?:return false
        return nm.areNotificationsEnabled()&&channel.importance!=NotificationManager.IMPORTANCE_NONE&&channel.sound==null&&!channel.shouldVibrate()
    }
    fun build(c:Context,n:TimerNotice,r:TimerRun,channelId:String=CHANNEL,
        receiver:Class<out BroadcastReceiver> = TimerNoticeReceiver::class.java,prefix:String="fractionnotice://action"):Notification{
        val metadata=Bundle().apply{putLong(EXTRA_RUN,r.id);putLong(EXTRA_GENERATION,r.generation)}
        val builder=Notification.Builder(c,channelId).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setColor(Color.RED).setContentTitle(r.name).setShowWhen(false).setAutoCancel(false).setOngoing(false)
            .setOnlyAlertOnce(true).setExtras(metadata).setDeleteIntent(action(c,n,DISMISS,receiver,prefix))
        if(r.effects and TimerEffectsNative.REPEAT==0){
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(c,android.R.drawable.ic_media_play),"Restart",action(c,n,RESTART,receiver,prefix)).build())
        }
        return builder.build()
    }
    private fun post(c:Context,n:TimerNotice,r:TimerRun){
        if(!available(c)){AudioDiagnostics.event(c,"Timer ${r.id}: textual notification withheld; enable silent Timer notifications in Android settings");return}
        manager(c).notify(tag(n),ID,build(c,n,r))
        TimerStore(c).use{it.markNotice(n,"posted")}
    }
    fun deliver(c:Context,r:TimerRun){
        val n=TimerStore(c).use{it.notice(if(r.seriesId==0L)r.id else r.seriesId)}?:return
        if(n.runId==r.id&&n.generation==r.generation&&n.state=="pending")post(c,n,r)
    }
    fun restore(c:Context,fromBoot:Boolean){
        try{
            val nm=manager(c)
            val active=nm.activeNotifications.filter{it.id==ID&&it.tag?.startsWith(PREFIX)==true}
            val notices=TimerStore(c).use{it.notices()}
            for (entry in active){
                val n=notices.firstOrNull{tag(it)==entry.tag&&entry.notification.extras.getLong(EXTRA_RUN)==it.runId&&entry.notification.extras.getLong(EXTRA_GENERATION)==it.generation}
                if(n==null)nm.cancel(entry.tag,ID)
                else if(n.state=="pending")TimerStore(c).use{it.markNotice(n,"posted")}
            }
            for(n in notices){
                val present=active.any{it.tag==tag(n)&&it.notification.extras.getLong(EXTRA_RUN)==n.runId&&it.notification.extras.getLong(EXTRA_GENERATION)==n.generation}
                if(!present&&(n.state=="pending"||fromBoot)){
                    val r=TimerStore(c).use{it.getRun(n.runId)}?:continue
                    post(c,n,r)
                }
            }
        }catch(ex:Exception){AudioDiagnostics.event(c,"Notification recovery failed: ${ex.message}")}
    }
    fun receive(c:Context,i:Intent)=receiveAction(i,{TimerStore(c)},{TimerScheduler.snapshot(c)},
        {n->manager(c).cancel(tag(n),ID)},{id->PlaybackService.stopRun(id)},{TimerScheduler.arm(c,it)},
        {AudioDiagnostics.event(c,it)})
    fun receiveAction(i:Intent,openStore:()->TimerStore,clock:()->TimerSnapshot,
        cancel:(TimerNotice)->Unit,stop:(Long)->Unit,arm:(TimerRun)->Unit,log:(String)->Unit){
        if(i.action!=RESTART&&i.action!=DISMISS)return
        val series=i.getLongExtra("series",-1)
        val n=openStore().use{it.notice(series)}?:return
        if(n.runId!=i.getLongExtra("run",-1)||n.generation!=i.getLongExtra("generation",-1)||n.state !in setOf("pending","posted"))return
        if(i.action==DISMISS){openStore().use{it.markNotice(n,"dismissed")};return}
        val next=openStore().use{it.restart(n,clock())}?:return
        log("Timer ${n.runId}: restart accepted; successor=${next.id}")
        try{cancel(n)}catch(ex:Exception){log("Restart notification cleanup failed: ${ex.message}")}
        try{stop(n.runId)}catch(ex:Exception){log("Restart audio cleanup failed: ${ex.message}")}
        try{arm(next)}catch(ex:Exception){log("Restart scheduling deferred: ${ex.message}")}
    }
}
class TimerNoticeReceiver:BroadcastReceiver(){
    override fun onReceive(c:Context,i:Intent){
        try{TimerNotifications.receive(c,i)}catch(ex:Exception){Log.e("TemporalFractions","Notification action failed",ex);AudioDiagnostics.event(c,"Notification action failed: ${ex.message}")}
    }
}
@Suppress("DEPRECATION")
private fun vibrateTimer(c:Context){
    val vibrator=checkNotNull(c.getSystemService(VibratorManager::class.java)).defaultVibrator
    if(!vibrator.hasVibrator())return
    val pulse=VibrationEffect.createOneShot(300,VibrationEffect.DEFAULT_AMPLITUDE)
    if(Build.VERSION.SDK_INT>=33)vibrator.vibrate(pulse,VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION))
    else vibrator.vibrate(pulse,AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
}
internal fun deliverTimerEffects(c:Context,r:TimerRun){
    if(r.effects and TimerEffectsNative.NOTIFICATION!=0)try{TimerNotifications.deliver(c,r)}catch(ex:Exception){AudioDiagnostics.event(c,"Timer ${r.id}: notification delivery failed: ${ex.message}")}
    if(r.effects and TimerEffectsNative.VIBRATION!=0)try{vibrateTimer(c)}catch(ex:Exception){AudioDiagnostics.event(c,"Timer ${r.id}: vibration failed: ${ex.message}")}
    if(r.effects and TimerEffectsNative.AUDIO!=0)c.startForegroundService(Intent(c,PlaybackService::class.java).setAction("ALARM").putExtra("run",r.id))
}
