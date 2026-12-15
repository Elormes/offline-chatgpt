package com.pocket.assistant.core

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** One email as the assistant sees it. */
data class Mail(
    val uid: Int,
    val from: String,
    val subject: String,
    val date: String,
    val unread: Boolean,
    val preview: String,
    val messageId: String,
)

/**
 * Reads and changes the newest emails with IMAP over TLS, and sends mail with
 * SMTP.
 *
 * Gmail needs an app password: Google Account -> Security -> 2-Step
 * Verification -> App passwords. A normal password does not work.
 *
 * This class uses plain Java only, so it also runs on a computer for tests.
 */
class GmailClient(
    private val user: String,
    private val password: String,
    private val host: String = "imap.gmail.com",
    private val port: Int = 993,
    private val timeoutMillis: Int = 30000,
) {

    // ---------- read ----------

    fun fetchRecent(limit: Int = 6, unreadOnly: Boolean = false): List<Mail> =
        withSession { session ->
            val search = session.command(if (unreadOnly) "UID SEARCH UNSEEN" else "UID SEARCH ALL")
            val uids = ArrayList<Int>()
            for (line in search) {
                if (line.startsWith("* SEARCH", ignoreCase = true)) {
                    for (part in line.removePrefix("* SEARCH").trim().split(" ")) {
                        part.trim().toIntOrNull()?.let { uids.add(it) }
                    }
                }
            }
            if (uids.isEmpty()) return@withSession emptyList()

            // Highest UID = newest email.
            val newest = uids.sortedDescending().take(limit.coerceIn(1, 20))
            val mails = ArrayList<Mail>()
            for (uid in newest) {
                val mail = fetchOne(session, uid) ?: continue
                mails.add(mail)
            }
            mails
        }

    private fun fetchOne(session: Session, uid: Int): Mail? {
        val reply = session.command(
            "UID FETCH $uid (FLAGS BODY.PEEK[HEADER.FIELDS (FROM SUBJECT DATE MESSAGE-ID)]" +
                " BODY.PEEK[TEXT]<0.1500>)"
        )
        val line = reply.firstOrNull { it.contains("FETCH", ignoreCase = true) } ?: return null
        val parts = line.split(LITERAL)
        val headers = if (parts.size >= 3) parts[1] else ""
        val body = if (parts.size >= 5) parts[3] else if (parts.size >= 3) parts.last() else ""

        val flags = Regex("FLAGS \\(([^)]*)\\)").find(line)?.groupValues?.get(1) ?: ""
        val from = decodeMime(headerValue(headers, "From"))
        val subject = decodeMime(headerValue(headers, "Subject"))
        if (from.isBlank() && subject.isBlank()) return null

        return Mail(
            uid = uid,
            from = from.ifBlank { "(no sender)" }.take(120),
            subject = subject.ifBlank { "(no subject)" }.take(160),
            date = cleanDate(headerValue(headers, "Date")),
            unread = !flags.contains("\\Seen"),
            preview = previewOf(body),
            messageId = headerValue(headers, "Message-ID").trim().trim('<', '>'),
        )
    }

    // ---------- change ----------

    /** Marks one email as read. */
    fun markRead(uid: Int) {
        withSession { session -> session.command("UID STORE $uid +FLAGS (\\Seen)") }
    }

    /** Marks one email as not read yet. */
    fun markUnread(uid: Int) {
        withSession { session -> session.command("UID STORE $uid -FLAGS (\\Seen)") }
    }

    /**
     * Moves one email to the Gmail trash. There are three steps: copy it to
     * the trash folder, mark the copy in the inbox as deleted, then remove it
     * from the inbox.
     */
    fun trash(uid: Int) {
        withSession { session ->
            try {
                session.command("UID COPY $uid ${quote(TRASH_FOLDER)}")
            } catch (error: IOException) {
                // Gmail puts a deleted message in its trash by itself, so a
                // missing trash folder must not stop the delete.
            }
            session.command("UID STORE $uid +FLAGS (\\Deleted)")
            session.command("UID EXPUNGE $uid")
        }
    }

    /** Sends one plain text email. The reply goes into the same Gmail thread. */
    fun send(to: String, subject: String, body: String, inReplyTo: String? = null) {
        SmtpClient(user, password, timeoutMillis = timeoutMillis)
            .send(listOf(to), subject, body, inReplyTo)
    }

    // ---------- connection ----------

    /** Opens the inbox, runs [block], and always closes the connection. */
    private fun <T> withSession(block: (Session) -> T): T {
        if (user.isBlank() || password.isBlank()) {
            throw IOException("Add your Gmail address and app password in the Settings tab first.")
        }
        val session = Session(host, port, timeoutMillis)
        try {
            session.open()
            session.command("LOGIN " + quote(user) + " " + quote(password))
            session.command("SELECT " + quote(INBOX))
            return block(session)
        } finally {
            session.close()
        }
    }

    // ---------- header helpers ----------

    private fun headerValue(headers: String, name: String): String {
        val out = ArrayList<String>()
        var inside = false
        for (line in headers.replace("\r\n", "\n").split("\n")) {
            if (line.startsWith("$name:", ignoreCase = true)) {
                inside = true
                out.add(line.substringAfter(':').trim())
            } else if (inside && (line.startsWith(" ") || line.startsWith("\t"))) {
                out.add(line.trim())
            } else if (inside) {
                break
            }
        }
        return out.joinToString(" ").trim()
    }

    /** Date headers are long. Keep "Thu, 12 Dec 2026 09:14:00 +0000" short. */
    private fun cleanDate(value: String): String {
        if (value.isBlank()) return ""
        val comma = value.indexOf(',')
        val text = if (comma >= 0 && comma < 10) value.substring(comma + 1).trim() else value
        return text.take(60)
    }

    // ---------- body helpers ----------

    private fun previewOf(body: String): String {
        if (body.isBlank()) return ""

        // A multipart body starts with part headers and boundary lines.
        var text = body
            .replace(
                Regex(
                    "(?im)^(content-type|content-transfer-encoding|content-disposition|mime-version|content-id):.*$"
                ),
                " "
            )
            .replace(Regex("(?m)^--[A-Za-z0-9=_+./-]{4,}.*$"), " ")

        // A text part can be base64. Decode it before cleanup.
        text = decodeBase64Part(text) ?: text
        text = decodeQuotedPrintable(text)
        text = text.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
        text = text.replace(Regex("(?s)<[^>]+>"), " ")
        text = text.replace("&nbsp;", " ").replace("&amp;", "&")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        text = text.replace(Regex("\\s+"), " ").trim()
        return if (text.length > 320) text.take(320).trimEnd() + "..." else text
    }

    /**
     * Decodes the text when it is clearly one base64 block. Returns null when
     * it is normal text, so a strange word is never turned into rubbish.
     */
    private fun decodeBase64Part(text: String): String? {
        val packed = text.filterNot { it.isWhitespace() }
        if (packed.length < 40 || packed.length % 4 != 0) return null
        if (!packed.matches(Regex("^[A-Za-z0-9+/]+={0,2}$"))) return null
        val decoded = try {
            String(Base64.getDecoder().decode(packed), StandardCharsets.UTF_8)
        } catch (error: Exception) {
            return null
        }
        if (decoded.isEmpty()) return null
        val readable = decoded.count {
            it.isLetterOrDigit() || it.isWhitespace() || it in ".,!?:;'\"()[]{}<>=+*/\\-_@#€$%&"
        }
        if (readable * 10 < decoded.length * 9) return null
        return decoded
    }

    private fun decodeQuotedPrintable(text: String): String {
        if (!text.contains('=')) return text
        val out = ByteArrayOutputStream(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '=' && i + 1 < text.length) {
                if (text[i + 1] == '\n') {
                    i += 2
                    continue
                }
                if (text[i + 1] == '\r' && i + 2 < text.length && text[i + 2] == '\n') {
                    i += 3
                    continue
                }
                val hex = text.substring(i + 1, minOf(i + 3, text.length))
                val value = hex.toIntOrNull(16)
                if (value != null && hex.length == 2) {
                    out.write(value)
                    i += 3
                    continue
                }
            }
            if (c == '_') {
                out.write(' '.code)
            } else {
                out.write(c.toString().toByteArray(StandardCharsets.UTF_8))
            }
            i++
        }
        return String(out.toByteArray(), StandardCharsets.UTF_8)
    }

    /** Turns =?UTF-8?Q?...?= and =?UTF-8?B?...?= back into normal text. */
    private fun decodeMime(value: String): String {
        if (!value.contains("=?")) return value
        val pattern = Regex("=\\?([^?]+)\\?([bBqQ])\\?([^?]*)\\?=")
        return pattern.replace(value) { match ->
            val charsetName = match.groupValues[1].substringBefore('*')
            val encoding = match.groupValues[2].uppercase()
            val raw = match.groupValues[3]
            try {
                val bytes = if (encoding == "B") {
                    Base64.getDecoder().decode(raw)
                } else {
                    decodeQuotedPrintableBytes(raw.replace('_', ' '))
                }
                String(bytes, charsetOf(charsetName))
            } catch (error: Exception) {
                match.value
            }
        }.trim()
    }

    private fun decodeQuotedPrintableBytes(text: String): ByteArray {
        val out = ByteArrayOutputStream(text.length)
        var i = 0
        while (i < text.length) {
            if (text[i] == '=' && i + 2 < text.length) {
                val value = text.substring(i + 1, i + 3).toIntOrNull(16)
                if (value != null) {
                    out.write(value)
                    i += 3
                    continue
                }
            }
            out.write(text[i].code)
            i++
        }
        return out.toByteArray()
    }

    private fun charsetOf(name: String): Charset =
        try {
            Charset.forName(name)
        } catch (error: Exception) {
            StandardCharsets.UTF_8
        }

    companion object {
        private const val LITERAL = '\u0001'
        private const val INBOX = "INBOX"
        private const val TRASH_FOLDER = "[Gmail]/Trash"

        private fun quote(value: String): String =
            "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

    /**
     * One IMAP connection. A reply line can hold literal data, for example the
     * header block. The literal goes into the line between two \u0001 markers.
     */
    private class Session(
        private val host: String,
        private val port: Int,
        private val timeoutMillis: Int,
    ) : Closeable {

        private var socket: Socket? = null
        private lateinit var input: InputStream
        private lateinit var output: OutputStream
        private var counter = 0

        fun open() {
            val raw = Socket()
            raw.connect(InetSocketAddress(host, port), timeoutMillis)
            val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(raw, host, port, true) as SSLSocket
            ssl.soTimeout = timeoutMillis
            ssl.startHandshake()
            socket = ssl
            input = BufferedInputStream(ssl.getInputStream())
            output = ssl.getOutputStream()

            val greeting = readLine()
            if (greeting == null || !greeting.startsWith("* OK")) {
                throw IOException("Gmail did not answer. Check the internet connection.")
            }
        }

        /** Sends one command and returns the lines before the tagged result. */
        fun command(text: String): List<String> {
            val tag = "A" + (++counter)
            output.write("$tag $text\r\n".toByteArray(StandardCharsets.UTF_8))
            output.flush()

            val lines = ArrayList<String>()
            while (true) {
                val line = readResponseLine() ?: throw IOException("Gmail closed the connection.")
                if (line.startsWith("$tag ")) {
                    if (!line.startsWith("$tag OK")) throw IOException(explain(line, text))
                    return lines
                }
                lines.add(line)
            }
        }

        override fun close() {
            try {
                if (socket != null) {
                    output.write("A999 LOGOUT\r\n".toByteArray(StandardCharsets.UTF_8))
                    output.flush()
                }
            } catch (error: Exception) {
                // The answer is not important.
            }
            try {
                socket?.close()
            } catch (error: Exception) {
                // Already closed.
            }
            socket = null
        }

        private fun explain(line: String, command: String): String {
            val text = line.substringAfter(' ', line)
            val upper = line.uppercase()
            val first = command.substringBefore(' ')
            return when {
                upper.contains("AUTHENTICATIONFAILED") || upper.contains("LOGIN FAILED") ->
                    "Gmail refused the login. Use an app password, not your normal password."
                upper.contains("UNAVAILABLE") || upper.contains("TRY AGAIN") ->
                    "Gmail is busy. Try again in a moment."
                upper.contains("NONEXISTENT") ->
                    "Gmail did not find that email. Read the list again."
                first == "LOGIN" -> "Gmail refused the login: $text"
                else -> "Gmail answered: $text"
            }
        }

        /** Reads one logical line. Literal blocks are put between \u0001 marks. */
        private fun readResponseLine(): String? {
            val builder = StringBuilder()
            while (true) {
                val part = readLine() ?: return null
                builder.append(part)
                val size = literalSize(part)
                if (size == null) return builder.toString()
                builder.append(LITERAL)
                    .append(String(readBytes(size), StandardCharsets.UTF_8))
                    .append(LITERAL)
            }
        }

        /** Returns the byte count when a line ends with "{123}", else null. */
        private fun literalSize(line: String): Int? {
            if (!line.endsWith("}")) return null
            val open = line.lastIndexOf('{')
            if (open < 0) return null
            return line.substring(open + 1, line.length - 1).toIntOrNull()
        }

        private fun readLine(): String? {
            val out = ByteArrayOutputStream(128)
            while (true) {
                val value = input.read()
                if (value < 0) {
                    return if (out.size() == 0) null else String(out.toByteArray(), StandardCharsets.UTF_8)
                }
                if (value == '\n'.code) {
                    var bytes = out.toByteArray()
                    if (bytes.isNotEmpty() && bytes[bytes.size - 1] == '\r'.code.toByte()) {
                        bytes = bytes.copyOf(bytes.size - 1)
                    }
                    return String(bytes, StandardCharsets.UTF_8)
                }
                out.write(value)
            }
        }

        private fun readBytes(size: Int): ByteArray {
            val data = ByteArray(size)
            var done = 0
            while (done < size) {
                val read = input.read(data, done, size - done)
                if (read < 0) throw IOException("The connection ended in the middle of a message.")
                done += read
            }
            return data
        }
    }
}
