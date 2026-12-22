package cc0.temporalfractions.a0he7vjet48
import android.content.Context
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale
data class Preset(val id:Long,val name:String,val period:Int,val radix:Int,val level:Int,val uri:String,val file:String,val effects:Int=TimerEffectsNative.AUDIO)
data class TimerRun(val id:Long,val presetId:Long,val name:String,val period:Int,val radix:Int,val level:Int,val durationNs:Long,val uri:String,val file:String,val startWall:Long,val startElapsed:Long,val deadlineWall:Long,val deadlineElapsed:Long,val bootCount:Int,val generation:Long,val state:String,val detail:String,val effects:Int=TimerEffectsNative.AUDIO,val roundingNs:Long=0L,val seriesId:Long=0L)
internal data class RepeatDeadline(val wall:Long,val elapsed:Long,val rounding:Long)
internal data class TimerNotice(val series:Long,val runId:Long,val generation:Long,val state:String)
internal data class Expiration(val run:TimerRun,val successor:TimerRun?)
class TimerStore internal constructor(ctx:Context, databaseName:String = "temporal_fractions.sqlite"):SQLiteOpenHelper(ctx,databaseName,null,3) {
companion object {const val SOURCE_ID="TimerStore_v20261215T033143Z"}
private val effectColumn="effects INTEGER NOT NULL DEFAULT 1 CHECK(effects BETWEEN 1 AND 15 AND ((effects & 8)=0 OR (effects & 4)!=0))"
override fun onCreate(db:SQLiteDatabase){db.execSQL("CREATE TABLE presets(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,period INTEGER NOT NULL,radix INTEGER NOT NULL,level INTEGER NOT NULL,uri TEXT NOT NULL,file TEXT NOT NULL,$effectColumn)");db.execSQL("CREATE TABLE runs(id INTEGER PRIMARY KEY AUTOINCREMENT,preset_id INTEGER NOT NULL,name TEXT NOT NULL,period INTEGER NOT NULL,radix INTEGER NOT NULL,level INTEGER NOT NULL,duration_ns INTEGER NOT NULL,uri TEXT NOT NULL,file TEXT NOT NULL,start_wall INTEGER NOT NULL,start_elapsed INTEGER NOT NULL,deadline_wall INTEGER NOT NULL,deadline_elapsed INTEGER NOT NULL,boot_count INTEGER NOT NULL,generation INTEGER NOT NULL DEFAULT 1,state TEXT NOT NULL,detail TEXT NOT NULL DEFAULT '',$effectColumn,rounding_ns INTEGER NOT NULL DEFAULT 0 CHECK(rounding_ns BETWEEN 0 AND 999999),series_id INTEGER NOT NULL DEFAULT 0)");createNotices(db)}
private fun createNotices(db:SQLiteDatabase){db.execSQL("CREATE TABLE notices(series_id INTEGER PRIMARY KEY,run_id INTEGER NOT NULL,generation INTEGER NOT NULL,state TEXT NOT NULL CHECK(state IN ('pending','posted','dismissed','consumed')))")}
override fun onUpgrade(db:SQLiteDatabase,old:Int,now:Int){
    require(old in 1..2&&now==3){"No migrations from $old to $now"}
    if(old==1){
    db.execSQL("ALTER TABLE presets ADD COLUMN $effectColumn")
    db.execSQL("ALTER TABLE runs ADD COLUMN $effectColumn")
    db.execSQL("ALTER TABLE runs ADD COLUMN rounding_ns INTEGER NOT NULL DEFAULT 0 CHECK(rounding_ns BETWEEN 0 AND 999999)")
    db.execSQL("UPDATE runs SET rounding_ns=(1000000-duration_ns%1000000)%1000000")
    }
    db.execSQL("ALTER TABLE runs ADD COLUMN series_id INTEGER NOT NULL DEFAULT 0")
    createNotices(db)
}
private fun Cursor.preset()=Preset(getLong(0),getString(1),getInt(2),getInt(3),getInt(4),getString(5),getString(6),getInt(7))
private fun Cursor.run()=TimerRun(getLong(0),getLong(1),getString(2),getInt(3),getInt(4),getInt(5),getLong(6),getString(7),getString(8),getLong(9),getLong(10),getLong(11),getLong(12),getInt(13),getLong(14),getString(15),getString(16),getInt(17),getLong(18),getLong(19))
private val runColumns="id,preset_id,name,period,radix,level,duration_ns,uri,file,start_wall,start_elapsed,deadline_wall,deadline_elapsed,boot_count,generation,state,detail,effects,rounding_ns,series_id"
fun presets(longest:Boolean):List<Preset>{val result=mutableListOf<Preset>();readableDatabase.rawQuery("SELECT id,name,period,radix,level,uri,file,effects FROM presets",null).use { while(it.moveToNext())result.add(it.preset()) };return result.sortedWith(compareBy<Preset>{TimeMath.durationNs(it.period,it.radix,it.level)}.let { if(longest)it.reversed() else it }.thenBy { it.name.lowercase(Locale.ROOT) }.thenBy { it.id })}
fun preset(id:Long):Preset?=readableDatabase.rawQuery("SELECT id,name,period,radix,level,uri,file,effects FROM presets WHERE id=?",arrayOf(id.toString())).use { if(it.moveToFirst())it.preset() else null }
fun savePreset(p:Preset):Long {require(TimerEffectsNative.valid(p.effects));val v=ContentValues().apply {put("name",p.name);put("period",p.period);put("radix",p.radix);put("level",p.level);put("uri",p.uri);put("file",p.file);put("effects",p.effects)};return if(p.id>0){writableDatabase.update("presets",v,"id=?",arrayOf(p.id.toString()));p.id}else writableDatabase.insertOrThrow("presets",null,v)}
fun deletePreset(id:Long){writableDatabase.delete("presets","id=?",arrayOf(id.toString()))}
fun activeRuns():List<TimerRun>{val result=mutableListOf<TimerRun>();readableDatabase.rawQuery("SELECT $runColumns FROM runs WHERE state IN ('armed','awaiting_permission','awaiting_schedule','awaiting_clock') ORDER BY deadline_wall,id",null).use {while(it.moveToNext())result.add(it.run())};return result}
fun getRun(id:Long):TimerRun?=readableDatabase.rawQuery("SELECT $runColumns FROM runs WHERE id=?",arrayOf(id.toString())).use {if(it.moveToFirst())it.run() else null}
fun createRun(p:Preset,wall:Long,elapsed:Long,boot:Int):TimerRun {
    val ns=TimeMath.durationNs(p.period,p.radix,p.level)
    return insertRun(p,ns,TimerSnapshot(wall,elapsed,boot),null,0)
}
private fun insertRun(p:Preset,ns:Long,clock:TimerSnapshot,next:RepeatDeadline?,series:Long):TimerRun{
require(TimerEffectsNative.valid(p.effects))
val wall=clock.wall;val elapsed=clock.elapsed;val boot=clock.boot;val ms=TimeMath.millisCeil(ns)
val v=ContentValues().apply {put("preset_id",p.id);put("name",p.name);put("period",p.period);put("radix",p.radix);put("level",p.level);put("duration_ns",ns);put("effects",p.effects);put("rounding_ns",next?.rounding?:(1000000L-ns%1000000L)%1000000L);put("series_id",series);put("uri",p.uri);put("file",p.file);put("start_wall",wall);put("start_elapsed",elapsed);put("deadline_wall",next?.wall?:Math.addExact(wall,ms));put("deadline_elapsed",next?.elapsed?:Math.addExact(elapsed,ms));put("boot_count",boot);put("generation",1L);put("state",if(next==null&&series==0L)"armed" else "awaiting_schedule");put("detail",if(next==null&&series==0L)"Armed" else "Awaiting scheduling")}
val id=writableDatabase.insertOrThrow("runs",null,v);return getRun(id)!!
}
fun updateRun(id:Long,state:String,detail:String){val v=ContentValues().apply{put("state",state);put("detail",detail)};writableDatabase.update("runs",v,"id=?",arrayOf(id.toString()))}
// Called only on fresh process startup, before a receiver or service can
// own playback. Both state groups commit together or neither does.
// No alarm installation, generation change, or snapshot modification.
internal fun recoverAbandonedPlayback(): Int {
    val db = writableDatabase
    db.beginTransaction()
    try {
        var recovered = 0
        for (state in listOf("fired", "playing")) {
            val detail = when (AudioPolicyNative.abandonedPlayback(state == "fired", state == "playing")) {
                1 -> "Previous process ended before playback was confirmed; sound not replayed"
                2 -> "Previous process ended during playback; sound not replayed"
                else -> error("Invalid abandoned playback recovery decision")
            }
            val values = ContentValues().apply {
                put("state", "interrupted")
                put("detail", detail)
            }
            recovered = Math.addExact(recovered, db.update("runs", values, "state=?", arrayOf(state)))
        }
        db.setTransactionSuccessful()
        return recovered
    } finally {
        db.endTransaction()
    }
}
// Compare-and-set: a stale decision must not overwrite a canceled or fired run.
fun reconcileRun(previous: TimerRun, next: TimerRun): Boolean {
    val values = ContentValues().apply {
        put("deadline_elapsed", next.deadlineElapsed)
        put("deadline_wall", next.deadlineWall)
        put("boot_count", next.bootCount)
        put("generation", next.generation)
        put("state", next.state)
        put("detail", next.detail)
    }
    return writableDatabase.update("runs", values, "id=? AND generation=? AND state=?",
        arrayOf(previous.id.toString(), previous.generation.toString(), previous.state)) == 1
}
private fun TimerRun.configuration()=Preset(presetId,name,period,radix,level,uri,file,effects)
private fun TimerRun.series()=if(seriesId==0L)id else seriesId
internal fun notice(series:Long):TimerNotice?=readableDatabase.rawQuery("SELECT series_id,run_id,generation,state FROM notices WHERE series_id=?",arrayOf(series.toString())).use{if(it.moveToFirst())TimerNotice(it.getLong(0),it.getLong(1),it.getLong(2),it.getString(3)) else null}
internal fun notices():List<TimerNotice> = readableDatabase.rawQuery("SELECT series_id,run_id,generation,state FROM notices WHERE state IN ('pending','posted')",null).use{c->buildList{while(c.moveToNext())add(TimerNotice(c.getLong(0),c.getLong(1),c.getLong(2),c.getString(3)))}}
internal fun markNotice(n:TimerNotice,state:String):Boolean=writableDatabase.update("notices",ContentValues().apply{put("state",state)},"series_id=? AND run_id=? AND generation=? AND state=?",arrayOf(n.series.toString(),n.runId.toString(),n.generation.toString(),n.state))==1
internal fun expire(r:TimerRun,clock:TimerSnapshot?,next:RepeatDeadline?,missed:String?=null):Expiration?{
    val db=writableDatabase
    db.beginTransaction()
    try{
        if(r.state !in setOf("armed","awaiting_schedule","awaiting_permission","awaiting_clock") || (missed==null&&r.state !in setOf("armed","awaiting_schedule")))return null
        val audio=r.effects and TimerEffectsNative.AUDIO!=0
        val repeat=r.effects and TimerEffectsNative.REPEAT!=0
        val detail=(missed?:if(audio)"Triggered" else "Expired")+if(repeat&&next==null)"; repeat deadline unavailable" else ""
        if(!reconcileRun(r,r.copy(state=if(missed!=null)"missed" else if(audio)"fired" else "completed",detail=detail)))return null
        if(missed==null&&r.effects and TimerEffectsNative.NOTIFICATION!=0){
            val v=ContentValues().apply{put("series_id",r.series());put("run_id",r.id);put("generation",r.generation);put("state","pending")}
            check(db.insertWithOnConflict("notices",null,v,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
        }
        val successor=if(repeat&&clock!=null&&next!=null)insertRun(r.configuration(),r.durationNs,clock,next,r.series()) else null
        db.setTransactionSuccessful()
        return Expiration(r,successor)
    }finally{db.endTransaction()}
}
fun fire(id:Long,generation:Long):TimerRun?{
    val r=getRun(id)?:return null
    if(r.generation!=generation||r.effects and TimerEffectsNative.REPEAT!=0)return null
    return expire(r,null,null)?.run
}
internal fun restart(n:TimerNotice,clock:TimerSnapshot):TimerRun?{
    if(clock.boot<0||clock.elapsed<0)return null
    val db=writableDatabase
    db.beginTransaction()
    try{
        val r=getRun(n.runId)?:return null
        if(r.series()!=n.series||r.generation!=n.generation||r.effects and TimerEffectsNative.NOTIFICATION==0||r.effects and TimerEffectsNative.REPEAT!=0||n.state !in setOf("pending","posted"))return null
        if(!markNotice(n,"consumed"))return null
        val ms=TimeMath.millisCeil(r.durationNs)
        val next=RepeatDeadline(Math.addExact(clock.wall,ms),Math.addExact(clock.elapsed,ms),(1000000L-r.durationNs%1000000L)%1000000L)
        val run=insertRun(r.configuration(),r.durationNs,clock,next,0)
        if(r.state=="fired")updateRun(r.id,"stopped","Restarted")
        db.setTransactionSuccessful()
        return run
    }finally{db.endTransaction()}
}
fun cancel(id: Long): Boolean {
    val current = getRun(id) ?: return false
    if (current.state !in setOf("armed", "awaiting_permission", "awaiting_schedule", "awaiting_clock")) return false
    return reconcileRun(current, current.copy(state = "canceled", detail = "Canceled"))
}
}
