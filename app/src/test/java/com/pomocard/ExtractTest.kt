package com.pomocard

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.pomocard.extract.ExtractError
import com.pomocard.extract.FileReader
import com.pomocard.extract.TextExtractor
import com.pomocard.extract.splitText
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ExtractTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val extractor = TextExtractor(context)
    private fun temp() = File.createTempFile("test", null).apply { deleteOnExit() }
    private fun file(bytes: ByteArray) = temp().apply { writeBytes(bytes) }
    private fun problem(file: File) = assertThrows(ExtractError::class.java) { extractor.read(file) }.message!!

    private fun docx(name: String, write: (ZipOutputStream) -> Unit) = temp().apply {
        ZipOutputStream(outputStream()).use { it.putNextEntry(ZipEntry(name)); write(it) }
    }

    private fun pdf(text: String?, password: String? = null) = temp().apply {
        PDFBoxResourceLoader.init(context)
        PDDocument().use { doc ->
            val page = PDPage().also(doc::addPage)
            if (text != null) {
                PDPageContentStream(doc, page).use {
                    it.beginText()
                    it.setFont(PDType1Font.HELVETICA, 12f)
                    it.newLineAtOffset(50f, 700f)
                    it.showText(text)
                    it.endText()
                }
            }
            if (password != null) doc.protect(StandardProtectionPolicy("owner", password, AccessPermission()))
            doc.save(this)
        }
    }

    @Test
    fun `reads text in several encodings`() {
        assertEquals("Café ñ", extractor.read(file("Café ñ".toByteArray())).text)
        assertEquals("Café ñ", extractor.read(file("Café ñ".toByteArray(charset("windows-1252")))).text)
        assertEquals("Café ñ", extractor.read(file(byteArrayOf(-1, -2) + "Café ñ".toByteArray(Charsets.UTF_16LE))).text)
    }

    @Test
    fun `reads a word file with paragraphs, tabs and accents`() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="w"><w:body><w:p><w:r><w:t>Plant </w:t></w:r>
            <w:r><w:t>cells &amp; más</w:t></w:r></w:p><w:p><w:r><w:t>A</w:t><w:tab/><w:t>B</w:t></w:r></w:p></w:body></w:document>"""
        assertEquals("Plant cells & más\nA B", extractor.read(docx("word/document.xml") { it.write(xml.toByteArray()) }).text)
    }

    @Test
    fun `reads a pdf`() {
        val sentence = "The light-dependent reactions take place in the thylakoid membranes."
        val result = extractor.read(pdf(sentence))
        assertEquals(sentence, result.text)
        assertEquals(1, result.pages)
    }

    @Test
    fun `explains files it cannot read`() {
        assertTrue("photos of pages" in problem(pdf(null)))
        assertTrue("password" in problem(pdf("Some text that is long enough to be read.", "secret")))
        assertTrue("damaged" in problem(file("%PDF-1.7 broken".toByteArray())))
        assertTrue("Word file" in problem(docx("other.xml") { it.write(1) }))
        assertTrue("Word file" in problem(file("PK broken".toByteArray())))
        assertTrue("damaged" in problem(docx("word/document.xml") { it.write("<w:p".toByteArray()) }))
        assertTrue("different kind" in problem(file(byteArrayOf(1, 0, 2, 0))))
        assertTrue("no text" in problem(file("  \n ".toByteArray())))
    }

    @Test
    fun `reads a picked file through a copy and removes the copy`() = runBlocking {
        val reader = FileReader(context)
        assertEquals("Some notes.", reader.read(Uri.fromFile(file("Some notes.".toByteArray()))).text)
        assertThrows(ExtractError::class.java) { runBlocking { reader.read(Uri.fromFile(File("missing.txt"))) } }
        assertTrue(context.cacheDir.list().orEmpty().none { it.startsWith("picked") })
    }

    @Test
    fun `a small file that unpacks to something huge is refused`() {
        val block = ByteArray(1024 * 1024) { ' '.code.toByte() }
        val bomb = docx("word/document.xml") { zip -> zip.write("<w>".toByteArray()); repeat(70) { zip.write(block) } }
        assertTrue(bomb.length() < 1024 * 1024)
        assertTrue("too big" in problem(bomb))
    }

    @Test
    fun `splits at paragraphs and keeps every word`() {
        fun words(text: String) = text.split(Regex("\\s+")).filter(String::isNotEmpty)
        val text = List(40) { "Paragraph $it. " + "word ".repeat(100) }.joinToString("\n\n")
        val parts = splitText(text, 2000)
        assertTrue(parts.all { it.length <= 2000 && it.startsWith("Paragraph") })
        assertEquals(words(text), parts.flatMap(::words))
        assertEquals(3, splitText("x".repeat(5000), 2000).size)
    }
}
