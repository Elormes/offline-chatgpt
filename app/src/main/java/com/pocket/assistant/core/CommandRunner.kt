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
import java.util.Calendar

/**
 * Runs one Command with normal Android intents. Every call returns a short
 * line that the app shows to the user.
 */
class CommandRunner(
    private val context: Context,
    private val notes: NoteStore
) {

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
        }
    } catch (e: SecurityException) {
        "I need permission for that. Allow it in the app settings."
    } catch (e: Exception) {
        "Failed: ${e.message ?: "unknown error"}"
    }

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
}
