package com.pocket.assistant.core

import android.content.Context
import com.pocket.assistant.hidden.HiddenScreenBridge
import com.pocket.assistant.hidden.LaunchOutcome
import com.pocket.assistant.hidden.UiNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Runs a multi-step task in an app on the hidden screen. It reads the screen,
 * asks the model for the next tap or text, does it, and repeats. The main
 * screen is not used.
 */
class ScreenTaskRunner(private val context: Context) {

    suspend fun run(
        appLabel: String,
        packageName: String,
        task: String,
        ask: suspend (String) -> String
    ): String {
        if (!HiddenScreenBridge.connected()) {
            return "Connect the hidden screen in Settings first. It needs Wireless debugging."
        }
        val openResult = withContext(Dispatchers.IO) { HiddenScreenBridge.openHiddenDetailed(context) }
        val display = openResult.display
            ?: return openResult.error ?: "I could not open the hidden screen."
        val launch = withContext(Dispatchers.IO) {
            HiddenScreenBridge.launchHiddenDetailed(
                context, display, packageName, "android.intent.action.MAIN", "", emptyMap()
            )
        }
        when (launch.outcome) {
            LaunchOutcome.IN_USE ->
                return "$appLabel is open on your phone screen. Close it, then try again."
            LaunchOutcome.FAILED ->
                return "I could not open $appLabel on the hidden screen. ${launch.detail ?: "Android did not provide a reason."}"
            LaunchOutcome.OK -> {}
        }
        withContext(Dispatchers.IO) { Thread.sleep(1200) }
        var last = ""
        var invalid = 0
        val maxSteps = 8
        for (step in 1..maxSteps) {
            var nodes: List<UiNode>? = null
            var elements = emptyList<ScreenElement>()
            for (wait in 0 until 5) {
                nodes = withContext(Dispatchers.IO) { HiddenScreenBridge.dumpHidden(context, display) }
                if (nodes != null) {
                    elements = ScreenAgent.elements(nodes, display.width, display.height)
                    if (elements.isNotEmpty() || step > 1) break
                }
                withContext(Dispatchers.IO) { Thread.sleep(800) }
            }
            if (nodes == null) return "I could not read the hidden screen."
            val prompt = ScreenAgent.prompt(appLabel, task, step, maxSteps, elements, last)
            val raw = try {
                ask(prompt)
            } catch (error: Exception) {
                return "The model did not answer: ${error.message ?: "unknown error"}"
            }
            val fields = RouterReply.parse(raw)
            val action = if (fields == null) ScreenAction.Invalid else ScreenAgent.action(fields, elements)
            when (action) {
                is ScreenAction.Done -> return action.say
                is ScreenAction.Tap -> {
                    val ok = withContext(Dispatchers.IO) {
                        HiddenScreenBridge.tapHidden(context, display, action.x, action.y)
                    }
                    last = if (ok) "tapped an element" else "the tap failed"
                    invalid = if (ok) 0 else invalid + 1
                    withContext(Dispatchers.IO) { Thread.sleep(900) }
                }
                is ScreenAction.Type -> {
                    val ok = withContext(Dispatchers.IO) {
                        HiddenScreenBridge.typeHidden(context, display, action.text)
                    }
                    last = if (ok) "typed the text" else "typing failed"
                    invalid = if (ok) 0 else invalid + 1
                    withContext(Dispatchers.IO) { Thread.sleep(700) }
                }
                is ScreenAction.Key -> {
                    val ok = withContext(Dispatchers.IO) {
                        HiddenScreenBridge.keyHidden(context, display, action.name)
                    }
                    last = if (ok) "pressed ${action.name}" else "the key failed"
                    invalid = if (ok) 0 else invalid + 1
                    withContext(Dispatchers.IO) { Thread.sleep(700) }
                }
                ScreenAction.Invalid -> {
                    invalid++
                    last = "the last answer was not a clear action"
                    if (invalid >= 3) return "I stopped because the model gave no useful action."
                }
            }
        }
        return "I could not finish \"$task\" in $maxSteps steps. Try again, or say it in other words."
    }
}
