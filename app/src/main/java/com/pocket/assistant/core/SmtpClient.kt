package com.pocket.assistant.core

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Sends one plain text email with SMTP over TLS. Gmail uses port 465.
 *
 * The body goes out as base64. A line that starts with a dot, or a very long
 * line, cannot break the message that way.
 *
 * This class uses plain Java only, so it also runs on a computer for tests.
 */
class SmtpClient(
    private val user: String,
    private val password: String,
    private val host: String = "smtp.gmail.com",
    private val port: Int = 465,
    private val timeoutMillis: Int = 30000,
) {

    fun send(to: List<String>, subject: String, body: String, inReplyTo: String? = null) {
        if (user.isBlank() || password.isBlank()) {
            throw IOException("Add your Gmail address and app password first.")
        }
        val addresses = to.map { it.trim() }.filter { it.isNotEmpty() }
        if (addresses.isEmpty()) throw IOException("There is no address to send to.")
        for (address in addresses) {
            if (!address.contains('@')) throw IOException("This is not an email address: $address")
        }

        val raw = Socket()
        raw.connect(InetSocketAddress(host, port), timeoutMillis)
        val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
            .createSocket(raw, host, port, true) as SSLSocket
        ssl.soTimeout = timeoutMillis
        ssl.startHandshake()

        try {
            val input = BufferedInputStream(ssl.getInputStream())
            val output = ssl.getOutputStream()

            expect(input, 220, "connect")
            command(output, input, "EHLO offlinechat", 250, "say hello")
            command(output, input, "AUTH LOGIN", 334, "start the login")
            command(output, input, base64(user), 334, "send the address")
            command(output, input, base64(password), 235, "send the password")
            command(output, input, "MAIL FROM:<$user>", 250, "start the message")
            for (address in addresses) {
                command(output, input, "RCPT TO:<$address>", 250, "name the receiver")
            }
            command(output, input, "DATA", 354, "start the text")
            output.write(message(addresses, subject, body, inReplyTo).toByteArray(StandardCharsets.UTF_8))
            output.flush()
            expect(input, 250, "finish the message")
            try {
                command(output, input, "QUIT", 221, "say goodbye")
            } catch (error: IOException) {
                // The mail is already sent. A slow goodbye is not a problem.
            }
        } finally {
            try {
                ssl.close()
            } catch (error: Exception) {
                // Already closed.
            }
        }
    }

    // ---------- the message ----------

    private fun message(
        addresses: List<String>,
        subject: String,
        body: String,
        inReplyTo: String?,
    ): String {
        val text = StringBuilder()
        text.append("From: ").append(headerText(user)).append(CRLF)
        text.append("To: ").append(addresses.joinToString(", ")).append(CRLF)
        text.append("Subject: ").append(headerText(subject)).append(CRLF)
        text.append("Date: ").append(rfcDate()).append(CRLF)
        text.append("Message-ID: ").append(newMessageId()).append(CRLF)
        if (!inReplyTo.isNullOrBlank()) {
            val id = inReplyTo.trim().trim('<', '>')
            text.append("In-Reply-To: <").append(id).append('>').append(CRLF)
            text.append("References: <").append(id).append('>').append(CRLF)
        }
        text.append("MIME-Version: 1.0").append(CRLF)
        text.append("Content-Type: text/plain; charset=UTF-8").append(CRLF)
        text.append("Content-Transfer-Encoding: base64").append(CRLF)
        text.append(CRLF)
        text.append(wrap(base64(body.replace("\r\n", "\n").replace("\n", CRLF)), 76)).append(CRLF)
        text.append(".").append(CRLF)
        return text.toString()
    }

    /** Plain ASCII stays as it is. Anything else becomes =?UTF-8?B?...?=. */
    private fun headerText(value: String): String {
        val clean = value.replace("\r", " ").replace("\n", " ").trim()
        if (clean.all { it.code in 32..126 }) return clean
        return "=?UTF-8?B?" + base64(clean) + "?="
    }

    private fun rfcDate(): String {
        val format = SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US)
        format.timeZone = TimeZone.getDefault()
        return format.format(Date())
    }

    private fun newMessageId(): String {
        val domain = user.substringAfter('@', "offlinechat")
        return "<" + UUID.randomUUID().toString() + "@" + domain + ">"
    }

    private fun base64(value: String): String =
        Base64.getEncoder().encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun wrap(text: String, width: Int): String {
        if (text.length <= width) return text
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val end = minOf(i + width, text.length)
            if (i > 0) out.append(CRLF)
            out.append(text, i, end)
            i = end
        }
        return out.toString()
    }

    // ---------- the SMTP talk ----------

    private fun command(
        output: OutputStream,
        input: InputStream,
        line: String,
        expected: Int,
        action: String,
    ) {
        output.write((line + CRLF).toByteArray(StandardCharsets.UTF_8))
        output.flush()
        expect(input, expected, action)
    }

    private fun expect(input: InputStream, expected: Int, action: String) {
        val reply = readReply(input)
        val code = reply.take(3).toIntOrNull()
        if (code == expected) return
        val upper = reply.uppercase()
        throw IOException(
            when {
                code == 535 || upper.contains("USERNAME AND PASSWORD") ->
                    "Gmail refused the login. Use an app password, not your normal password."
                code == 530 || upper.contains("STARTTLS") ||
                    upper.contains("APPLICATION-SPECIFIC") ->
                    "Gmail wants 2-Step Verification and an app password."
                code == 550 || code == 553 || code == 501 ->
                    "Gmail refused the address: $reply"
                code == 421 || code == 454 ->
                    "Gmail is busy. Try again in a moment."
                else -> "Gmail did not $action: $reply"
            }
        )
    }

    /** Reads one reply. A reply can have several lines, like "250-one". */
    private fun readReply(input: InputStream): String {
        val first = readLine(input) ?: throw IOException("The mail server closed the connection.")
        var line = first
        while (line.length >= 4 && line[3] == '-') {
            val next = readLine(input) ?: break
            line = next
        }
        return first
    }

    private fun readLine(input: InputStream): String? {
        val out = StringBuilder()
        while (true) {
            val value = input.read()
            if (value < 0) return if (out.isEmpty()) null else out.toString()
            if (value == '\n'.code) {
                if (out.isNotEmpty() && out[out.length - 1] == '\r') out.setLength(out.length - 1)
                return out.toString()
            }
            out.append(value.toChar())
        }
    }

    companion object {
        private const val CRLF = "\r\n"
    }
}
