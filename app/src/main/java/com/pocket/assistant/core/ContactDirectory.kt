package com.pocket.assistant.core
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
data class SocialContact(val nickname:String,val platform:String,val handle:String)
class ContactDirectory(context:Context){
 private val prefs=context.getSharedPreferences("jarvis_contacts",Context.MODE_PRIVATE)
 fun list():List<SocialContact> = runCatching{val a=JSONArray(prefs.getString("entries","[]"));(0 until a.length()).map{val o=a.getJSONObject(it);SocialContact(o.getString("nickname"),o.getString("platform"),o.getString("handle"))}}.getOrDefault(emptyList())
 fun save(e:SocialContact){require(e.nickname.isNotBlank()&&e.handle.isNotBlank());require(e.platform.lowercase() in setOf("instagram","tiktok","whatsapp"));write(list().filterNot{it.nickname.equals(e.nickname,true)&&it.platform.equals(e.platform,true)}+e)}
 fun remove(e:SocialContact)=write(list().filterNot{it==e})
 fun resolve(name:String,platform:String)=list().singleOrNull{it.nickname.equals(name.trim(),true)&&it.platform.equals(platform.trim(),true)}
 private fun write(entries:List<SocialContact>){val a=JSONArray();entries.forEach{a.put(JSONObject().put("nickname",it.nickname).put("platform",it.platform).put("handle",it.handle))};prefs.edit().putString("entries",a.toString()).apply()}
}
