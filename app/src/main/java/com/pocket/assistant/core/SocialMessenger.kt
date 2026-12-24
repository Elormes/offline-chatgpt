package com.pocket.assistant.core
import android.content.Context
import com.pocket.assistant.notifications.NotificationStore
import com.pocket.assistant.notifications.ReplyResult
import com.pocket.assistant.access.JarvisAccessibilityService
data class MessageDraft(val platform:String,val recipient:String,val text:String,val packageName:String)
class SocialMessenger(private val context:Context){
 fun draft(platform:String,name:String,text:String):MessageDraft{
  require(text.isNotBlank()&&name.isNotBlank())
  val pkg=when(platform.lowercase()){"instagram"->"com.instagram.android";"tiktok"->AppFinder.installedPackage(context,listOf("com.zhiliaoapp.musically","com.ss.android.ugc.trill"))?:"com.zhiliaoapp.musically";"whatsapp"->"com.whatsapp";else->error("Choose Instagram, TikTok or WhatsApp.")}
  return MessageDraft(platform,ContactDirectory(context).resolve(name,platform)?.handle?:name,text,pkg)
 }
 fun send(d:MessageDraft,approved:Boolean):String{
  if(!approved)return "Approval required."
  val matches=NotificationStore.active(context).filter{it.pkg==d.packageName&&MessagePolicy.recipientMatches(d.recipient,it.title)}
  if(matches.size>1)return "More than one matching notification. Open the exact chat and reply manually."
  if(matches.size==1){val n=matches.single();when(NotificationStore.replyToNotification(context,n.notificationKey,n.pkg,n.text,n.time,d.text)){
   ReplyResult.Sent->return "Reply submitted to ${d.recipient} via ${d.platform}."
   ReplyResult.Failed->return "Reply failed; no retry because delivery is uncertain."
   else->{}
  }}
  return JarvisAccessibilityService.instance?.prepareMessage(d,approved)?:"No exact reply notification. Enable the screen operator in Settings, then try again."
 }
}
