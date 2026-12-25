package com.pocket.assistant.core
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale
class VoiceOutput(context: Context) {
 val speaking=MutableStateFlow(false)
 private var ready=false;private var enabled=false;private var consumed=0;private var sequence=0
 private var engine: TextToSpeech?=null
 init {
  engine=TextToSpeech(context) { status -> val t=engine
   if(status==TextToSpeech.SUCCESS && t!=null) {
    val v=t.voices?.firstOrNull { !it.isNetworkConnectionRequired && it.locale.language==Locale.getDefault().language }
     ?:t.voices?.firstOrNull { !it.isNetworkConnectionRequired && it.locale.language=="en" }
    if(v!=null){t.voice=v;ready=true}
   }
  }
  engine?.setOnUtteranceProgressListener(object: UtteranceProgressListener(){
   override fun onStart(id:String?){speaking.value=true}
   override fun onDone(id:String?){speaking.value=false}
   @Deprecated("Android callback") override fun onError(id:String?){speaking.value=false}
  })
 }
 fun enabled(value:Boolean){enabled=value;if(!value)stop()}
 fun speed(value:Float){engine?.setSpeechRate(value.coerceIn(0.5f,1.5f))}
 fun begin(){stop();consumed=0}
 fun feed(text:String,finish:Boolean=false){
  if(!enabled||!ready||text.length<consumed)return
  val pending=text.substring(consumed)
  val end=if(finish)pending.length else Regex("[.!?]\\s+").findAll(pending).lastOrNull()?.range?.last?.plus(1)?:0
  if(end>0){consumed+=end;val say=pending.take(end).replace(Regex("[`*_#]"),"").trim()
   if(say.isNotBlank())engine?.speak(say,TextToSpeech.QUEUE_ADD,null,"jarvis-${++sequence}")
  }
 }
 fun cue(success:Boolean=true){if(!enabled)return;val t=ToneGenerator(AudioManager.STREAM_NOTIFICATION,25)
  t.startTone(if(success)ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK,100)
  android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({t.release()},200)
 }
 fun stop(){engine?.stop();speaking.value=false}
 fun close(){stop();engine?.shutdown()}
}
