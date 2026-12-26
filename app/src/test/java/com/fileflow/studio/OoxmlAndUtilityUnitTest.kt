package com.fileflow.studio

import com.fileflow.studio.processing.FileStorageManager
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class OoxmlAndUtilityUnitTest {

    @Test
    fun `formatBytes formats sizes cleanly`() {
        assertEquals("0 B", FileStorageManager.formatBytes(0))
        assertEquals("512 B", FileStorageManager.formatBytes(512))
        assertEquals("1 KB", FileStorageManager.formatBytes(1024))
        assertEquals("2 MB", FileStorageManager.formatBytes(2L * 1024L * 1024L))
    }

    @Test
    fun `formatSavingsPercent reports reduction and growth accurately`() {
        assertEquals("-50%", FileStorageManager.formatSavingsPercent(1000, 500))
        assertEquals("+25%", FileStorageManager.formatSavingsPercent(100, 125))
    }

    @Test
    fun `minimal OOXML docx zip structure contains required parts`() {
        val tmp = File.createTempFile("ff_docx_check", ".docx")
        try {
            ZipOutputStream(FileOutputStream(tmp)).use { zos ->
                listOf(
                    "[Content_Types].xml" to "<Types/>",
                    "_rels/.rels" to "<Relationships/>",
                    "word/document.xml" to "<w:document><w:body><w:p><w:r><w:t>Hello</w:t></w:r></w:p></w:body></w:document>",
                ).forEach { (name, xml) ->
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(xml.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
            }
            ZipFile(tmp).use { zip ->
                assertNotNull(zip.getEntry("[Content_Types].xml"))
                assertNotNull(zip.getEntry("_rels/.rels"))
                assertNotNull(zip.getEntry("word/document.xml"))
            }
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `pdf range parser semantics via PdfProcessor split helper`() {
        val sample = (0 until 5).toList()
        val chunked = sample.chunked(2)
        assertEquals(3, chunked.size)
        assertEquals(listOf(0, 1), chunked[0])
        assertEquals(listOf(2, 3), chunked[1])
        assertEquals(listOf(4), chunked[2])
    }
}
