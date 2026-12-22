package com.pomocard.extract

import android.content.Context
import android.util.Xml
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.zip.ZipException
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/** A reason the user can act on. */
class ExtractError(message: String) : Exception(message)

data class Extracted(val text: String, val pages: Int? = null)

const val MAX_FILE_BYTES = 25L * 1024 * 1024
private const val MAX_XML_BYTES = 60L * 1024 * 1024
private const val MAX_TEXT = 2_000_000
private const val SCANNED_CHARS_PER_PAGE = 25
private const val PDF_MEMORY = 32L * 1024 * 1024
private const val DAMAGED = "This file is damaged and can't be read."
private const val TOO_MUCH_TEXT = "This file has too much text. Try one chapter at a time."

/** Reads the text of a PDF, DOCX or text file. The kind is taken from the content, not the name. */
class TextExtractor(private val context: Context) {

    fun read(file: File): Extracted {
        if (file.length() > MAX_FILE_BYTES) throw ExtractError("This file is bigger than 25 MB. Try a smaller part of it.")
        val start = file.inputStream().use { input -> ByteArray(1024).let { it.copyOf(input.read(it).coerceAtLeast(0)) } }
        val head = String(start, Charsets.ISO_8859_1)
        val result = try {
            when {
                "%PDF-" in head -> readPdf(file)
                head.startsWith("PK") -> readDocx(file)
                else -> Extracted(decode(file.readBytes()))
            }
        } catch (_: OutOfMemoryError) {
            throw ExtractError("This file is too big for this device. Try a smaller part of it.")
        } catch (e: RuntimeException) {
            // The PDF library isn't careful with broken files.
            throw ExtractError(DAMAGED).apply { initCause(e) }
        } catch (e: StackOverflowError) {
            throw ExtractError(DAMAGED).apply { initCause(e) }
        }
        val text = result.text.replace("\r\n", "\n").replace(Regex("\n{3,}"), "\n\n").trim()
        if (text.isEmpty()) throw ExtractError("There is no text in this file.")
        if (text.length > MAX_TEXT) throw ExtractError(TOO_MUCH_TEXT)
        return result.copy(text = text)
    }

    private fun readPdf(file: File): Extracted {
        PDFBoxResourceLoader.init(context)
        try {
            PDDocument.load(file, MemoryUsageSetting.setupMixed(PDF_MEMORY).setTempDir(context.cacheDir)).use { pdf ->
                val text = PDFTextStripper().getText(pdf)
                if (text.count { !it.isWhitespace() } < SCANNED_CHARS_PER_PAGE * pdf.numberOfPages) {
                    throw ExtractError("This PDF looks like photos of pages, so there is no text to read. Try a PDF you can select text in.")
                }
                return Extracted(text, pdf.numberOfPages)
            }
        } catch (_: InvalidPasswordException) {
            throw ExtractError("This PDF is locked with a password. Save a copy without one and try again.")
        } catch (e: IOException) {
            throw ExtractError("This PDF is damaged and can't be read.").apply { initCause(e) }
        }
    }

    private fun readDocx(file: File): Extracted {
        val notWord = "This isn't a Word file Pomocard can read. Save it as .docx, PDF or plain text."
        val damaged = "This Word file is damaged and can't be read."
        try {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("word/document.xml") ?: throw ExtractError(notWord)
                return Extracted(readWordXml(Limited(zip.getInputStream(entry), MAX_XML_BYTES)))
            }
        } catch (e: ZipException) {
            throw ExtractError(notWord).apply { initCause(e) }
        } catch (e: XmlPullParserException) {
            throw ExtractError(damaged).apply { initCause(e) }
        } catch (e: IOException) {
            throw ExtractError(damaged).apply { initCause(e) }
        }
    }

    private fun readWordXml(input: InputStream): String {
        val xml = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(input, null)
        }
        val out = StringBuilder()
        var inText = false
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            when (xml.eventType) {
                XmlPullParser.START_TAG -> when (xml.name) {
                    "t" -> inText = true
                    "tab" -> out.append(' ')
                    "br", "cr" -> out.append('\n')
                }
                XmlPullParser.TEXT -> if (inText) out.append(xml.text)
                XmlPullParser.END_TAG -> when (xml.name) {
                    "t" -> inText = false
                    "p" -> out.append('\n')
                    "tc" -> out.append(' ')
                }
            }
            if (out.length > MAX_TEXT) throw ExtractError(TOO_MUCH_TEXT)
        }
        return out.toString()
    }

    private fun decode(bytes: ByteArray): String {
        fun starts(vararg mark: Int) = mark.indices.all { bytes.size > it && bytes[it] == mark[it].toByte() }
        val text = when {
            starts(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3)
            starts(0xFF, 0xFE) || starts(0xFE, 0xFF) -> String(bytes, Charsets.UTF_16)
            else -> try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                String(bytes, Charset.forName("windows-1252"))
            }
        }
        if ('\u0000' in text) throw ExtractError("Pomocard can read PDF, Word (.docx) and plain text files. This is a different kind.")
        return text
    }

    /** Stops a small file from unpacking into something enormous. */
    private class Limited(input: InputStream, private var left: Long) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) spend(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) spend(it) }
        private fun spend(count: Int) {
            left -= count
            if (left < 0) throw ExtractError("This file unpacks to something far too big to read safely.")
        }
    }
}
