package com.pocket.assistant.core

/** One thing the assistant can do. Plain Kotlin: no Android code, so it is easy to test. */
sealed interface Command {
    data class Call(val target: String) : Command
    data class Message(val target: String, val text: String) : Command
    data class Alarm(val hour: Int, val minute: Int) : Command
    data class Timer(val minutes: Int) : Command
    data class Event(val title: String, val hour: Int, val minute: Int) : Command
    data class Note(val text: String) : Command
    data class Ask(val question: String) : Command
    data class OpenApp(val name: String) : Command
    data class Torch(val on: Boolean) : Command
    data object Battery : Command
}
