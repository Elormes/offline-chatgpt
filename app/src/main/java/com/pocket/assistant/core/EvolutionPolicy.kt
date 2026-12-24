package com.pocket.assistant.core
object EvolutionPolicy {
    fun allowedPath(path: String): Boolean =
        path.startsWith("app/src/main/") && !path.contains("..") && !path.contains('\\') &&
            path.endsWith(".kt") && path.length < 220
    fun verifiedBuild(status: String, conclusion: String, actualSha: String, expectedSha: String): Boolean =
        status == "completed" && conclusion == "success" && expectedSha.isNotBlank() && actualSha == expectedSha
    fun updateAllowed(packageName: String, currentPackage: String, version: Long, currentVersion: Long, signatureMatches: Boolean): Boolean =
        packageName == currentPackage && version > currentVersion && signatureMatches
}
