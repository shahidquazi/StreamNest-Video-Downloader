package app.streamnest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloaderDiagnosticsTest {
    @Test fun recognizesRealisticRateLimitErrors() {
        assertEquals(DownloadIssue.RATE_LIMIT, DownloaderDiagnostics.classify("HTTP Error 429: Too Many Requests"))
        assertEquals(DownloadIssue.RATE_LIMIT, DownloaderDiagnostics.classify("ERROR: HTTP 429"))
        assertEquals(DownloadIssue.RATE_LIMIT, DownloaderDiagnostics.classify("rate limited by upstream"))
        assertFalse(DownloaderDiagnostics.mayAutoRetry(DownloadIssue.RATE_LIMIT))
    }

    @Test fun doesNotBypassLoginOrAccessDenial() {
        assertEquals(DownloadIssue.AUTH_REQUIRED,
            DownloaderDiagnostics.classify("Sign in to confirm you're not a bot"))
        assertEquals(DownloadIssue.ACCESS_DENIED,
            DownloaderDiagnostics.classify("HTTP Error 403: Forbidden"))
        assertFalse(DownloaderDiagnostics.mayAutoRetry(DownloadIssue.AUTH_REQUIRED))
        assertFalse(DownloaderDiagnostics.mayAutoRetry(DownloadIssue.ACCESS_DENIED))
    }

    @Test fun allowsOnlyTemporaryNetworkRetry() {
        val issue = DownloaderDiagnostics.classify("Connection reset by peer")
        assertEquals(DownloadIssue.NETWORK, issue)
        assertTrue(DownloaderDiagnostics.mayAutoRetry(issue))
        assertEquals(DownloadIssue.UNSUPPORTED_SOURCE,
            DownloaderDiagnostics.classify("Unsupported URL"))
    }
}
