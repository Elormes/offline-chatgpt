package com.elormes.offlinechat

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Copies the model from the APK into app storage.
 * llama.cpp needs a real file path. A file inside the APK has no path.
 */
object ModelInstaller {

    const val ASSET_NAME = "model.gguf"
    private const val BUFFER = 4 * 1024 * 1024

    fun modelFile(context: Context): File = File(context.filesDir, ASSET_NAME)

    /** True when the model is already copied and has the right size. */
    fun isReady(context: Context): Boolean {
        val file = modelFile(context)
        val expected = assetSize(context)
        return expected > 0 && file.isFile && file.length() == expected
    }

    fun assetSize(context: Context): Long {
        return try {
            context.assets.openFd(ASSET_NAME).use { it.declaredLength }
        } catch (error: IOException) {
            -1L
        }
    }

    /**
     * Copies the model. Blocks. Deletes a half copy if the copy fails.
     * @param onProgress (bytes copied, total bytes)
     */
    fun install(context: Context, onProgress: (copied: Long, total: Long) -> Unit): File {
        val target = modelFile(context)
        val total = assetSize(context)
        if (total <= 0) {
            throw IOException("The APK has no model. Build it with the GitHub Action.")
        }
        if (target.isFile && target.length() == total) {
            onProgress(total, total)
            return target
        }

        val part = File(target.parentFile, "$ASSET_NAME.part")
        part.delete()
        try {
            context.assets.open(ASSET_NAME, android.content.res.AssetManager.ACCESS_STREAMING)
                .use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(BUFFER)
                        var copied = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            onProgress(copied, total)
                        }
                        output.flush()
                    }
                }
            if (part.length() != total) {
                throw IOException("The copy is short: ${part.length()} of $total bytes")
            }
            if (!part.renameTo(target)) throw IOException("Cannot move the model into place")
            onProgress(total, total)
            return target
        } catch (error: Throwable) {
            part.delete()
            throw error
        }
    }
}
