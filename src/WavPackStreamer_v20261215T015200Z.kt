package cc0.temporalfractions.a0he7vjet48
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
internal class WavPackStreamer(private val context:Context,private val uri:String,private val restricted:Boolean,private val started:(AudioTrack)->Unit,private val finished:(String)->Unit,private val log:(String)->Unit={AudioDiagnostics.event(context,it)},
private val preparation:PreparationControl=PreparationControl(),
private val waitForAcceptance:Boolean=false,
private val stage:(String)->Unit={}){
private val prepared=AtomicBoolean(false)
internal fun acceptPreparation():Boolean{
    if(stopping.get()||preparation.state(true)!=1)return false
    prepared.set(true)
    return true
}
internal fun preparationAccepted()=prepared.get()
companion object {const val SOURCE_ID="WavPackStreamer_v20261215T015200Z"}
private val stopping=AtomicBoolean(false)
private val authorized=AtomicBoolean(!restricted)
fun authorize(){authorized.set(true)}
@Volatile var track:AudioTrack?=null
@Volatile private var worker:Thread?=null
@Volatile private var cleanupOk=false
internal fun workerAlive():Boolean=worker?.isAlive==true||preparation.cancellationPending()
internal fun cleanupSucceeded():Boolean=!workerAlive()&&cleanupOk
internal fun stopAndAwait(timeoutMs:Long):Boolean{stop();val t=worker?:return true;if(t!==Thread.currentThread())try{t.join(timeoutMs)}catch(_:InterruptedException){Thread.currentThread().interrupt();return false};return cleanupSucceeded()}
fun start(){worker=Thread({stream()},"temporal-wavpack-stream").also{it.start()}}
fun stop(){
    stopping.set(true)
    if(!prepared.get()){preparation.cancel(worker);return}
    worker?.interrupt()
    val a=track
    try{a?.setVolume(0f)}catch(_:Exception){}
    try{a?.pause()}catch(_:Exception){}
    try{a?.flush()}catch(_:Exception){}
}
private fun stream(){var outcome="Completed";var handle=0L;var output:AudioTrack?=null;var wake:PowerManager.WakeLock?=null
try {
if(stopping.get()){outcome="Stopped";return}
preparation.check()
stage("document")
preparation.check()
context.contentResolver.openFileDescriptor(Uri.parse(uri),"r",preparation.signal)?.use {pfd->
preparation.check()
stage("decoder")
preparation.check()
handle=WavPackNative.nativeOpen(pfd.fd)
preparation.check()
val info=WavPackNative.nativeInfo(handle)?:throw IOException("Invalid WavPack header")
if(info.size<3||info[0] !in 8000..192000||info[1] !in 1..2)throw IOException("WavPack supports 8–192 kHz mono/stereo")
val rate=info[0];val channels=info[1];val mask=if(channels==1)AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
val min=AudioTrack.getMinBufferSize(rate,mask,AudioFormat.ENCODING_PCM_FLOAT)
if(min<=0)throw IOException("Floating-point PCM unsupported")
val attrs=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
val format=AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(mask).build()
preparation.check()
output=AudioTrack(attrs,format,maxOf(min*2,rate*channels*2),AudioTrack.MODE_STREAM,AudioManagerCompat.SESSION_GENERATE)
val a=output
if(a.state!=AudioTrack.STATE_INITIALIZED)throw IOException("Could not initialize AudioTrack")
if(restricted){a.setVolume(0f);val pref=OutputRouteGuard.preferred(context);if(pref!=null){val accepted=a.setPreferredDevice(pref);log("WavPack AudioTrack preferred=${pref.productName} type=${pref.type} accepted=$accepted")}else log("WavPack AudioTrack: no preferred eligible device")}
if(stopping.get()){outcome="Stopped";return@use}
preparation.check()
if(restricted&&OutputRouteGuard.prereq(context,restricted)!=null)throw IOException("External audio route vanished")
a.play()
if(a.playState!=AudioTrack.PLAYSTATE_PLAYING)throw IOException("AudioTrack did not begin")
preparation.check()
track=a
log("WavPack AudioTrack playState=${a.playState}, sampleRate=$rate, channels=$channels")
if(!waitForAcceptance&&!acceptPreparation())throw IOException("Media preparation timed out or canceled")
started(a)
// No PCM, not even the route primer, is submitted before the owning service
// accepts the prepared track. A late native return cannot initiate sound.
while(!prepared.get()&&!stopping.get()){
    preparation.check()
    SystemClock.sleep(20)
}
if(stopping.get()){outcome="Stopped";return@use}
val power=context.getSystemService(Context.POWER_SERVICE) as PowerManager
wake=power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TemporalFractions:WavPack");wake.acquire()
var primerSamples=0L
if(restricted){val silence=FloatArray(1024*channels);while(!stopping.get()&&!authorized.get()){val wrote=a.write(silence,0,silence.size,AudioTrack.WRITE_BLOCKING);if(wrote<0)throw IOException("AudioTrack route-primer failed: $wrote");if(wrote==0)SystemClock.sleep(20) else primerSamples=Math.addExact(primerSamples,wrote.toLong())}}
val buffer=FloatArray(4096*channels)
var contentSamples=0L
while(!stopping.get()){
val frames=WavPackNative.nativeRead(handle,buffer,4096)
if(frames<0)throw IOException("WavPack decoding failed")
if(frames==0)break
val count=frames*channels
var offset=0
while(offset<count&&!stopping.get()){
val wrote=a.write(buffer,offset,count-offset,AudioTrack.WRITE_BLOCKING)
if(wrote<0)throw IOException("AudioTrack write failed: $wrote")
if(wrote==0){SystemClock.sleep(10);continue}
offset+=wrote
}
contentSamples=Math.addExact(contentSamples,offset.toLong())
}
if(!stopping.get()){
val target=AudioPolicyNative.drainFrames(primerSamples,contentSamples,channels)
if(target<0)throw IOException("Invalid PCM drain target")
var previous=0L;var wraps=0L;var progressAt=SystemClock.elapsedRealtime()
while(!stopping.get()){
val now=a.playbackHeadPosition.toLong() and 0xffffffffL
if(now<previous)wraps++
if(now!=previous)progressAt=SystemClock.elapsedRealtime()
previous=now
if(wraps*4294967296L+now>=target){log("WavPack drain complete: primerSamples=$primerSamples contentSamples=$contentSamples targetFrames=$target");break}
if(SystemClock.elapsedRealtime()-progressAt>=10000L)throw IOException("AudioTrack drain stalled")
SystemClock.sleep(40)
}
}
}?:throw IOException("WavPack file cannot be opened")
if(stopping.get())outcome="Stopped"
}catch(ex:Exception){outcome=if(stopping.get())"Stopped" else "Playback error: ${ex.message}"}catch(ex:LinkageError){outcome="Native WavPack error: ${ex.message}"}finally{
var clean=true
try{output?.pause();output?.flush()}catch(_:Exception){}
try{output?.release()}catch(ex:Exception){clean=false;log("AudioTrack release failed: ${ex.message}")}
track=null
if(handle!=0L)try{WavPackNative.nativeClose(handle)}catch(ex:Exception){clean=false;log("Decoder close failed: ${ex.message}")}catch(ex:LinkageError){clean=false;log("Decoder close failed: ${ex.message}")}
try{if(wake?.isHeld==true)wake.release();if(wake?.isHeld==true)clean=false}catch(ex:Exception){clean=false;log("Wake lock release failed: ${ex.message}")}
cleanupOk=clean
log("WavPack cleanup: track released, decoder closed, wake lock released; success=$clean")
finished(if(clean)outcome else "Playback error: WavPack resource cleanup failed")
}
}
}
private object AudioManagerCompat {const val SESSION_GENERATE=0}
