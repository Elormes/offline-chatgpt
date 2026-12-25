package com.pocket.assistant.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.io.File
import java.util.zip.ZipInputStream

/** No workspace key is embedded. Owner supplies a narrowly scoped, encrypted device token. */
class EvolutionEngine(private val context: Context) {
    data class Patch(val path: String, val before: String, val after: String, val head: String, val branch: String)
    private val prefs = context.getSharedPreferences("jarvis_evolution", Context.MODE_PRIVATE)
    var repository: String
        get() = prefs.getString("repo", "Elormes/offline-chatgpt") ?: "Elormes/offline-chatgpt"
        set(value) { require(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+").matches(value)); prefs.edit().putString("repo", value).apply() }
    private fun connection(path: String, method: String = "GET"): HttpURLConnection {
        val token = SecureToken(context).read(); require(token.isNotBlank()) { "Save your own GitHub token first. Never share it in chat." }
        return (URL("https://api.github.com/repos/$repository/$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method; connectTimeout = 15000; readTimeout = 60000
            setRequestProperty("Authorization", "Bearer $token"); setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
    }
    private fun request(path: String, method: String = "GET", body: JSONObject? = null): JSONObject {
        val c = connection(path, method)
        try {
            if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray()) } }
            val status = c.responseCode
            if (status !in 200..299) {
                val detail = (c.errorStream ?: c.inputStream)?.bufferedReader()?.use { it.readText().take(2000) }.orEmpty()
                error("GitHub request failed ($status): ${detail.ifBlank { "Check token permissions and repository." }}")
            }
            val text = c.inputStream.bufferedReader().use { it.readText() }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally { c.disconnect() }
    }
    suspend fun propose(path: String, instruction: String, llm: Llm): Patch = withContext(Dispatchers.IO) {
        require(EvolutionPolicy.allowedPath(path)) { "Choose one Kotlin source file under app/src/main/." }
        val repo = request(""); val branch = repo.getString("default_branch")
        val head = request("git/ref/heads/$branch").getJSONObject("object").getString("sha")
        val file = request("contents/$path?ref=$head")
        val before = String(android.util.Base64.decode(file.getString("content"), android.util.Base64.DEFAULT))
        require(before.length <= 4200) { "This file is too large for safe local editing. Choose a smaller file." }
        val after = llm.answer("Requested feature: ${instruction.take(800)}\nFile: $path\nCurrent source:\n$before\nReturn the complete revised Kotlin file only.",
            "You edit one Kotlin file. Preserve package, public APIs, data formats and all existing behaviour. Never add secrets, network exfiltration, automatic installs or destructive migrations. Return source only.", 0.2)
            .trim().removePrefix("```kotlin").removePrefix("```").removeSuffix("```").trim()
        require(after.startsWith("package ") && after.length in 20..30000 && after != before) { "No usable source change was generated." }
        Patch(path, before, after, head, branch)
    }
    suspend fun push(patch: Patch, approved: Boolean): String = withContext(Dispatchers.IO) {
        require(approved) { "Review and approve the exact source first." }
        require(EvolutionPolicy.allowedPath(patch.path))
        val current = request("git/ref/heads/${patch.branch}").getJSONObject("object").getString("sha")
        require(current == patch.head) { "Repository changed. Generate a fresh patch instead of overwriting new work." }
        val commit = request("git/commits/$current")
        val tree = request("git/trees", "POST", JSONObject().put("base_tree", commit.getJSONObject("tree").getString("sha"))
            .put("tree", JSONArray().put(JSONObject().put("path", patch.path).put("mode", "100644").put("type", "blob").put("content", patch.after))))
        val next = request("git/commits", "POST", JSONObject().put("message", "JARVIS: approved change to ${patch.path}").put("tree", tree.getString("sha")).put("parents", JSONArray().put(current)))
        val sha = next.getString("sha")
        request("git/refs/heads/${patch.branch}", "PATCH", JSONObject().put("sha", sha).put("force", false))
        prefs.edit().putString("sha", sha).remove("run").apply(); sha
    }
    suspend fun buildStatus(): String = withContext(Dispatchers.IO) {
        val sha = prefs.getString("sha", "").orEmpty(); require(sha.isNotBlank()) { "No approved build yet." }
        val runs = request("actions/runs?head_sha=$sha&per_page=20").getJSONArray("workflow_runs")
        val run = (0 until runs.length()).map { runs.getJSONObject(it) }.firstOrNull { it.optString("path").substringBefore('@') == ".github/workflows/build-apk.yml" }
            ?: return@withContext "Waiting for GitHub Actions to start."
        if (EvolutionPolicy.verifiedBuild(run.getString("status"), run.optString("conclusion"), run.getString("head_sha"), sha)) {
            prefs.edit().putString("run", run.getLong("id").toString()).apply()
            "Build and tests passed. Download & verify update."
        } else { prefs.edit().remove("run").apply(); "Build: ${run.getString("status")} / ${run.optString("conclusion")}\n${run.getString("html_url")}" }
    }
    suspend fun failedLogs(): String = withContext(Dispatchers.IO) {
        val sha = prefs.getString("sha", "").orEmpty(); require(sha.isNotBlank())
        val runs = request("actions/runs?head_sha=$sha&per_page=20").getJSONArray("workflow_runs")
        val run = (0 until runs.length()).map { runs.getJSONObject(it) }.firstOrNull { it.optString("path").substringBefore('@') == ".github/workflows/build-apk.yml" } ?: error("No run yet.")
        val jobs = request("actions/runs/${run.getLong("id")}/jobs").getJSONArray("jobs")
        val failed = (0 until jobs.length()).map { jobs.getJSONObject(it) }.firstOrNull { it.optString("conclusion") == "failure" } ?: error("No failed job.")
        val c = connection("actions/jobs/${failed.getLong("id")}/logs")
        try { require(c.responseCode in 200..299); c.inputStream.bufferedReader().use { it.readText().takeLast(12000) } } finally { c.disconnect() }
    }
    suspend fun download(): File = withContext(Dispatchers.IO) {
        val run = prefs.getString("run", "").orEmpty(); require(run.isNotBlank()) { "A successful tested build is required." }
        val verified = request("actions/runs/$run")
        require(EvolutionPolicy.verifiedBuild(verified.getString("status"), verified.optString("conclusion"), verified.getString("head_sha"), prefs.getString("sha", "").orEmpty()))
        val artifacts = request("actions/runs/$run/artifacts").getJSONArray("artifacts")
        val artifact = (0 until artifacts.length()).map { artifacts.getJSONObject(it) }.single { it.getString("name") == "jarvis-apk" && !it.getBoolean("expired") }
        val c = connection("actions/artifacts/${artifact.getLong("id")}/zip")
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }; val target = File(dir, "candidate.apk")
        target.delete()
        try {
            require(c.responseCode in 200..299)
            ZipInputStream(c.inputStream).use { zip ->
                var total = 0L; var found = false; var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name.endsWith(".apk")) {
                        require(!found) { "More than one APK in artifact." }; found = true
                        target.outputStream().use { output -> val buffer = ByteArray(65536); var n = zip.read(buffer)
                            while (n > 0) { total += n; require(total <= 150L * 1024 * 1024); output.write(buffer, 0, n); n = zip.read(buffer) } }
                    }
                    entry = zip.nextEntry
                }
                require(found) { "No APK in build." }
            }
            validate(target); target
        } catch (e: Exception) { target.delete(); throw e } finally { c.disconnect() }
    }
    @Suppress("DEPRECATION") private fun validate(file: File) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val candidate = context.packageManager.getPackageArchiveInfo(file.path, flags) ?: error("Invalid APK.")
        val current = context.packageManager.getPackageInfo(context.packageName, flags)
        val cv = if (Build.VERSION.SDK_INT >= 28) candidate.longVersionCode else candidate.versionCode.toLong()
        val iv = if (Build.VERSION.SDK_INT >= 28) current.longVersionCode else current.versionCode.toLong()
        val old = if (Build.VERSION.SDK_INT >= 28) current.signingInfo?.apkContentsSigners else current.signatures
        val new = if (Build.VERSION.SDK_INT >= 28) candidate.signingInfo?.apkContentsSigners else candidate.signatures
        val same = !old.isNullOrEmpty() && !new.isNullOrEmpty() && old.toSet() == new.toSet()
        require(EvolutionPolicy.updateAllowed(candidate.packageName, context.packageName, cv, iv, same)) {
            "Update rejected: package, signing key or version mismatch. Do NOT uninstall: that deletes memory. Use the original signing key and a higher version."
        }
    }
    fun install(file: File) {
        validate(file)
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return
        }
        val previous = File(context.applicationInfo.sourceDir)
        previous.copyTo(File(context.cacheDir, "updates/previous.apk"), overwrite = true)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}
