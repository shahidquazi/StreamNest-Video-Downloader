package app.streamnest

/** Interprets downloader failures without attempting to defeat a website's access controls. */
internal enum class DownloadIssue {
    RATE_LIMIT,
    AUTH_REQUIRED,
    ACCESS_DENIED,
    UNSUPPORTED_SOURCE,
    NETWORK,
    OTHER,
}

internal object DownloaderDiagnostics {
    fun classify(message: String): DownloadIssue {
        val value = message.lowercase()
        return when {
            Regex("""(?:http\s*(?:error|status)?\s*[:=]?\s*429|too many requests|rate limit(?:ed|ing)?)""")
                .containsMatchIn(value) -> DownloadIssue.RATE_LIMIT
            listOf("sign in", "login required", "login to confirm", "not a bot",
                "authentication required", "requires authentication").any { it in value } ->
                DownloadIssue.AUTH_REQUIRED
            Regex("""(?:http\s*(?:error|status)?\s*[:=]?\s*403|forbidden)""")
                .containsMatchIn(value) -> DownloadIssue.ACCESS_DENIED
            listOf("unsupported url", "no suitable extractor", "unsupported site").any { it in value } ->
                DownloadIssue.UNSUPPORTED_SOURCE
            listOf("timed out", "connection reset", "network is unreachable",
                "unable to download webpage", "could not resolve host").any { it in value } ->
                DownloadIssue.NETWORK
            else -> DownloadIssue.OTHER
        }
    }

    fun userMessage(message: String): String = when (classify(message)) {
        DownloadIssue.RATE_LIMIT ->
            "Source returned HTTP 429. Stop repeated requests and retry later; switching to a local authorized file is safer."
        DownloadIssue.AUTH_REQUIRED ->
            "This source requires sign-in or confirmation. Use its official website or an authorized local video."
        DownloadIssue.ACCESS_DENIED ->
            "The source denied this request (403). No automatic bypass will be attempted."
        DownloadIssue.UNSUPPORTED_SOURCE ->
            "The current downloader does not support this source or URL."
        DownloadIssue.NETWORK ->
            "Network request failed. Check connection and retry when available."
        DownloadIssue.OTHER ->
            message.ifBlank { "Processing failed; verify the source link." }.take(220)
    }

    /** Backoff is only considered for temporary network failures, not 429 or authentication. */
    fun mayAutoRetry(issue: DownloadIssue): Boolean = issue == DownloadIssue.NETWORK
}
