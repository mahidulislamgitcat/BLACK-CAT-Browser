package app.blackcat.browser.core

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadFileNameTest {
    @Test fun usesContentDispositionFilename() {
        assertEquals("report.pdf", DownloadFileName.fromResponse(
            "https://example.com/download?id=7",
            "attachment; filename=\"report.pdf\"",
            "application/pdf"
        ))
    }

    @Test fun decodesUtf8FilenameParameter() {
        assertEquals("hello world.txt", DownloadFileName.fromResponse(
            "https://example.com/file",
            "attachment; filename*=UTF-8''hello%20world.txt",
            "text/plain"
        ))
    }

    @Test fun stripsPathTraversalFromServerFilename() {
        assertEquals("malware.exe", DownloadFileName.fromResponse(
            "https://example.com/file",
            "attachment; filename=\"../../malware.exe\"",
            "application/octet-stream"
        ))
    }

    @Test fun derivesNameFromUrlWhenHeaderIsMissing() {
        assertEquals("manual.pdf", DownloadFileName.fromResponse(
            "https://example.com/files/manual.pdf",
            null,
            "application/pdf"
        ))
    }

    @Test fun addsKnownExtensionWhenMissing() {
        assertEquals("document.pdf", DownloadFileName.fromResponse(
            "https://example.com/download",
            "attachment; filename=\"document\"",
            "application/pdf"
        ))
    }


    @Test fun removesControlCharactersFromFilename() {
        assertEquals("safe_name.txt", DownloadFileName.fromResponse(
            "https://example.com/file",
            "attachment; filename=\"safe\r\n_name.txt\"",
            "text/plain"
        ))
    }

    @Test fun fallsBackWhenFilenameContainsOnlyPathSeparators() {
        assertEquals("download.pdf", DownloadFileName.fromResponse(
            "https://example.com/download",
            "attachment; filename=\"../../\"",
            "application/pdf"
        ))
    }

@Test fun removesControlCharactersFromFilename() {
        assertEquals("safe_name.txt", DownloadFileName.fromResponse(
            "https://example.com/file",
            "attachment; filename=\"safe\\r\\n_name.txt\"",
            "text/plain"
        ))
    }

    @Test fun fallsBackWhenFilenameContainsOnlyPathSeparators() {
        assertEquals("download.pdf", DownloadFileName.fromResponse(
            "https://example.com/download",
            "attachment; filename=\"../../\"",
            "application/pdf"
        ))
    }

    @Test fun removesControlCharactersFromFilename() {
        assertEquals("safe_name.txt", DownloadFileName.fromResponse(
            "https://example.com/file",
            "attachment; filename=\"safe\r\n_name.txt\"",
            "text/plain"
        ))
    }

    @Test fun fallsBackWhenFilenameContainsOnlyPathSeparators() {
        assertEquals("download.pdf", DownloadFileName.fromResponse(
            "https://example.com/download",
            "attachment; filename=\"../../\"",
            "application/pdf"
        ))
    }
}
