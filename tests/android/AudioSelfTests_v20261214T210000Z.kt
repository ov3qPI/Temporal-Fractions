package cc0.temporalfractions.a0he7vjet48
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Base64
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
private class AudioProbeSkipped(message:String):Exception(message)
private fun audioCase(name:String,body:()->String):TestResult=try{passed(name,body())}
catch(ex:AudioProbeSkipped){notTested(name,ex.message?:"Unavailable")}
catch(ex:Exception){failed(name,ex)}
catch(ex:LinkageError){failed(name,ex)}
catch(ex:AssertionError){failed(name,ex)}
private fun bytes(encoded:String)=Base64.decode(encoded,Base64.DEFAULT)
private fun fixture(dir:File,name:String,data:ByteArray)=File(dir,name).apply{writeBytes(data)}
private fun openNative(f:File):Long=ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY).use{WavPackNative.nativeOpen(it.fd)}.also{check(it!=0L){"Native open returned zero"}}
private inline fun <T> decoder(f:File,body:(Long)->T):T{
    val h=openNative(f)
    try{return body(h)}finally{WavPackNative.nativeClose(h)}
}
private fun rejected(body:()->Unit){
    try{body()}catch(_:IOException){return}
    error("Expected decoder IOException")
}
private fun verifyDecode(f:File,rate:Int,channels:Int,bits:Int,frames:Int,expected:FloatArray,chunk:Int):String{
    decoder(f){h->
        check(WavPackNative.nativeInfo(h).contentEquals(intArrayOf(rate,channels,bits))){"Unexpected metadata"}
        var total=0
        val out=FloatArray(chunk*channels+2)
        while(true){
            out.fill(Float.NaN)
            val n=WavPackNative.nativeRead(h,out,chunk)
            check(n in 0..chunk)
            check(out.drop(n*channels).all{it.isNaN()}){"Decoder wrote past returned samples"}
            if(n==0)break
            for(i in 0 until n*channels){
                val index=total*channels+i
                check(abs(out[i]-expected[index%expected.size])<=0.000001f){"Sample $index: ${out[i]} != ${expected[index%expected.size]}"}
            }
            total+=n
            check(total<=frames){"Unexpected extra decoded samples"}
        }
        check(total==frames){"Expected $frames frames, decoded $total"}
        check(WavPackNative.nativeRead(h,out,chunk)==0)
    }
    return "$rate Hz, $channels channel(s), $bits bit; $frames frames; values, bounds, EOF and original descriptor closure verified"
}
private fun silentWav():ByteArray{
    val data=32000
    return ByteBuffer.allocate(44+data).order(ByteOrder.LITTLE_ENDIAN).apply{
        put("RIFF".toByteArray(Charsets.US_ASCII));putInt(36+data)
        put("WAVEfmt ".toByteArray(Charsets.US_ASCII));putInt(16)
        putShort(1.toShort());putShort(1.toShort());putInt(8000);putInt(16000)
        putShort(2.toShort());putShort(16.toShort())
        put("data".toByteArray(Charsets.US_ASCII));putInt(data)
    }.array()
}
private fun requireIdle(canceled:AtomicBoolean){
    if(canceled.get())throw AudioProbeSkipped("Self-test dialog closed")
    if(PlaybackService.playing)throw AudioProbeSkipped("Production playback active; test yields")
}
private fun waitFor(latch:CountDownLatch,canceled:AtomicBoolean,ms:Long){
    val until=SystemClock.elapsedRealtime()+ms
    while(!latch.await(100,TimeUnit.MILLISECONDS)){
        requireIdle(canceled)
        check(SystemClock.elapsedRealtime()<until){"Timed out after $ms ms"}
    }
    requireIdle(canceled)
}
private fun realRoute(player:Any):String{
    if(Build.VERSION.SDK_INT<36)throw AudioProbeSkipped("Full route inspection requires API 36")
    val method=player.javaClass.getMethod("getRoutedDevices")
    val devices=method.invoke(player) as? List<*> ?:throw AudioProbeSkipped("Route query unavailable")
    if(devices.isEmpty())throw AudioProbeSkipped("No established route reported")
    val types=devices.map{(it as? android.media.AudioDeviceInfo)?.type ?:error("Unexpected routed object")}
    val expected=types.all{it in setOf(3,4,7,8,11,12,22,23,26,27,30)}
    check(OutputRouteGuard.routed(player)==expected){"Actual route verdict disagrees with known allowlist"}
    return "Android reported types=$types; all eligible=$expected"
}
private fun streamProbe(context:Context,f:File,canceled:AtomicBoolean,mode:String):String{
    requireIdle(canceled)
    val restricted=mode=="restricted"
    if(restricted){
        OutputRouteGuard.prereq(context,true)?.let{throw AudioProbeSkipped(it)}
    }else if(OutputRouteGuard.enabled(context)){
        throw AudioProbeSkipped("Connected Audio Only enabled; unrestricted backend probe omitted")
    }
    val started=CountDownLatch(1)
    val finished=CountDownLatch(1)
    val result=AtomicReference<String>()
    val track=AtomicReference<AudioTrack>()
    val logs=java.util.concurrent.CopyOnWriteArrayList<String>()
    val streamer=WavPackStreamer(context,Uri.fromFile(f).toString(),restricted,
        { a->track.set(a);started.countDown() },
        { outcome->result.set(outcome);finished.countDown() },
        { message->logs.add(message) })
    try{
        if(mode=="before-start")streamer.stop()
        streamer.start()
        if(mode=="stop"||restricted){
            waitFor(started,canceled,5000)
            if(mode=="stop"){streamer.stop()}
            else{
                val until=SystemClock.elapsedRealtime()+3000
                var established=false
                while(SystemClock.elapsedRealtime()<until){
                    requireIdle(canceled)
                    val a=track.get()
                    if(a!=null&&OutputRouteGuard.routed(a)){established=true;break}
                    if(finished.count==0L)break
                    Thread.sleep(50)
                }
                if(!established)throw AudioProbeSkipped("No eligible active route established")
                Thread.sleep(300)
                requireIdle(canceled)
                val a=track.get()?:error("AudioTrack vanished")
                check(OutputRouteGuard.routed(a)){"Eligible route vanished before authorization"}
                streamer.authorize()
            }
        }
        waitFor(finished,canceled,12000)
        val expected=when(mode){"stop","before-start"->"Stopped";"invalid"->null;else->"Completed"}
        val outcome=result.get()?:error("Missing worker outcome")
        if(expected!=null)check(outcome==expected){"Expected $expected, got $outcome"}
        else check(outcome.startsWith("Playback error")){"Expected invalid file error, got $outcome"}
        check(streamer.track==null){"Track retained after finalization"}
        if(mode=="before-start"||mode=="invalid")check(started.count==1L){"Unexpected AudioTrack start"}
        if(mode=="complete"||restricted){
            val drain=logs.singleOrNull{it.startsWith("WavPack drain complete:")}?:error("Missing drain evidence")
            check(drain.contains("contentSamples=16000 ")){"Incorrect submitted frame count: $drain"}
            if(restricted)check(!drain.contains("primerSamples=0 ")){"Restricted probe did not exercise primer"}
            return "$outcome; $drain; cleanup callback reached"
        }
        return "$outcome; cleanup callback reached"
    }finally{
        streamer.stop()
        check(finished.await(5,TimeUnit.SECONDS)){"WavPack worker did not finish cleanup"}
    }
}
private fun mediaProbe(context:Context,f:File,canceled:AtomicBoolean,mode:String):String{
    requireIdle(canceled)
    val restricted=OutputRouteGuard.enabled(context)
    if(restricted&&mode!="route")throw AudioProbeSkipped("Connected Audio Only enabled; unrestricted backend probe omitted")
    if(restricted)OutputRouteGuard.prereq(context,true)?.let{throw AudioProbeSkipped(it)}
    if(mode=="route"&&Build.VERSION.SDK_INT<36)throw AudioProbeSkipped("Full route inspection requires API 36")
    val thread=HandlerThread("temporal-media-selftest").apply{start()}
    val handler=Handler(thread.looper)
    val done=CountDownLatch(1)
    val cleanup=CountDownLatch(1)
    val result=AtomicReference<String>()
    val problem=AtomicReference<Throwable>()
    var player:MediaPlayer?=null
    var started=0L
    var canceledSession=false
    fun success(message:String){result.compareAndSet(null,message);done.countDown()}
    fun failure(ex:Throwable){problem.compareAndSet(null,ex);done.countDown()}
    handler.post {
        try{
            val p=MediaPlayer()
            player=p
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            p.setVolume(0f,0f)
            p.setOnPreparedListener{
                try{
                    check(!canceledSession){"Prepared after cancellation"}
                    check(mode!="invalid"){"Malformed audio prepared unexpectedly"}
                    check(p.duration in 1950..2050){"Unexpected WAV duration: ${p.duration}"}
                    if(restricted)OutputRouteGuard.preferred(context)?.let{p.setPreferredDevice(it)}
                    started=SystemClock.elapsedRealtime()
                    p.start()
                    check(p.isPlaying)
                    if(mode=="stop"){
                        handler.postDelayed({
                            try{
                                canceledSession=true
                                p.stop();p.release();player=null
                                handler.postDelayed({success("Stopped after start; no completion callback during observation")},300)
                            }catch(ex:Exception){failure(ex)}
                        },200)
                    }else if(mode=="route"){
                        handler.postDelayed({
                            try{success(realRoute(p))}
                            catch(ex:Exception){failure(ex)}
                        },500)
                    }
                }catch(ex:Exception){failure(ex)}
            }
            p.setOnCompletionListener{
                try{
                    check(!canceledSession){"Completion after cancellation"}
                    check(mode=="complete"){"Unexpected completion in $mode"}
                    val elapsed=SystemClock.elapsedRealtime()-started
                    check(elapsed>=1700){"Silent media completed prematurely: $elapsed ms"}
                    success("Completed silent 2-second WAV after $elapsed ms")
                }catch(ex:Exception){failure(ex)}
            }
            p.setOnErrorListener{_,what,extra->
                if(mode=="invalid")success("Malformed media rejected: $what/$extra")
                else failure(IOException("MediaPlayer error $what/$extra"))
                true
            }
            p.setDataSource(f.absolutePath)
            p.prepareAsync()
            if(mode=="before-start"){
                canceledSession=true
                p.release();player=null
                handler.postDelayed({success("Released during preparation; no later start callback during observation")},300)
            }
        }catch(ex:Exception){
            if(mode=="invalid"&&(ex is IOException||ex is IllegalArgumentException))success("Malformed media rejected: ${ex.javaClass.simpleName}")
            else failure(ex)
        }
    }
    try{
        waitFor(done,canceled,10000)
        problem.get()?.let{throw it}
        return result.get()?:error("Missing MediaPlayer result")
    }finally{
        handler.post{
            try{player?.release();player=null}catch(ex:Exception){problem.compareAndSet(null,ex)}finally{cleanup.countDown()}
        }
        check(cleanup.await(5,TimeUnit.SECONDS)){"MediaPlayer cleanup timeout"}
        thread.quitSafely();thread.join(5000)
        check(!thread.isAlive){"MediaPlayer callback thread retained"}
        problem.get()?.let{throw it}
    }
}
internal fun runAudioTests(context:Context,canceled:AtomicBoolean):List<TestResult>{
    val results=mutableListOf<TestResult>()
    fun test(name:String,body:()->String){results.add(audioCase(name,body))}
    val dir=File(context.cacheDir,"tf_audio_test_${UUID.randomUUID()}")
    if(!dir.mkdir())return listOf(failed("Audio fixture workspace",IOException("Cannot create private cache directory")))
    try{
        val mono=fixture(dir,"mono.wv",bytes(AudioFixtures.MONO))
        val stereo=fixture(dir,"stereo.wv",bytes(AudioFixtures.STEREO))
        val float=fixture(dir,"float.wv",bytes(AudioFixtures.FLOAT))
        val silent=fixture(dir,"silent.wv",bytes(AudioFixtures.SILENT))
        val three=fixture(dir,"three.wv",bytes(AudioFixtures.THREE))
        val invalid=fixture(dir,"invalid.wv",byteArrayOf(1,2,3,4,5,6,7,8))
        val corrupt=fixture(dir,"corrupt.wv",bytes(AudioFixtures.MONO).apply{this[28]=(this[28].toInt() xor 1).toByte()})
        val wav=fixture(dir,"silent.wav",silentWav())
        test("WavPack mono 16-bit signed PCM"){verifyDecode(mono,8000,1,16,17,floatArrayOf(-0.5f,0f,0.25f,32767f/32768f),7)}
        test("WavPack stereo 32-bit integer PCM"){verifyDecode(stereo,48000,2,32,17,floatArrayOf(0.5f,-0.25f,-1f,1f),7)}
        test("WavPack stereo floating-point PCM"){verifyDecode(float,44100,2,32,17,floatArrayOf(0.25f,-0.5f,0.75f,-0.125f),7)}
        test("WavPack multi-buffer EOF"){verifyDecode(silent,8000,1,16,16000,floatArrayOf(0f),4096)}
        test("WavPack invalid header and unsupported channels"){
            rejected{decoder(invalid){}}
            rejected{decoder(three){}}
            "Malformed header and 3-channel input rejected"
        }
        test("WavPack corrupted block"){
            rejected{decoder(corrupt){h->val out=FloatArray(32);repeat(4){WavPackNative.nativeRead(h,out,32)}}}
            "CRC-altered block rejected"
        }
        test("WavPack invalid buffer, invalid frame count and reopen"){
            repeat(4){
                decoder(mono){h->
                    rejected{WavPackNative.nativeRead(h,FloatArray(1),7)}
                    rejected{WavPackNative.nativeRead(h,FloatArray(4097),4097)}
                    rejected{WavPackNative.nativeRead(h,FloatArray(1),0)}
                    check(WavPackNative.nativeRead(h,FloatArray(1),1)==1)
                }
            }
            "Rejected invalid calls without invalidating the valid decoder; four independent opens/closes"
        }
        test("Rust route allowlist, mixed routes and fail-closed API handling"){
            val allowed=setOf(3,4,7,8,11,12,22,23,26,27,30)
            for(t in -1..34)check(AudioPolicyNative.allowedType(t)==(t in allowed))
            check(!AudioPolicyNative.allowedRoutes(35,1,1))
            check(!AudioPolicyNative.allowedRoutes(36,0,0))
            check(!AudioPolicyNative.allowedRoutes(36,2,1))
            check(AudioPolicyNative.allowedRoutes(36,2,2))
            "Same production native allowlist; empty, mixed, unsupported and unknown outputs denied"
        }
        test("Rust route authorization, pending seek, disconnect and timeout"){
            val p=AudioPolicyNative
            check(p.routeStep(false,false,false,false)==0)
            check(p.routeStep(false,false,true,false)==1)
            check(p.routeStep(false,true,true,false)==0)
            check(p.routeStep(false,true,false,false)==2)
            check(p.routeStep(false,true,true,true)==2)
            check(p.routeStep(false,false,false,true)==2)
            check(p.routeStep(true,false,false,false)==2)
            check(p.routeStep(true,false,true,false)==3)
            "Production policy waits during seek and stops on route loss or authorization timeout"
        }
        test("Rust obsolete callback, focus interruption and preview arbitration"){
            val p=AudioPolicyNative
            check(p.current(3,3,true)&&!p.current(4,3,true)&&!p.current(3,3,false))
            check(p.focusInterrupt(-1)&&p.focusInterrupt(-2)&&!p.focusInterrupt(-3)&&!p.focusInterrupt(1))
            check(!p.previewAllowed(true,1)&&p.previewAllowed(true,-1)&&p.previewAllowed(false,1))
            "Production generation/focus/preview policy; real competing service sessions not exercised"
        }
        test("Rust WavPack drain accounting"){
            val p=AudioPolicyNative
            check(p.drainFrames(2048,8192,2)==5120L)
            check(p.drainFrames(1024,4096,1)==5120L)
            check(p.drainFrames(3,4,2)==4L)
            check(p.drainFrames(Long.MAX_VALUE,1,1)==-1L)
            "Primer + content, partial frames, and overflow verified through installed JNI"
        }
        for(mode in listOf("complete","before-start","stop","invalid","restricted")){
            test("Real WavPack AudioTrack: $mode"){streamProbe(context,if(mode=="invalid")invalid else silent,canceled,mode)}
        }
        for(mode in listOf("complete","before-start","stop","invalid","route")){
            test("Real silent MediaPlayer: $mode"){mediaProbe(context,if(mode=="invalid")invalid else wav,canceled,mode)}
        }
        results.add(notTested("Physical acoustic output and hardware disconnect","Fixtures are silent; no hardware or system routing settings modified"))
        results.add(notTested("Actual competing timer sessions and OS audio focus loss","Native policy exercised, but production playback service not disturbed"))
        results.add(notTested("Actual restricted MediaPlayer seek/unmute","Real device probe remains muted; asynchronous seek guard exercised through native policy only"))
    }catch(ex:Exception){results.add(failed("Audio test setup",ex))}
    finally{if(!dir.deleteRecursively())results.add(failed("Audio fixture cleanup",IOException("Could not remove private fixture directory")))}
    return results
}
