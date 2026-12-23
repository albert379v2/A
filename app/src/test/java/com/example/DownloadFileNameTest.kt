package com.example

import com.example.browser.downloadFileName
import com.example.browser.sanitizeDownloadFileName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DownloadFileNameTest {

    @Test
    fun contentDispositionWinsOverUrl() {
        assertEquals(
            "reporte final.pdf",
            downloadFileName(
                contentDisposition = "attachment; filename=\"reporte final.pdf\"",
                uri = "https://example.com/download?id=42",
                contentType = "application/pdf"
            )
        )
    }

    @Test
    fun rfc5987FilenameIsDecoded() {
        assertEquals(
            "informe año.pdf",
            downloadFileName(
                contentDisposition = "attachment; filename*=UTF-8''informe%20a%C3%B1o.pdf",
                uri = "https://example.com/x",
                contentType = "application/pdf"
            )
        )
    }

    @Test
    fun fallsBackToUrlPathThenMimeExtension() {
        assertEquals(
            "archivo.zip",
            downloadFileName(null, "https://example.com/files/archivo.zip?token=1", "application/zip")
        )
        assertEquals(
            "descarga.pdf",
            downloadFileName(null, "https://example.com/download", "application/pdf")
        )
    }

    @Test
    fun pathTraversalIsStripped() {
        val name = sanitizeDownloadFileName("../../etc/passwd")
        assertEquals("passwd", name)
        assertFalse(name.contains('/'))
        assertEquals("descarga", sanitizeDownloadFileName("..."))
    }
}
