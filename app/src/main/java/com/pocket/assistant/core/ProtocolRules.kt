package com.pocket.assistant.core
object ProtocolRules {
 val names=listOf("Bedtime","Game mode","Stealth")
 fun commands(name:String):List<Command> = when(name.lowercase()){
  "bedtime"->listOf(Command.MusicPause,Command.Volume(VolumeAction.MUTE),Command.OpenScreen("do not disturb"))
  "game mode"->listOf(Command.OpenScreen("do not disturb"),Command.Volume(VolumeAction.UNMUTE))
  "stealth"->listOf(Command.MusicPause,Command.Volume(VolumeAction.MUTE))
  else->emptyList()
 }
 fun preview(name:String):String=when(name.lowercase()){
  "bedtime"->"Pause music, mute media, open Do Not Disturb settings."
  "game mode"->"Open Do Not Disturb settings and unmute media."
  "stealth"->"Pause music and mute media."
  else->"Unknown protocol."
 }
}
