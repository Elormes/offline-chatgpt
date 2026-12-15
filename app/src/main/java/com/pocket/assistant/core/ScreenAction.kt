package com.pocket.assistant.core

import com.pocket.assistant.hidden.UiNode

/** One labeled thing on the hidden screen that the model can choose. */
data class ScreenElement(
    val id: Int,
    val label: String,
    val clickable: Boolean,
    val x: Int,
    val y: Int
)

/** One step of the hidden-screen loop. */
sealed interface ScreenAction {
    data class Tap(val x: Int, val y: Int) : ScreenAction
    data class Type(val text: String) : ScreenAction
    data class Key(val name: String) : ScreenAction
    data class Done(val say: String) : ScreenAction
    data object Invalid : ScreenAction
}

/**
 * Turns the hidden screen's view tree into a short list for the model, and
 * reads the model's next action. Plain Kotlin, so it is easy to test.
 */
object ScreenAgent {

    fun elements(nodes: List<UiNode>, width: Int, height: Int, limit: Int = 45): List<ScreenElement> {
        if (width <= 0 || height <= 0) return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<ScreenElement>()
        for (node in nodes) {
            if (node.right <= node.left || node.bottom <= node.top) continue
            val cx = (node.left + node.right) / 2
            val cy = (node.top + node.bottom) / 2
            if (cx !in 0..width || cy !in 0..height) continue
            val raw = listOf(node.text, node.desc)
                .map { it.replace(Regex("\\s+"), " ").trim() }
                .firstOrNull { it.isNotEmpty() } ?: continue
            val label = raw.take(70)
            val key = "${label.lowercase()}@$cx,$cy"
            if (!seen.add(key)) continue
            out += ScreenElement(out.size, label, node.clickable, cx, cy)
            if (out.size >= limit) break
        }
        return out
    }

    fun prompt(
        appLabel: String,
        task: String,
        step: Int,
        maxSteps: Int,
        elements: List<ScreenElement>,
        last: String = ""
    ): String = buildString {
        appendLine("You control the app \"$appLabel\" on a hidden phone screen for the user.")
        appendLine("Task: \"$task\"")
        appendLine("Step $step of $maxSteps." + if (last.isNotBlank()) " Last action: $last." else "")
        appendLine("Screen elements (id: label [tap]):")
        if (elements.isEmpty()) appendLine("(the screen has no text)")
        for (element in elements) {
            val tap = if (element.clickable) " [tap]" else ""
            appendLine("${element.id}: ${element.label}$tap")
        }
        appendLine("Pick one next action that moves the task forward.")
        appendLine("Answer with one JSON object only:")
        appendLine("{\"action\":\"tap\",\"id\":3}  to tap an element")
        appendLine("{\"action\":\"type\",\"text\":\"words\"}  to type in the focused field")
        appendLine("{\"action\":\"key\",\"name\":\"back\"}  to press back, home, enter, or delete")
        appendLine("{\"action\":\"done\",\"say\":\"short result\"}  when the task is done or cannot be done")
        append("JSON:")
    }

    fun action(fields: Map<String, String>, elements: List<ScreenElement>): ScreenAction {
        val kind = fields["action"]?.trim()?.lowercase().orEmpty()
        return when (kind) {
            "tap", "click", "press" -> {
                val id = (fields["id"] ?: fields["index"] ?: fields["element"])
                    ?.filter { it.isDigit() }?.toIntOrNull()
                if (id != null && id in elements.indices) {
                    val hit = elements[id]
                    return ScreenAction.Tap(hit.x, hit.y)
                }
                val wanted = (fields["text"] ?: fields["label"] ?: fields["name"])
                    ?.replace(Regex("\\s+"), " ")?.trim()?.lowercase().orEmpty()
                if (wanted.isNotEmpty()) {
                    val hit = elements.firstOrNull { it.label.lowercase() == wanted }
                        ?: elements.firstOrNull { it.label.lowercase().contains(wanted) }
                        ?: elements.firstOrNull {
                            it.label.length >= 4 && wanted.contains(it.label.lowercase())
                        }
                    if (hit != null) return ScreenAction.Tap(hit.x, hit.y)
                }
                ScreenAction.Invalid
            }
            "type", "write", "input" -> {
                val text = fields["text"] ?: fields["value"]
                if (text.isNullOrEmpty()) ScreenAction.Invalid else ScreenAction.Type(text.take(300))
            }
            "key", "press_key" -> {
                val raw = (fields["name"] ?: fields["key"] ?: fields["text"])
                    ?.trim()?.lowercase().orEmpty()
                val name = when (raw) {
                    "back", "home", "enter", "delete", "search", "tab", "recents" -> raw
                    "return" -> "enter"
                    else -> return ScreenAction.Invalid
                }
                ScreenAction.Key(name)
            }
            "done", "finish", "finished", "answer" -> {
                val say = (fields["say"] ?: fields["message"] ?: fields["result"] ?: fields["text"])
                    ?.trim().orEmpty()
                ScreenAction.Done(say.ifEmpty { "Finished." })
            }
            else -> ScreenAction.Invalid
        }
    }
}
