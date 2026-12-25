package com.pocket.assistant.access
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.TextView
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.pocket.assistant.MainActivity
import com.pocket.assistant.core.MessageDraft
import com.pocket.assistant.core.MessagePolicy
class JarvisAccessibilityService:AccessibilityService(),SensorEventListener{
 companion object{var instance:JarvisAccessibilityService?=null;private set}
 private var pending:MessageDraft?=null;private var expires=0L;private var filled=false;private var lastVolume=0L;private var lastShake=0L
 private var snapshot="";private var snapshotAt=0L
 private var overlay:TextView?=null;private val handler=Handler(Looper.getMainLooper());private var sensors:SensorManager?=null
 override fun onServiceConnected(){instance=this;refreshSummon()}
 override fun onAccessibilityEvent(event:AccessibilityEvent?){
  val root=rootInActiveWindow
  if(root!=null && root.packageName?.toString()!=packageName){snapshot=nodes(root).filter{!it.isPassword&&it.isVisibleToUser}.mapNotNull{it.text?.toString()?.takeIf(String::isNotBlank)}.distinct().joinToString("\n").take(4500);snapshotAt=android.os.SystemClock.elapsedRealtime()}
  if(pending!=null)handler.post{advanceMessage()}
 }
 override fun onInterrupt(){cancelMessage()}
 override fun onDestroy(){instance=null;sensors?.unregisterListener(this);removeRing();super.onDestroy()}
 fun prepareMessage(d:MessageDraft,approved:Boolean):String{
  if(!approved)return "Approval required."
  handler.post{pending=d;expires=android.os.SystemClock.elapsedRealtime()+60000;filled=false
   val launch=packageManager.getLaunchIntentForPackage(d.packageName)
   if(launch!=null)startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))else cancelMessage()
   handler.postDelayed({if(android.os.SystemClock.elapsedRealtime()>=expires)cancelMessage()},60100)
  }
  return "Screen backup armed for 60 seconds. Open the exact chat with ${d.recipient} in ${d.platform}. I send only after verifying its header and message box. If hidden, send manually."
 }
 fun cancelMessage(){handler.post{pending=null;filled=false}}
 private fun nodes(root:AccessibilityNodeInfo):List<AccessibilityNodeInfo>{val out=mutableListOf<AccessibilityNodeInfo>()
  fun visit(n:AccessibilityNodeInfo,depth:Int){if(out.size>=160||depth>18)return;out+=n;for(i in 0 until n.childCount)n.getChild(i)?.let{visit(it,depth+1)}}
  visit(root,0);return out
 }
 private fun advanceMessage(){val d=pending?:return;if(android.os.SystemClock.elapsedRealtime()>=expires){cancelMessage();return}
  val root=rootInActiveWindow?:return;val all=nodes(root);val fields=all.filter{it.isEditable&&it.isVisibleToUser&&!it.isPassword}
  val rootBounds=android.graphics.Rect().also{root.getBoundsInScreen(it)}
  val verified=all.any{n->val bounds=android.graphics.Rect().also{n.getBoundsInScreen(it)}; !n.isEditable&&n.isVisibleToUser&&bounds.bottom <= rootBounds.top + rootBounds.height()/4 && (MessagePolicy.recipientMatches(d.recipient,n.text?.toString().orEmpty())||MessagePolicy.recipientMatches(d.recipient,n.contentDescription?.toString().orEmpty()))}
  if(!MessagePolicy.canSend(true,d.packageName,root.packageName?.toString().orEmpty(),verified)||fields.size!=1)return
  val field=fields.single()
  if(!filled){filled=field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,d.text)});return}
  if(field.text?.toString()!=d.text)return
  val sends=all.filter{it.isVisibleToUser&&it.isClickable&&listOf(it.text?.toString(),it.contentDescription?.toString()).any{label->label?.trim()?.equals("Send",true)==true}}
  if(sends.size==1){pending=null;sends.single().performAction(AccessibilityNodeInfo.ACTION_CLICK)}
 }
 fun screenText():String{if(android.os.SystemClock.elapsedRealtime()-snapshotAt>120000 || snapshot.isBlank())return "No recent visible screen. Open an app then summon JARVIS; secure screens are unavailable.";return snapshot}
 fun refreshSummon(){handler.post{val p=getSharedPreferences("jarvis_ui",MODE_PRIVATE);removeRing()
  if(p.getBoolean("floating",false)){val ring=TextView(this).apply{text="◯";textSize=42f;setTextColor(Color.CYAN);contentDescription="Summon JARVIS";setOnClickListener{summon()}}
   val params=WindowManager.LayoutParams(100,100,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,android.graphics.PixelFormat.TRANSLUCENT)
   params.gravity=android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
   (getSystemService(WINDOW_SERVICE) as WindowManager).addView(ring,params);overlay=ring
  }
  sensors?.unregisterListener(this)
  if(p.getBoolean("shake",false)){sensors=getSystemService(SENSOR_SERVICE) as SensorManager;sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let{sensors?.registerListener(this,it,SensorManager.SENSOR_DELAY_NORMAL)}}
 }}
 private fun removeRing(){overlay?.let{runCatching{(getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)}};overlay=null}
 private fun summon(){startActivity(Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))}
 override fun onKeyEvent(e:KeyEvent):Boolean{if(e.action==KeyEvent.ACTION_DOWN&&e.keyCode==KeyEvent.KEYCODE_VOLUME_DOWN&&getSharedPreferences("jarvis_ui",MODE_PRIVATE).getBoolean("volume_summon",false)){
  val now=android.os.SystemClock.elapsedRealtime();if(now-lastVolume in 1..450){summon();lastVolume=0}else lastVolume=now
 };return false}
 override fun onSensorChanged(e:SensorEvent){val magnitude=kotlin.math.sqrt(e.values.take(3).sumOf{(it*it).toDouble()});val now=android.os.SystemClock.elapsedRealtime();if(magnitude>24&&now-lastShake>3000){lastShake=now;summon()}}
 override fun onAccuracyChanged(sensor:Sensor?,accuracy:Int){}
}
