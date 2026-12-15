package com.pocket.assistant.core

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.view.KeyEvent
import com.pocket.assistant.hidden.HiddenPlayResult
import com.pocket.assistant.hidden.HiddenScreenBridge
import java.util.Calendar

/**
 * Runs one Command with normal Android intents. Every call returns a short
 * line that the app shows to the user.
 *
 * Gmail calls and music playback can block, so the view model runs them on
 * a background thread.
 */
class CommandRunner(
    private val context: Context,
    private val notes: NoteStore
) {

    var settings: AppSettings = AppSettings.load(context)

    /** The newest emails from the last read. Mark, delete and reply use it. */
    private var lastMails: List<Mail> = emptyList()

    fun describe(command: Command): String = when (command) {
        is Command.Call -> "Call ${command.target}?"
        is Command.Message ->
            if (command.text.isBlank()) "Open a message to ${command.target}?"
            else "Send \"${command.text}\" to ${command.target}?"
        is Command.Alarm -> "Set an alarm for ${time(command.hour, command.minute)}?"
        is Command.Timer -> "Start a ${command.minutes} minute timer?"
        is Command.Event -> "Add \"${command.title}\" to the calendar at ${time(command.hour, command.minute)}?"
        is Command.Note -> "Save this note: ${command.text}"
        is Command.Ask -> "Ask the model: ${command.question}"
        is Command.OpenApp -> "Open ${command.name}?"
        is Command.Torch -> if (command.on) "Turn on the flashlight?" else "Turn off the flashlight?"
        Command.Battery -> "Check the battery?"
        is Command.Play -> describePlay(command)
        Command.MusicPause -> "Pause the music?"
        Command.MusicResume -> "Play the music again?"
        Command.MusicNext -> "Go to the next song?"
        Command.MusicPrevious -> "Go to the previous song?"
        Command.MusicStop -> "Stop the music?"
        is Command.Mail -> if (command.unreadOnly) "Read unread email?" else "Read email?"
        is Command.MailMark -> {
            val picked = pickMails(command.target)
            val word = if (command.read) "read" else "not read"
            if (picked.isEmpty()) "Mark email as $word? Read your email first to pick it."
            else "Mark ${picked.size} email${if (picked.size == 1) "" else "s"} as $word: ${subjects(picked)}"
        }
        is Command.MailDelete -> {
            val picked = pickMails(command.target)
            if (picked.isEmpty()) "Delete email? Read your email first to pick it."
            else "Move ${picked.size} email${if (picked.size == 1) "" else "s"} to Trash: ${subjects(picked)}"
        }
        is Command.Email ->
            if (command.text.isBlank()) "Send an email to ${command.to}?"
            else "Send an email to ${command.to} with text: \"${command.text}\"?"
        is Command.Reply -> "Send a reply to the newest email with text: \"${command.text}\"?"
    }

    fun run(command: Command): String = try {
        when (command) {
            is Command.Call -> call(command.target)
            is Command.Message -> message(command.target, command.text)
            is Command.Alarm -> alarm(command.hour, command.minute)
            is Command.Timer -> timer(command.minutes)
            is Command.Event -> event(command.title, command.hour, command.minute)
            is Command.Note -> {
                notes.add(command.text)
                "Note saved."
            }
            is Command.Ask -> "Ask is handled by the model."
            is Command.OpenApp -> openApp(command.name)
            is Command.Torch -> torch(command.on)
            Command.Battery -> battery()
            is Command.Play -> playMusic(command)
            Command.MusicPause -> musicKey(KeyEvent.KEYCODE_MEDIA_PAUSE, "Paused.")
            Command.MusicResume -> musicKey(KeyEvent.KEYCODE_MEDIA_PLAY, "Playing.")
            Command.MusicNext -> musicKey(KeyEvent.KEYCODE_MEDIA_NEXT, "Next song.")
            Command.MusicPrevious -> musicKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Previous song.")
            Command.MusicStop -> musicKey(KeyEvent.KEYCODE_MEDIA_PAUSE, "Music stopped.")
            is Command.Mail -> readMail(command.unreadOnly)
            is Command.MailMark -> markMail(command.read, command.target)
            is Command.MailDelete -> deleteMail(command.target)
            is Command.Email -> sendEmail(command.to, command.text)
            is Command.Reply -> reply(command.text)
        }
    } catch (e: SecurityException) {
        "I need permission for that. Allow it in the app settings."
    } catch (e: Exception) {
        when (command) {
            is Command.Mail, is Command.MailMark, is Command.MailDelete, is Command.Email, is Command.Reply ->
                e.message?.takeIf { it.isNotBlank() } ?: "Gmail did not answer."
            else -> "Failed: ${e.message ?: "unknown error"}"
        }
    }

    // ---------- phone commands ----------

    private fun call(target: String): String {
        val number = number(target) ?: return "I could not find $target in your contacts."
        val uri = Uri.parse("tel:" + Uri.encode(number))
        return try {
            context.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Calling $target."
        } catch (e: SecurityException) {
            context.startActivity(Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Calling needs permission, so I opened the dialer for $target."
        } catch (e: ActivityNotFoundException) {
            "No phone app found."
        }
    }

    private fun message(target: String, text: String): String {
        val number = number(target) ?: return "I could not find $target in your contacts."
        val uri = Uri.parse("smsto:" + Uri.encode(number))
        val intent = Intent(Intent.ACTION_SENDTO, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (text.isNotBlank()) intent.putExtra("sms_body", text)
        context.startActivity(intent)
        return "Opened a message to $target."
    }

    private fun number(target: String): String? {
        val digits = target.filter { it.isDigit() || it == '+' }
        if (digits.length >= 3) return digits
        val uri = Uri.withAppendedPath(
            ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI,
            Uri.encode(target)
        )
        context.contentResolver.query(
            uri,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)?.replace(" ", "")
        }
        return null
    }

    private fun alarm(hour: Int, minute: Int): String {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "Alarm set for ${time(hour, minute)}."
    }

    private fun timer(minutes: Int): String {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, minutes * 60)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "Timer started for $minutes minutes."
    }

    private fun event(title: String, hour: Int, minute: Int): String {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        if (cal.timeInMillis < System.currentTimeMillis()) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        val begin = cal.timeInMillis
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin + 60 * 60 * 1000)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "I opened the calendar for \"$title\" at ${time(hour, minute)}."
    }

    private fun openApp(name: String): String {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(main, 0)
        val wanted = name.lowercase()
        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase().contains(wanted)
        } ?: return "No app called $name."
        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return "I cannot open $name."
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opened ${match.loadLabel(pm)}."
    }

    private fun torch(on: Boolean): String {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = manager.cameraIdList.firstOrNull { camera ->
            manager.getCameraCharacteristics(camera)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "This phone has no flashlight I can use."
        manager.setTorchMode(id, on)
        return if (on) "Flashlight on." else "Flashlight off."
    }

    @Suppress("DEPRECATION")
    private fun battery(): String {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return "Battery is $level percent."
    }

    private fun time(hour: Int, minute: Int): String {
        val h = if (hour % 12 == 0) 12 else hour % 12
        val suffix = if (hour < 12) "am" else "pm"
        return if (minute == 0) "$h $suffix" else "$h:%02d $suffix".format(minute)
    }

    // ---------- music ----------

    private fun describePlay(command: Command.Play): String {
        if (command.title.isNotBlank()) {
            val by = if (command.artist.isNotBlank()) " by ${command.artist}" else ""
            return "Play \"${command.title}\"$by?"
        }
        return if (command.query.isBlank()) "Play music?" else "Play \"${command.query}\"?"
    }

    private fun playMusic(command: Command.Play): String {
        var note = ""
        val app: MusicLauncher.MusicApp
        if (command.app.isNotBlank()) {
            // The user named a music app. Use it, not the default app.
            val wanted = MusicLauncher.byName(command.app)
            when {
                wanted == null -> {
                    app = MusicLauncher.resolve(context, settings.musicApp)
                    note = "I did not know the app \"${command.app}\", so I used ${app.label}. "
                }
                MusicLauncher.isInstalled(context, wanted) -> app = wanted
                wanted.key == "youtube" &&
                    MusicLauncher.isInstalled(context, MusicLauncher.byKey("ytmusic")) -> {
                    app = MusicLauncher.byKey("ytmusic")
                    note = "YouTube is not on this phone, so I used YouTube Music. "
                }
                else -> return "${wanted.label} is not on this phone. " +
                    "I did not play it. Pick another music app in Settings."
            }
        } else {
            app = MusicLauncher.resolve(context, settings.musicApp)
        }
        if (app.key == "this") return note + playLocal(command)
        val pick = SongPicker.pick(command.query)
        val title: String
        val artist: String
        if (command.title.isNotBlank()) {
            title = command.title
            artist = command.artist
        } else {
            title = if (pick.song != null) {
                pick.title
            } else {
                command.query.trim().replaceFirstChar { it.uppercase() }.ifBlank { "music" }
            }
            artist = pick.artist
        }
        if (app.key == "spotify" && settings.hiddenScreen) {
            when (val hidden = HiddenScreenBridge.playSpotify(context, title, artist)) {
                HiddenPlayResult.Played -> {
                    val by = if (artist.isNotBlank()) " by $artist" else ""
                    return note + "Playing \"$title\"$by on Spotify in the hidden screen."
                }
                else -> {
                    val visible = MusicLauncher.play(context, app, title, artist)
                    if (visible == MusicLauncher.PlayResult.FAILED) {
                        return note + "Spotify did not open. Pick another music app in Settings."
                    }
                    val message = when (hidden) {
                        HiddenPlayResult.NotConnected ->
                            "Wireless debugging is off, so I opened Spotify and searched for \"$title\". " +
                                "Tap the first result to play it."
                        HiddenPlayResult.SpotifyOnMain ->
                            "Spotify is open on your screen, so I opened the search on it. " +
                                "Tap the first result to play it."
                        else ->
                            "I could not tap the first song on the hidden screen. I opened the search in Spotify. " +
                                "Tap the first result to play it."
                    }
                    return note + message
                }
            }
        }
        val result = when (MusicLauncher.play(context, app, title, artist)) {
            MusicLauncher.PlayResult.FAILED ->
                "${app.label} did not open. Pick another music app in Settings."
            MusicLauncher.PlayResult.SEARCHED -> {
                val item = if (app.key == "youtube") "video" else "result"
                "I opened ${app.label} and searched for \"$title\". " +
                    "Tap the first $item to play it."
            }
            MusicLauncher.PlayResult.PLAYED -> when {
                command.title.isNotBlank() && artist.isNotBlank() ->
                    "Playing \"$title\" by $artist on ${app.label}."
                command.title.isNotBlank() -> "Playing \"$title\" on ${app.label}."
                pick.song != null && pick.mood != null ->
                    "Here is a ${pick.mood} song: $title by $artist, on ${app.label}."
                pick.song != null -> "Playing $title by $artist on ${app.label}."
                else -> "I started \"$title\" on ${app.label}."
            }
        }
        return note + result
    }

    private fun playLocal(command: Command.Play): String {
        if (!MusicPlayer.hasPermission(context)) {
            return "Allow music access for the app, then try again."
        }
        val all = MusicPlayer.tracks(context)
        if (all.isEmpty()) return "I found no music on this phone."
        val words = if (command.title.isNotBlank()) {
            listOf(command.title, command.artist).filter { it.isNotBlank() }.joinToString(" ")
        } else {
            command.query
        }
        val any = SongPicker.isAnyMusic(command.query) && command.title.isBlank()
        var songs = if (any) all else SongPicker.match(all, words)
        if (songs.isEmpty() && !any && words != command.query) {
            songs = SongPicker.match(all, command.query)
        }
        if (songs.isEmpty()) return "I found no song for \"$words\"."
        if (!any) songs = songs.take(1)
        if (!MusicPlayer.play(context, songs, 0)) return "The phone cannot play that file."
        val track = MusicPlayer.current
        return if (track != null) "Playing ${track.label}." else "Playing."
    }

    private fun musicKey(keyCode: Int, text: String): String {
        val app = MusicLauncher.resolve(context, settings.musicApp)
        if (app.key == "this") {
            when (keyCode) {
                KeyEvent.KEYCODE_MEDIA_PAUSE -> MusicPlayer.pause()
                KeyEvent.KEYCODE_MEDIA_PLAY -> MusicPlayer.resume()
                KeyEvent.KEYCODE_MEDIA_NEXT -> MusicPlayer.next(context)
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> MusicPlayer.previous(context)
            }
            return text
        }
        MusicLauncher.sendKey(context, keyCode)
        return text
    }

    // ---------- Gmail ----------

    private fun gmail(): GmailClient {
        val s = settings
        if (!s.gmailReady) {
            throw IllegalStateException("Add your Gmail address and app password in the Settings tab first.")
        }
        return GmailClient(s.gmailUser, s.gmailPassword)
    }

    private fun pickMails(target: MailTarget): List<Mail> = when (target) {
        MailTarget.All -> lastMails
        MailTarget.Latest -> lastMails.take(1)
        is MailTarget.Index -> listOfNotNull(lastMails.getOrNull(target.number - 1))
        is MailTarget.Person -> {
            val name = target.name.lowercase()
            lastMails.filter { mail -> name.isNotEmpty() && mail.from.lowercase().contains(name) }
        }
    }

    private fun subjects(mails: List<Mail>): String =
        mails.joinToString("; ") { "\"${it.subject}\" from ${it.from}" }.take(200)

    private fun readMail(unreadOnly: Boolean): String {
        val mails = gmail().fetchRecent(settings.mailCount, unreadOnly)
        lastMails = mails
        if (mails.isEmpty()) {
            return if (unreadOnly) "You have no unread email." else "Your inbox is empty."
        }
        val out = StringBuilder(if (unreadOnly) "Unread email:" else "Newest email:")
        mails.forEachIndexed { index, mail ->
            out.append("\n").append(index + 1).append(". ")
            if (mail.unread) out.append("(new) ")
            out.append("From: ").append(mail.from)
            out.append("\n   Subject: ").append(mail.subject)
            if (mail.preview.isNotBlank()) {
                out.append("\n   ").append(mail.preview.replace(Regex("\\s+"), " ").take(100))
            }
        }
        return out.toString()
    }

    private fun markMail(read: Boolean, target: MailTarget): String {
        if (lastMails.isEmpty()) return "Read your email first. Say: check my email."
        val picked = pickMails(target)
        if (picked.isEmpty()) return "I found no email for that."
        val client = gmail()
        for (mail in picked) {
            if (read) client.markRead(mail.uid) else client.markUnread(mail.uid)
        }
        val ids = picked.map { it.uid }.toSet()
        lastMails = lastMails.map { if (it.uid in ids) it.copy(unread = !read) else it }
        val word = if (read) "read" else "not read"
        return if (picked.size == 1) "Marked it as $word."
        else "Marked ${picked.size} emails as $word."
    }

    private fun deleteMail(target: MailTarget): String {
        if (lastMails.isEmpty()) return "Read your email first. Say: check my email."
        val picked = pickMails(target)
        if (picked.isEmpty()) return "I found no email for that."
        val client = gmail()
        for (mail in picked) client.trash(mail.uid)
        val ids = picked.map { it.uid }.toSet()
        lastMails = lastMails.filter { it.uid !in ids }
        return if (picked.size == 1) "Moved the email to Trash."
        else "Moved ${picked.size} emails to Trash."
    }

    private fun sendEmail(
        to: String,
        text: String,
        subject: String? = null,
        inReplyTo: String? = null
    ): String {
        val address = to.trim()
        if (!address.contains('@')) {
            return "That is not an email address. Use a full address, like anna@example.com."
        }
        val body = text.trim()
        if (body.isEmpty()) {
            return "Add what to say. For example: email anna@example.com saying I am late."
        }
        val cleanSubject = subject?.trim().orEmpty().ifEmpty {
            body.replace(Regex("\\s+"), " ").take(60)
        }
        gmail().send(address, cleanSubject, body, inReplyTo)
        return "Email sent to $address."
    }

    private fun reply(text: String): String {
        if (text.isBlank()) return "Add what to say. For example: reply saying I will come at 5."
        val mails = if (lastMails.isEmpty()) gmail().fetchRecent(1) else lastMails
        lastMails = mails
        val mail = mails.firstOrNull() ?: return "There is no email to reply to."
        val to = addressOf(mail.from)
        return sendEmail(to, text, "Re: ${mail.subject}", mail.messageId)
    }

    private fun addressOf(from: String): String =
        Regex("<([^>]+)>").find(from)?.groupValues?.get(1) ?: from.trim()
}
