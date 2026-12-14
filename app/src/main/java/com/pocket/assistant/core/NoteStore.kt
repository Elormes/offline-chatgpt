package com.pocket.assistant.core

import android.content.Context
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NoteFile(val name: String, val text: String, val modified: Long)

data class Passage(val file: String, val text: String, val score: Double)

/**
 * Notes live on the phone as plain .txt files in filesDir/notes.
 * Search is plain word matching. The model is not used to find text,
 * so search is instant and works with no model loaded.
 */
class NoteStore(private val context: Context) {

    private val dir: File
        get() = File(context.filesDir, "notes").also { it.mkdirs() }

    fun list(): List<NoteFile> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { NoteFile(it.nameWithoutExtension, it.readText(), it.lastModified()) }
            ?: emptyList()

    fun add(text: String): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
        var file = File(dir, "note-$stamp.txt")
        var i = 2
        while (file.exists()) {
            file = File(dir, "note-$stamp-$i.txt")
            i++
        }
        file.writeText(text.trim())
        return file.nameWithoutExtension
    }

    fun delete(name: String): Boolean = File(dir, "$name.txt").delete()

    /** Copies a .txt file the user picked into the notes folder. */
    fun import(uri: Uri): String? {
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull() ?: return null
        val rawName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')
        val base = (rawName ?: "imported").replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(dir, "$base.txt")
        file.writeText(text)
        return file.nameWithoutExtension
    }

    /** Returns the best passages for a question, best first. */
    fun search(query: String, limit: Int = 3): List<Passage> {
        val wanted = terms(query)
        if (wanted.isEmpty()) return emptyList()
        val found = mutableListOf<Passage>()
        for (note in list()) {
            for (chunk in chunks(note.text)) {
                val words = terms(chunk)
                if (words.isEmpty()) continue
                var score = 0.0
                for (term in wanted) {
                    val hits = words.count { it == term }
                    if (hits > 0) score += 1.0 + Math.log(hits.toDouble())
                }
                if (score > 0.0) {
                    score /= Math.sqrt(words.size.toDouble())
                    found += Passage(note.name, chunk, score)
                }
            }
        }
        return found.sortedByDescending { it.score }.take(limit)
    }

    private fun chunks(text: String): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= MAX_CHUNK) return listOf(clean)
        val out = mutableListOf<String>()
        val builder = StringBuilder()
        for (para in clean.split(Regex("\n\\s*\n"))) {
            val p = para.trim()
            if (p.isEmpty()) continue
            if (builder.isNotEmpty() && builder.length + p.length > MAX_CHUNK) {
                out += builder.toString().trim()
                builder.clear()
            }
            if (p.length > MAX_CHUNK) {
                p.chunked(MAX_CHUNK).forEach { out += it }
            } else {
                if (builder.isNotEmpty()) builder.append("\n\n")
                builder.append(p)
            }
        }
        if (builder.isNotEmpty()) out += builder.toString().trim()
        return out
    }

    companion object {
        private const val MAX_CHUNK = 900

        private val STOP = setOf(
            "the", "and", "for", "you", "your", "with", "that", "this", "what",
            "when", "where", "who", "how", "why", "was", "were", "are", "have",
            "has", "had", "not", "but", "from", "about", "into", "can", "will",
            "would", "should", "could", "did", "does", "there", "then", "than"
        )

        fun terms(text: String): List<String> =
            Regex("[a-z0-9']+")
                .findAll(text.lowercase())
                .map { it.value }
                .filter { it.length > 2 && it !in STOP }
                .toList()
    }
}
