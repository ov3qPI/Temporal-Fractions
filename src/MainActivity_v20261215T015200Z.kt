package cc0.temporalfractions.a0he7vjet48
import android.Manifest
import android.app.*
import android.content.*
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
class MainActivity:Activity(){
companion object {const val SOURCE_ID="MainActivity_v20261215T015200Z";const val REQUEST_FILE=301}
private val accent=Color.RED
private val subdued=Color.RED
private val surface=Color.BLACK
private var period=0;private var radix=2;private var level=4
private var effects=TimerEffectsNative.AUDIO
private var name="";private var uri="";private var file="";private var editId=0L;private var longest=false
private var editor=false
private val selectionValidation=SelectionValidation()
private var nameField:EditText?=null
private var durationView:TextView?=null
private var fractionView:TextView?=null
private var editorScroll:ScrollView?=null
private var editorScrollY=0
private var activeContainer:LinearLayout?=null
private var renderedRunCount=0
private var renderedPlayback=Pair(false,"")
private val handler=Handler(Looper.getMainLooper())
private val ticker=object:Runnable{override fun run(){if(!editor){val runs=TimerStore(this@MainActivity).use{it.activeRuns()};if(renderedRunCount!=runs.size||renderedPlayback!=Pair(PlaybackService.playing,PlaybackService.nowPlaying))render() else updateRuns(runs)};handler.postDelayed(this,1000)}}
private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
private fun text(value:String,size:Float=16f,bold:Boolean=false,color:Int=Color.RED):TextView=TextView(this).apply{this.text=value;textSize=size;setTextColor(color);if(bold)typeface=Typeface.DEFAULT_BOLD;setPadding(dp(2),dp(4),dp(2),dp(4))}
private fun shape(color:Int,stroke:Int=0):GradientDrawable=GradientDrawable().apply{setColor(color);cornerRadius=dp(9).toFloat();if(stroke!=0)setStroke(dp(1),stroke)}
private fun button(value:String,primary:Boolean=false,action:()->Unit):TextView=TextView(this).apply{text=value;textSize=14f;typeface=Typeface.DEFAULT_BOLD;setTextColor(if(primary)Color.BLACK else Color.RED);gravity=Gravity.CENTER;minHeight=dp(46);setPadding(dp(12),dp(8),dp(12),dp(8));background=shape(if(primary)accent else surface,if(primary)0 else Color.RED);isClickable=true;isFocusable=true;setOnClickListener{action()}}
private fun group(vararg items:View):LinearLayout=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;items.forEachIndexed{i,v->if(i>0){addView(Space(this@MainActivity),LinearLayout.LayoutParams(dp(8),1))};addView(v,LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f))}}
private fun card():LinearLayout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=shape(surface);setPadding(dp(12),dp(10),dp(12),dp(12))}
private fun spaced(parent:LinearLayout,child:View,gap:Int=10){parent.addView(child,LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT).apply{topMargin=dp(gap)})}
private fun section(parent:LinearLayout,heading:String){spaced(parent,text(heading,17f,true),18)}
private fun note(message:String){Toast.makeText(this,message,Toast.LENGTH_LONG).show()}
private fun captureName(){nameField?.let{name=it.text.toString()}}
private fun currentPreset():Preset=Preset(editId,name.trim().ifBlank{"${TimeMath.names[period]} ${TimeMath.fraction(radix,level)}"},period,radix,level,uri,file,effects)
private fun clearEditor(){selectionValidation.cancel();period=0;radix=2;level=4;effects=TimerEffectsNative.AUDIO;name="";uri="";file="";editId=0L;nameField=null}
private fun openNew(){clearEditor();editorScrollY=0;editor=true;render()}
private fun openEdit(p:Preset){selectionValidation.cancel();editId=p.id;effects=p.effects;name=p.name;period=p.period;radix=p.radix;level=p.level;uri=p.uri;file=p.file;editorScrollY=0;editor=true;render()}
private fun home(){selectionValidation.cancel();captureName();editor=false;nameField=null;render()}
@Suppress("DEPRECATION")
override fun onCreate(state:Bundle?){super.onCreate(state);window.statusBarColor=Color.BLACK;window.navigationBarColor=Color.BLACK;if(state!=null){editor=state.getBoolean("editor");effects=state.getInt("effects",TimerEffectsNative.AUDIO);period=state.getInt("period");radix=state.getInt("radix",2);level=state.getInt("level",4);name=state.getString("name")?:"";uri=state.getString("uri")?:"";file=state.getString("file")?:"";editId=state.getLong("editId");longest=state.getBoolean("longest");editorScrollY=state.getInt("editorScrollY")};if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),12);render()}
override fun onResume(){super.onResume();TimerScheduler.restore(this);render();handler.removeCallbacks(ticker);handler.post(ticker)}
override fun onPause(){handler.removeCallbacks(ticker);captureName();super.onPause()}
override fun onDestroy(){selectionValidation.cancel();super.onDestroy()}
override fun onSaveInstanceState(out:Bundle){captureName();out.putBoolean("editor",editor);out.putInt("effects",effects);out.putInt("period",period);out.putInt("radix",radix);out.putInt("level",level);out.putString("name",name);out.putString("uri",uri);out.putString("file",file);out.putLong("editId",editId);out.putBoolean("longest",longest);out.putInt("editorScrollY",editorScroll?.scrollY?:editorScrollY);super.onSaveInstanceState(out)}
@Suppress("DEPRECATION")
@Deprecated("Android back callback for the standalone Activity")
override fun onBackPressed(){if(editor)home() else super.onBackPressed()}
private fun render(){if(editor)editorScrollY=editorScroll?.scrollY?:editorScrollY;nameField=null;activeContainer=null;durationView=null;fractionView=null;val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(24));setBackgroundColor(Color.BLACK)};val scroll=ScrollView(this).apply{isFillViewport=true;addView(root);setBackgroundColor(Color.BLACK);clipToPadding=false};scroll.setOnApplyWindowInsetsListener{view,insets->val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout());view.setPadding(bars.left,bars.top,bars.right,bars.bottom);insets};setContentView(scroll);scroll.requestApplyInsets();editorScroll=if(editor)scroll else null;if(editor){renderEditor(root);if(editorScrollY>0)scroll.post{scroll.scrollTo(0,editorScrollY)}}else renderHome(root)}
private fun smallButton(value:String,primary:Boolean=false,action:()->Unit):TextView=TextView(this).apply{text=value;textSize=12f;typeface=Typeface.DEFAULT_BOLD;setTextColor(if(primary)Color.BLACK else Color.RED);gravity=Gravity.CENTER;minHeight=dp(36);setPadding(dp(13),dp(7),dp(13),dp(7));background=shape(if(primary)accent else surface,if(primary)0 else Color.RED);isClickable=true;isFocusable=true;setOnClickListener{action()}}
private fun headphonesButton():ImageButton=ImageButton(this).apply{setImageResource(this@MainActivity.resources.getIdentifier("ic_headphones","drawable",this@MainActivity.packageName).also{require(it!=0){"Headphones icon resource missing"}});imageTintList=android.content.res.ColorStateList.valueOf(Color.RED);background=shape(surface,if(OutputRouteGuard.enabled(this@MainActivity))Color.RED else 0);setPadding(dp(8),dp(8),dp(8),dp(8));contentDescription=if(OutputRouteGuard.enabled(this@MainActivity))"Headphones: Connected Audio Only enabled. Long-press to disable" else "Headphones: Connected Audio Only disabled. Long-press to enable";setOnClickListener{note("Long-press headphones to toggle Connected Audio Only")};setOnLongClickListener{val enabled=!OutputRouteGuard.enabled(this@MainActivity);OutputRouteGuard.setEnabled(this@MainActivity,enabled);if(enabled&&PlaybackService.playing)startService(Intent(this@MainActivity,PlaybackService::class.java).setAction("STOP"));AudioDiagnostics.event(this@MainActivity,"Connected Audio Only "+if(enabled)"enabled" else "disabled");note(if(enabled)"Connected Audio Only enabled" else "Connected Audio Only disabled");render();true}}
private fun timerGlyph():View=object:View(this){private val pen=android.graphics.Paint(3);override fun onDraw(c:android.graphics.Canvas){val x=width/2f;val y=height/2f;pen.color=accent;pen.style=android.graphics.Paint.Style.STROKE;pen.strokeWidth=dp(2).toFloat();c.drawCircle(x,y,dp(22).toFloat(),pen);c.drawLine(x,y,x,y-dp(12),pen);c.drawLine(x,y,x+dp(8),y+dp(5),pen);pen.style=android.graphics.Paint.Style.FILL}}
private fun homeHeading(value:String):TextView=text(value,13f,true,Color.RED).apply{letterSpacing=0.06f}
private fun renderHome(root:LinearLayout){val snapshot=TimerStore(this).use{Pair(it.presets(longest),it.activeRuns())};val saved=snapshot.first;val running=snapshot.second;renderedRunCount=running.size;renderedPlayback=Pair(PlaybackService.playing,PlaybackService.nowPlaying)
val toolbar=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL};val title=text("Temporal Fractions",19f,true).apply{setSingleLine(true);ellipsize=android.text.TextUtils.TruncateAt.END};toolbar.addView(title,LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));toolbar.addView(headphonesButton(),LinearLayout.LayoutParams(dp(40),dp(40)).apply{rightMargin=dp(9)});toolbar.addView(button("+ TIMER",true){openNew()},LinearLayout.LayoutParams(dp(90),dp(42)));spaced(root,toolbar,0)
spaced(root,text("Astronomical-scale countdowns",12f,false,subdued),1)
if(OutputRouteGuard.enabled(this)){val tag=text("●  CONNECTED AUDIO ONLY",11f,true,accent).apply{background=shape(Color.BLACK,Color.RED);setPadding(dp(10),dp(5),dp(10),dp(5))};root.addView(tag,LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,LinearLayout.LayoutParams.WRAP_CONTENT).apply{topMargin=dp(11)})}
if(!TimerScheduler.authorized(this)){val warning=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;background=shape(Color.BLACK,Color.RED);setPadding(dp(11),dp(9),dp(9),dp(9))};warning.addView(text("Exact alarm access required",13f,true,Color.RED),LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));warning.addView(smallButton("ALLOW",true){startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).setData(Uri.parse("package:$packageName")))});spaced(root,warning,16)}
if(running.isEmpty()&&saved.isEmpty()){val hero=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_HORIZONTAL;setPadding(dp(10),dp(15),dp(10),dp(19))};hero.addView(timerGlyph(),LinearLayout.LayoutParams(dp(64),dp(64)));spaced(hero,text("No timers running",19f,true).apply{gravity=Gravity.CENTER},7);spaced(hero,text("Explore the scale of a day, lunar month, or year through exact fractions.",13f,false,subdued).apply{gravity=Gravity.CENTER;textAlignment=View.TEXT_ALIGNMENT_CENTER},5);spaced(root,hero,24)}
if(running.isNotEmpty()){val heading=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL};heading.addView(homeHeading("RUNNING TIMERS"));heading.addView(text("  ${running.size}",12f,false,subdued));spaced(root,heading,28);activeContainer=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};spaced(root,activeContainer!!,4);updateRuns(running)}
if(PlaybackService.playing){val playback=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;background=shape(Color.BLACK,Color.RED);setPadding(dp(10),dp(8),dp(10),dp(8))};playback.addView(text("NOW PLAYING  ·  ${PlaybackService.nowPlaying}",12f,true,accent).apply{maxLines=2},LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));playback.addView(smallButton("STOP"){startService(Intent(this,PlaybackService::class.java).setAction("STOP"));handler.postDelayed({if(!editor)render()},250)});spaced(root,playback,16)}
if(saved.isNotEmpty()){val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL};row.addView(homeHeading("SAVED PRESETS"),LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));row.addView(smallButton(if(longest)"↓ LONGEST" else "↑ SHORTEST"){longest=!longest;render()});spaced(root,row,if(running.isEmpty())30 else 24)
saved.forEach{p->val panel=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;background=shape(surface,Color.RED);setPadding(dp(11),dp(8),dp(7),dp(8));isClickable=true;isFocusable=true;contentDescription="Edit ${p.name} preset";setOnClickListener{openEdit(p)}};val info=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};info.addView(text(p.name,15f,true).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END});info.addView(text("${TimeMath.names[p.period]} · ${TimeMath.fraction(p.radix,p.level)}",12f,false,subdued).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END});info.addView(text(TimeMath.durationLabel(TimeMath.durationNs(p.period,p.radix,p.level)),12f,false,accent));panel.addView(info,LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));panel.addView(smallButton("START",true){createRun(p)},LinearLayout.LayoutParams(dp(66),dp(38)).apply{leftMargin=dp(7)});panel.addView(smallButton("⋮"){presetMenu(p)},LinearLayout.LayoutParams(dp(38),dp(38)).apply{leftMargin=dp(6)});spaced(root,panel,8)}}
spaced(root,smallButton("DIAGNOSTICS"){showDiagnostics()},if(saved.isEmpty()&&running.isEmpty())20 else 22)
}
private fun effectButton(label:String,bit:Int):TextView=smallButton(if(effects and bit!=0)"● $label" else label){
    captureName()
    var next=effects xor bit
    if(next and TimerEffectsNative.NOTIFICATION==0)next=next and TimerEffectsNative.REPEAT.inv()
    if(!TimerEffectsNative.valid(next)){note("Enable at least one delivery effect");return@smallButton}
    effects=next;render()
}
private fun renderEditor(root:LinearLayout){val header=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL};val back=smallButton("‹"){home()}.apply{textSize=26f;contentDescription="Back to timers";setPadding(dp(10),0,dp(10),0)};header.addView(back,LinearLayout.LayoutParams(dp(42),dp(42)));header.addView(text(if(editId>0)"Edit preset" else "New timer",20f,true).apply{setPadding(dp(13),0,0,0)},LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));spaced(root,header,0)
val refRow=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL};refRow.addView(text("REFERENCE",11f,true,subdued).apply{letterSpacing=0.06f},LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));val spinner=Spinner(this).apply{minimumHeight=dp(44);background=shape(Color.BLACK,Color.RED);setPadding(dp(10),0,dp(3),0);dropDownWidth=dp(220);setPopupBackgroundDrawable(shape(Color.BLACK,Color.RED))};spinner.adapter=object:ArrayAdapter<String>(this,android.R.layout.simple_spinner_item,TimeMath.names){override fun getView(position:Int,convertView:View?,parent:ViewGroup):View=text("${TimeMath.names[position]}  ▾",15f,true,Color.RED).apply{gravity=Gravity.CENTER_VERTICAL};override fun getDropDownView(position:Int,convertView:View?,parent:ViewGroup):View=text(TimeMath.names[position],15f,true,Color.RED).apply{setBackgroundColor(Color.BLACK);setPadding(dp(14),dp(13),dp(14),dp(13))}};spinner.setSelection(period);spinner.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{override fun onNothingSelected(parent:AdapterView<*>?){};override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){if(position!=period){captureName();period=position;level=level.coerceAtMost(TimeMath.maxLevel(period,radix));render()}}};refRow.addView(spinner,LinearLayout.LayoutParams(dp(208),dp(44)));spaced(root,refRow,13)
val binary=smallButton(if(radix==2)"● DYADIC   ÷2" else "DYADIC   ÷2"){captureName();if(radix!=2){radix=2;level=level.coerceAtMost(TimeMath.maxLevel(period,radix));render()}};val ternary=smallButton(if(radix==3)"● TRIADIC   ÷3" else "TRIADIC   ÷3"){captureName();if(radix!=3){radix=3;level=level.coerceAtMost(TimeMath.maxLevel(period,radix));render()}};spaced(root,group(binary,ternary),7)
val durationBar=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(3),dp(8),dp(3),dp(6))};fractionView=text("${TimeMath.names[period]}  ·  ${TimeMath.fraction(radix,level)}",12f,true,accent).apply{letterSpacing=0.03f};durationView=text(TimeMath.durationLabel(TimeMath.durationNs(period,radix,level)),26f,true).apply{setPadding(dp(2),0,dp(2),0)};durationBar.addView(fractionView!!);durationBar.addView(durationView!!);spaced(root,durationBar,7)
val rulerHeader=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL};rulerHeader.addView(text("FRACTION RULER",11f,true,subdued).apply{letterSpacing=0.06f},LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));rulerHeader.addView(text("DRAG OR TAP",11f,false,subdued));spaced(root,rulerHeader,2)
val ruler=RulerView(this,radix){_,n->level=n;durationView?.text=TimeMath.durationLabel(TimeMath.durationNs(period,radix,level));fractionView?.text="${TimeMath.names[period]}  ·  ${TimeMath.fraction(radix,level)}"};ruler.period=period;ruler.chosenRadix=radix;ruler.chosenLevel=level;root.addView(ruler,LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,dp(224)).apply{topMargin=dp(5)})
val nameRow=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL};nameRow.addView(text("NAME",11f,true,subdued).apply{letterSpacing=0.06f},LinearLayout.LayoutParams(dp(72),LinearLayout.LayoutParams.WRAP_CONTENT));nameField=EditText(this).apply{setText(name);hint="Optional preset name";setSingleLine(true);textSize=15f;setTextColor(Color.RED);setHintTextColor(subdued);setPadding(dp(2),dp(6),dp(2),dp(6));inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_DONE};nameRow.addView(nameField!!,LinearLayout.LayoutParams(0,dp(45),1f));spaced(root,nameRow,14)
section(root,"ON EXPIRATION")
spaced(root,group(effectButton("AUDIO",TimerEffectsNative.AUDIO),effectButton("VIBRATION",TimerEffectsNative.VIBRATION)),6)
spaced(root,effectButton("NOTIFICATION",TimerEffectsNative.NOTIFICATION),6)
if(effects and TimerEffectsNative.NOTIFICATION!=0){
    spaced(root,effectButton("AUTO-REPEAT",TimerEffectsNative.REPEAT),6)
    if(!TimerNotifications.available(this))spaced(root,smallButton("ENABLE SILENT NOTIFICATIONS"){startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))},6)
}
if(effects and TimerEffectsNative.AUDIO!=0){
val audioRow=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;background=shape(surface,Color.RED);setPadding(dp(10),dp(7),dp(8),dp(7))};val audioInfo=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};audioInfo.addView(text("AUDIO FILE",11f,true,subdued).apply{letterSpacing=0.04f});audioInfo.addView(text(if(file.isEmpty())"No file selected" else file,13f,false,if(file.isEmpty())subdued else Color.RED).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.MIDDLE});audioRow.addView(audioInfo,LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));audioRow.addView(smallButton(if(file.isEmpty())"CHOOSE" else "CHANGE"){chooseFile()},LinearLayout.LayoutParams(dp(83),dp(37)).apply{leftMargin=dp(7)});if(file.isNotEmpty()){audioRow.addView(smallButton("×"){captureName();selectionValidation.cancel();uri="";file="";render()}.apply{contentDescription="Clear alarm audio"},LinearLayout.LayoutParams(dp(36),dp(37)).apply{leftMargin=dp(5)})};spaced(root,audioRow,13)
if(file.isNotEmpty()){val test=smallButton("▶ TEST AUDIO"){testAudio()};val stop=smallButton("STOP AUDIO"){startService(Intent(this,PlaybackService::class.java).setAction("STOP"))};spaced(root,group(test,stop),6)}
}
val start=button("START TIMER",true){captureName();createRun(currentPreset())};val save=button(if(editId>0)"UPDATE PRESET" else "SAVE PRESET"){savePreset()};spaced(root,group(start,save),14)
spaced(root,text("Countdown begins when Start is pressed.",11f,false,subdued),6)}
private fun modal(title:String,fill:(Dialog,LinearLayout)->Unit):Dialog{val dialog=Dialog(this);val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=shape(Color.BLACK,Color.RED);setPadding(dp(17),dp(14),dp(17),dp(16))};panel.addView(text(title,19f,true,Color.RED).apply{maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END;setPadding(dp(3),dp(2),dp(3),dp(8))});fill(dialog,panel);dialog.setContentView(panel);dialog.window?.setBackgroundDrawableResource(android.R.color.transparent);dialog.show();dialog.window?.setLayout((resources.displayMetrics.widthPixels-dp(44)).coerceAtLeast(dp(210)),WindowManager.LayoutParams.WRAP_CONTENT);return dialog}
private fun modalItem(title:String,action:()->Unit):TextView=text(title,15f,true,Color.RED).apply{gravity=Gravity.CENTER_VERTICAL;minHeight=dp(48);setPadding(dp(14),dp(10),dp(14),dp(10));background=shape(Color.BLACK,Color.RED);isClickable=true;isFocusable=true;setOnClickListener{action()}}
private fun testAudio(){captureName();if(uri.isEmpty()){note("Select an audio file first");return};try{val i=Intent(this,PlaybackService::class.java).setAction("PREVIEW").putExtra("uri",uri).putExtra("file",file).putExtra("name",name.ifBlank{"Audio test"});startForegroundService(i);note("Audio test started; STOP AUDIO to end it")}catch(ex:Exception){AudioDiagnostics.event(this,"Audio test could not launch: ${ex.javaClass.simpleName}: ${ex.message}");note("Could not start audio test: ${ex.message}")}}
@Suppress("DEPRECATION")
private fun diagnosticsReport(): String {
    val info = packageManager.getPackageInfo(packageName, 0)
    val runs = TimerStore(this).use { it.activeRuns() }
    return buildString {
        append("Temporal Fractions diagnostics\n")
        append("Application ID: ").append(packageName).append('\n')
        append("Version: ").append(info.versionName).append('\n')
        append("versionCode: ").append(info.longVersionCode).append('\n')
        append("Source revision: ").append(BuildInfo.SOURCE_REVISION).append('\n')
        append("Current UTC: ").append(java.time.Instant.now()).append('\n')
        append("Activity source: ").append(SOURCE_ID).append('\n')
        append("Exact alarm permission: ").append(TimerScheduler.authorized(this@MainActivity)).append('\n')
        append("Silent textual notifications available: ").append(TimerNotifications.available(this@MainActivity)).append('\n')
        append("Outstanding textual notices: ").append(TimerStore(this@MainActivity).use{it.notices().size}).append('\n')
        append("Active timers: ").append(runs.size).append('\n')
        for (run in runs) {
            val remaining = TimerScheduler.remaining(this@MainActivity, run)
            append("Run ").append(run.id).append(" · ").append(run.state)
                .append(" · effects ").append(run.effects)
                .append(" · generation ").append(run.generation)
                .append(" · boot ").append(run.bootCount)
                .append(" · remaining ms ").append(remaining?.toString() ?: "uncertain")
                .append(" · ").append(run.detail).append('\n')
            append(run.name).append(" @ ").append(TimeMath.fireTimestamp(run.deadlineWall)).append(" Local\n")
        }
        append('\n').append(AudioDiagnostics.report(this@MainActivity))
    }
}
private fun showDiagnostics() {
    modal("Diagnostics") { dialog, panel ->
        val display = text(diagnosticsReport(), 12f, false, Color.RED).apply { setTextIsSelectable(true) }
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(display) }
        spaced(panel, scroll, 8)
        scroll.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(310)).apply { topMargin = dp(8) }
        val refresh = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                display.text = diagnosticsReport()
                handler.postDelayed(this, 1000)
            }
        }
        dialog.setOnDismissListener { handler.removeCallbacks(refresh) }
        handler.postDelayed(refresh, 1000)
        spaced(panel, group(smallButton("COPY") {
            val cb = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cb.setPrimaryClip(ClipData.newPlainText("Temporal Fractions diagnostics", diagnosticsReport()))
            note("Diagnostics copied")
        }, smallButton("CLOSE") { dialog.dismiss() }), 12)
        for ((label, action) in DiagnosticsActions.entries) {
            spaced(panel, smallButton(label) { dialog.dismiss(); action(this) }, 8)
        }
    }
}
private fun presetMenu(p:Preset){modal(p.name){dialog,panel->spaced(panel,modalItem("DUPLICATE PRESET"){dialog.dismiss();TimerStore(this).use{it.savePreset(p.copy(id=0L,name="${p.name} copy"))};render()},8);spaced(panel,modalItem("DELETE PRESET"){dialog.dismiss();confirmDelete(p)},8)}}
private fun confirmDelete(p:Preset){modal("Delete ${p.name}?"){dialog,panel->spaced(panel,text("Running countdowns will not be canceled.",13f,false,Color.RED),5);spaced(panel,group(smallButton("CANCEL"){dialog.dismiss()},smallButton("DELETE"){dialog.dismiss();TimerStore(this).use{it.deletePreset(p.id)};render()}),15)}}
private fun updateRuns(runs:List<TimerRun>){val container=activeContainer?:return;container.removeAllViews();runs.forEach{r->val remain=TimerScheduler.remaining(this,r);val seconds=maxOf(0L,(remain?:0L)/1000L);val panel=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;background=shape(surface,Color.RED);setPadding(dp(12),dp(10),dp(9),dp(10))};val info=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};info.addView(text(r.name,14f,true).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END});info.addView(text(if(remain==null)"Time uncertain" else "${seconds/86400}d ${seconds/3600%24}h ${seconds/60%60}m ${seconds%60}s",21f,true,accent));if(r.state!="armed")info.addView(text(r.detail,12f,true,accent));info.addView(text("${TimeMath.names[r.period]} · ${TimeMath.fraction(r.radix,r.level)}",11f,false,subdued));info.addView(text(if(remain==null)"Deadline not verified" else "@ ${TimeMath.fireTimestamp(r.deadlineWall)} Local",12f,true,accent).apply{setSingleLine(true);setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_SP)});panel.addView(info,LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));panel.addView(smallButton("CANCEL"){TimerScheduler.cancel(this,r);render()},LinearLayout.LayoutParams(dp(70),dp(36)).apply{leftMargin=dp(8)});spaced(container,panel,8)}}
private fun savePreset(){captureName();try{TimerStore(this).use{it.savePreset(currentPreset())};note("Preset saved");selectionValidation.cancel();editor=false;nameField=null;render()}catch(ex:Exception){note("Cannot save: ${ex.message}")}}
private fun createRun(p:Preset){if(!TimerEffectsNative.valid(p.effects)){note("Select at least one delivery effect");return};if(p.effects and TimerEffectsNative.NOTIFICATION!=0&&!TimerNotifications.available(this)){note("Enable silent Timer notifications in Android settings first");return};if(p.effects and TimerEffectsNative.AUDIO!=0&&p.uri.isEmpty()){note("Select an audio file first");return};if(!TimerScheduler.authorized(this)){note("Grant exact-alarm permission first");return};try{val boot=TimerScheduler.bootCount(this);if(boot<0){note("Cannot establish the current boot identity");return};val r=TimerStore(this).use{it.createRun(p,System.currentTimeMillis(),SystemClock.elapsedRealtime(),boot)};try{val status=TimerScheduler.arm(this,r);note(status);selectionValidation.cancel();editor=false;nameField=null}catch(ex:Exception){note("Alarm recovery required: ${ex.message}");selectionValidation.cancel();editor=false;nameField=null};render()}catch(ex:Exception){note("Cannot start timer: ${ex.message}")}}
private fun chooseFile(){captureName();selectionValidation.cancel();val i=Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);startActivityForResult(i,REQUEST_FILE)}
@Deprecated("Legacy activity result avoids AndroidX")
override fun onActivityResult(request:Int,result:Int,data:Intent?){
    super.onActivityResult(request,result,data)
    if(request!=REQUEST_FILE||result!=RESULT_OK||!editor)return
    val u=data?.data?:return
    note("Checking audio compatibility…")
    val started=selectionValidation.start(this,u){outcome->
        if(editor&&!isFinishing&&!isDestroyed){
            captureName()
            val selected=outcome.value
            if(selected!=null){
                uri=selected.uri;file=selected.file
                note("Audio selected: $file")
            }else note("Unsupported or inaccessible audio: ${outcome.failure?.message?:"Media preparation failed"}")
            render()
        }
    }
    if(!started)note("Previous audio check is still cleaning up; try again after it returns")
}
}
