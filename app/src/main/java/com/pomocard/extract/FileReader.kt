package com.pomocard.extract

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Text ready to be turned into cards. */
data class Material(val name: String, val text: String, val pages: Int? = null)

/** Reads a file the user picked. A short-lived private copy is needed because PDF and Word files can't be read in one pass. */
class FileReader(private val context: Context, private val extractor: TextExtractor = TextExtractor(context)) {

    suspend fun read(uri: Uri): Material = withContext(Dispatchers.IO) {
        val copy = File.createTempFile("picked", null, context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("No data")
            input.use { copyLimited(it, copy) }
            val found = extractor.read(copy)
            Material(nameOf(uri), found.text, found.pages)
        } catch (e: IOException) {
            throw ExtractError("Couldn't open this file. If it's stored online, download it first.").apply { initCause(e) }
        } catch (e: SecurityException) {
            throw ExtractError("Android didn't let Pomocard open this file. Pick it again.").apply { initCause(e) }
        } finally {
            copy.delete()
        }
    }

    private fun copyLimited(input: InputStream, target: File) = target.outputStream().use { out ->
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            out.write(buffer, 0, count)
            if (total > MAX_FILE_BYTES) break // The extractor explains that the file is too big.
        }
    }

    private fun nameOf(uri: Uri): String {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        return name ?: "Your file"
    }
}
