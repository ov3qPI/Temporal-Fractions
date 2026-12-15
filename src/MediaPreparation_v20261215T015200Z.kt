package cc0.temporalfractions.a0he7vjet48

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.OperationCanceledException
import android.os.SystemClock
import android.content.Intent
import android.provider.OpenableColumns
import java.util.Locale
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

internal const val PREPARATION_TIMEOUT_MS=15000L

// The Rust policy decides expiry, including a result arriving exactly at the
// deadline. A cancellation signal may itself block in a remote provider; never
// call cancel() on the UI looper, and retain the cancellation thread in the slot.
internal class PreparationControl(budget:Long=PREPARATION_TIMEOUT_MS){
    val deadline=AudioPolicyNative.preparationDeadline(SystemClock.elapsedRealtime(),budget)
    val signal=CancellationSignal()
    private val canceled=AtomicBoolean(false)
    @Volatile private var canceler:Thread?=null
    fun state(ready:Boolean=false)=AudioPolicyNative.preparationState(
        SystemClock.elapsedRealtime(),deadline,canceled.get(),ready)
    fun check(){
        when(state()){
            2->throw IOException("Media preparation timed out")
            3->throw OperationCanceledException()
        }
    }
    @Synchronized fun cancel(worker:Thread?){
        if(!canceled.compareAndSet(false,true))return
        if(worker?.isAlive!=true)return
        canceler=Thread({
            try{worker.interrupt()}finally{try{signal.cancel()}catch(_:Exception){}}
        },"temporal-preparation-cancel").also{it.start()}
    }
    fun cancellationPending()=canceler?.isAlive==true
}

internal data class PreparationOutcome<T:Any>(val value:T?,val failure:Throwable?)

// Main-looper confined admission. One outstanding operation per lane, including
// canceled workers and cancellation RPCs. No unbounded executor queue.
internal class PreparationLane{
    private var occupied:PreparationTask<*>?=null
    fun busy():Boolean=occupied!=null
    fun <T:Any> start(
        control:PreparationControl, work:(PreparationControl)->T,
        dispose:(T)->Unit, deliver:(PreparationOutcome<T>)->Unit,
        retired:(Boolean)->Unit={}
    ):PreparationTask<T>?{
        check(Looper.myLooper()==Looper.getMainLooper())
        if(occupied!=null)return null
        val task=PreparationTask(control,work,dispose,deliver){completed,clean->
            if(occupied===completed)occupied=null
            retired(clean)
        }
        occupied=task
        task.start()
        return task
    }
}

// Worker owns every result until main explicitly adopts it. A rejected result is
// disposed on its original worker, even if the Activity/Service no longer exists.
// Polling runs on a separate handler: service cleanup cannot remove this reaper.
internal class PreparationTask<T:Any>(
    private val control:PreparationControl,
    private val work:(PreparationControl)->T,
    private val dispose:(T)->Unit,
    deliver:(PreparationOutcome<T>)->Unit,
    private val retired:(PreparationTask<T>,Boolean)->Unit
){
    private val main=Handler(Looper.getMainLooper())
    private var delivery:((PreparationOutcome<T>)->Unit)?=deliver
    private val decision=AtomicInteger(0) // pending, adopted, rejected
    private val acknowledged=CountDownLatch(1)
    private val result=AtomicReference<PreparationOutcome<T>?>(null)
    @Volatile private var clean=true
    private val worker=Thread({
        val outcome=try{
            control.check()
            PreparationOutcome(work(control),null)
        }catch(ex:Exception){PreparationOutcome<T>(null,ex)}
        catch(ex:LinkageError){PreparationOutcome<T>(null,ex)}
        result.set(outcome)
        while(decision.get()==0){
            try{acknowledged.await()}catch(_:InterruptedException){}
        }
        if(decision.get()!=1){
            try{outcome.value?.let(dispose)}catch(_:Exception){clean=false}
            catch(_:LinkageError){clean=false}
        }
    },"temporal-media-preparation")
    fun start(){worker.start();main.post{poll()}}
    fun cancel(){
        if(decision.compareAndSet(0,2)){
            delivery=null
            acknowledged.countDown()
            control.cancel(worker)
        }
    }
    private fun poll(){
        if(decision.get()==0){
            val outcome=result.get()
            when(control.state(outcome!=null)){
                1->{
                    if(decision.compareAndSet(0,1)){
                        acknowledged.countDown()
                        val notify=delivery
                        delivery=null
                        retired(this,true)
                        notify?.invoke(checkNotNull(outcome))
                        return
                    }
                }
                2,3->{
                    val notify=delivery
                    cancel()
                    notify?.invoke(PreparationOutcome(null,IOException("Media preparation timed out or canceled")))
                }
            }
        }
        if(decision.get()==2&&!worker.isAlive&&!control.cancellationPending()){
            retired(this,clean)
        }else main.postDelayed({poll()},50L)
    }
}

internal object MediaPreparation{
    val playback=PreparationLane()
    val selection=PreparationLane()
    // Open via a cancellation-aware descriptor, preserving asset offsets and
    // lengths. No fallback to an arbitrary URI string or a second provider open.
    fun preparePlayer(context:Context,uri:Uri,control:PreparationControl,
        configure:(MediaPlayer)->Unit={},stage:(String)->Unit={}):MediaPlayer{
        val p=MediaPlayer()
        var transferred=false
        try{
            configure(p)
            stage("document")
            control.check()
            val afd=context.contentResolver.openAssetFileDescriptor(uri,"r",control.signal)
                ?:throw IOException("Audio document unavailable")
            afd.use{
                control.check()
                if(it.declaredLength<0)p.setDataSource(it.fileDescriptor)
                else p.setDataSource(it.fileDescriptor,it.startOffset,it.declaredLength)
            }
            stage("decoder")
            control.check()
            p.prepare()
            control.check()
            transferred=true
            return p
        }finally{if(!transferred)p.release()}
    }

    fun validate(context:Context,uri:Uri,fileName:String,control:PreparationControl,stage:(String)->Unit={}){
        if(fileName.lowercase(Locale.ROOT).endsWith(".wv")){
            stage("document");control.check()
            context.contentResolver.openFileDescriptor(uri,"r",control.signal)?.use{pfd->
                control.check()
                stage("decoder");control.check()
                val handle=WavPackNative.nativeOpen(pfd.fd)
                try{
                    control.check()
                    val details=WavPackNative.nativeInfo(handle)?:throw IOException("Invalid WavPack file")
                    if(details.size<3||details[0] !in 8000..192000||details[1] !in 1..2)
                        throw IOException("Unsupported WavPack audio")
                }finally{WavPackNative.nativeClose(handle)}
            }?:throw IOException("File unavailable")
        }else preparePlayer(context,uri,control,stage=stage).release()
        control.check()
    }
}

internal data class SelectedAudio(val uri:String,val file:String)

// Selection does not mutate the editor until a current result has been adopted.
// Cancel on editor exit, a new picker request, or Activity destruction.
internal class SelectionValidation(private val lane:PreparationLane=MediaPreparation.selection){
    private var task:PreparationTask<SelectedAudio>?=null
    fun cancel(){task?.cancel();task=null}
    fun start(context:Context,uri:Uri,budget:Long=PREPARATION_TIMEOUT_MS,stage:(String)->Unit={},
        deliver:(PreparationOutcome<SelectedAudio>)->Unit):Boolean{
        cancel()
        val app=context.applicationContext
        val control=PreparationControl(budget)
        task=lane.start(control,{guard->
            stage("metadata");guard.check()
            // Preserve the existing persisted-access policy; validation itself
            // is now bounded. Permission policy is a separate audit task.
            try{app.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}catch(_:Exception){}
            guard.check()
            var name=uri.lastPathSegment?:"selected audio"
            if(uri.scheme=="content"){
                try{
                    app.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null,guard.signal)?.use{
                        if(it.moveToFirst())name=it.getString(0)?:name
                    }
                }catch(_:Exception){}
            }
            guard.check()
            MediaPreparation.validate(app,uri,name,guard,stage)
            SelectedAudio(uri.toString(),name)
        },{}, {outcome->task=null;deliver(outcome)})
        return task!=null
    }
}
