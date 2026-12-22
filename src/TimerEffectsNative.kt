package cc0.temporalfractions.a0he7vjet48
internal object TimerEffectsNative {
    const val AUDIO=1
    const val VIBRATION=2
    const val NOTIFICATION=4
    const val REPEAT=8
    init { System.loadLibrary("temporalcountdown") }
    external fun valid(mask:Int):Boolean
    external fun next(priorWall:Long,priorElapsed:Long,wall:Long,elapsed:Long,continuity:Int,durationNs:Long,roundingNs:Long,field:Int):Long
}
