package com.pocket.assistant.core

/** Which emails an action works on. */
sealed interface MailTarget {
    data object All : MailTarget
    data object Latest : MailTarget
    data class Index(val number: Int) : MailTarget
    data class Person(val name: String) : MailTarget
}

/** Volume buttons in the app. */
enum class VolumeAction { UP, DOWN, MUTE, UNMUTE }

/** Phone keys and screenshot. */
enum class PhoneKey { BACK, HOME, RECENTS, SCREENSHOT }

/** Quick switches that need the shell helper. */
enum class ToggleKind { WIFI, BLUETOOTH, AIRPLANE, DND, ROTATION }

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
    data class OpenTab(val name: String) : Command
    data class OpenScreen(val target: String) : Command
    data class Torch(val on: Boolean) : Command
    data object Battery : Command

    // Phone controls
    data class Volume(val action: VolumeAction) : Command
    data class PhoneKeyAction(val key: PhoneKey) : Command
    data class Toggle(val kind: ToggleKind, val on: Boolean) : Command

    // Music and apps
    data class Play(
        val query: String,
        val title: String = "",
        val artist: String = "",
        val app: String = ""
    ) : Command
    data object MusicPause : Command
    data object MusicResume : Command
    data object MusicNext : Command
    data object MusicPrevious : Command
    data object MusicStop : Command
    data class Search(val app: String, val query: String) : Command

    // Screen and notifications
    data class ScreenQuestion(val question: String) : Command
    data class ScreenTask(val app: String, val task: String) : Command
    data class StartConversation(val app: String, val target: String) : Command
    data object Notifications : Command
    data class NotificationReply(val target: String, val text: String) : Command

    // Gmail
    data class Mail(val unreadOnly: Boolean) : Command
    data class MailMark(val read: Boolean, val target: MailTarget) : Command
    data class MailDelete(val target: MailTarget) : Command
    data class Email(val to: String, val text: String) : Command
    data class Reply(val text: String) : Command
}
