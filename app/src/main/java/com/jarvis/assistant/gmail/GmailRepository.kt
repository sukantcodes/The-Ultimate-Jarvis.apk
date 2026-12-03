package com.jarvis.assistant.gmail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * High-level repository for all Gmail operations. Handles:
 * - Transparent OAuth token acquisition & one-time 401 refresh retry
 * - Exponential backoff for HTTP 429 rate limits and 5xx transient failures
 * - RFC 2822 construction for replies and drafts
 * - Duplicate-send protection (in-flight + idempotency cache)
 * - Safety guards preventing email deletion (`TRASH` label rejected)
 */
class GmailRepository(
    private val apiService: GmailApiService,
    private val tokenProvider: suspend (forceRefresh: Boolean) -> GmailAuthManager.TokenOutcome,
    private val onUnauthorizedToken: suspend (String) -> Unit = {}
) {
    private val sendMutex = Mutex()
    private val recentSends = ConcurrentHashMap<String, RecentSendEntry>()

    private data class RecentSendEntry(
        val sentAtMs: Long,
        val result: GmailSendResult
    )

    suspend fun searchThreads(
        query: String,
        maxResults: Int = 50,
        pageToken: String? = null
    ): Result<GmailSearchResult> = withAuthorizedRetry { token, _ ->
        apiService.searchThreads(
            accessToken = token,
            query = query,
            maxResults = maxResults,
            pageToken = pageToken
        )
    }

    /** Convenience paginated search collecting up to [maxResults] threads cleanly. */
    suspend fun searchThreadsPaginated(
        query: String,
        maxResults: Int = 50
    ): Result<GmailSearchResult> = withContext(Dispatchers.IO) {
        val target = maxResults.coerceIn(1, 250)
        val collected = ArrayList<GmailThreadSummary>(target)
        var pageToken: String? = null
        var lastEstimate = 0
        var pages = 0
        while (collected.size < target && pages < 6) {
            val remaining = (target - collected.size).coerceAtMost(100)
            val pageRes = searchThreads(query = query, maxResults = remaining, pageToken = pageToken)
            val page = pageRes.getOrElse { return@withContext Result.failure(it) }
            lastEstimate = page.resultSizeEstimate
            for (item in page.threads) {
                if (collected.none { it.threadId == item.threadId }) {
                    collected.add(item)
                }
                if (collected.size >= target) break
            }
            pageToken = page.nextPageToken
            pages++
            if (pageToken.isNullOrBlank()) break
        }
        Result.success(
            GmailSearchResult(
                threads = collected,
                nextPageToken = pageToken,
                resultSizeEstimate = lastEstimate.coerceAtLeast(collected.size)
            )
        )
    }

    suspend fun getThread(threadId: String): Result<GmailThread> = withAuthorizedRetry { token, email ->
        apiService.getThread(accessToken = token, threadId = threadId, userEmail = email)
    }

    suspend fun replyToEmail(
        threadId: String,
        to: String,
        subject: String,
        body: String,
        inReplyToMessageId: String? = null,
        references: String? = null,
        idempotencyKey: String? = null
    ): Result<GmailSendResult> = withContext(Dispatchers.IO) {
        val cleanThreadId = threadId.trim()
        val cleanTo = GmailThreadParser.sanitizeHeaderValue(to)
        val cleanSubject = GmailThreadParser.sanitizeHeaderValue(subject)
        val cleanBody = body.trim()
        if (cleanThreadId.isEmpty()) {
            return@withContext Result.failure(GmailOperationException(GmailError.BadRequest("threadId is required to send a reply.")))
        }
        if (cleanTo.isEmpty() || !cleanTo.contains("@")) {
            return@withContext Result.failure(GmailOperationException(GmailError.BadRequest("A valid recipient email address (to) is required.")))
        }
        if (cleanBody.isEmpty()) {
            return@withContext Result.failure(GmailOperationException(GmailError.BadRequest("Reply body cannot be empty.")))
        }

        val dedupeKey = idempotencyKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: computeSendFingerprint(cleanThreadId, cleanTo, cleanSubject, cleanBody)

        sendMutex.withLock {
            pruneOldSends()
            recentSends[dedupeKey]?.let { prev ->
                return@withContext Result.success(prev.result.copy(deduplicated = true))
            }

            // Fill missing In-Reply-To / References automatically from thread metadata if caller omitted it.
            var resolvedReplyTo = inReplyToMessageId?.trim()?.takeIf { it.isNotEmpty() }
            var resolvedRefs = references?.trim()?.takeIf { it.isNotEmpty() }
            if (resolvedReplyTo == null) {
                getThread(cleanThreadId).getOrNull()?.let { thread ->
                    val targetMsg = thread.latestIncomingMessage ?: thread.messages.lastOrNull()
                    resolvedReplyTo = targetMsg?.rfcMessageId
                    if (resolvedRefs == null) resolvedRefs = targetMsg?.references
                }
            }

            val rawBytes = GmailThreadParser.buildRfc2822Message(
                to = cleanTo,
                subject = cleanSubject,
                body = cleanBody,
                inReplyToMessageId = resolvedReplyTo,
                references = resolvedRefs,
                isReply = true
            )
            val encoded = GmailThreadParser.encodeBase64Url(rawBytes)
            val sent = withAuthorizedRetry { token, _ ->
                apiService.sendMessage(
                    accessToken = token,
                    rawRfc2822Base64Url = encoded,
                    threadId = cleanThreadId
                )
            }
            sent.onSuccess { res ->
                recentSends[dedupeKey] = RecentSendEntry(System.currentTimeMillis(), res)
            }
            sent
        }
    }

    suspend fun createDraft(
        threadId: String? = null,
        to: String,
        subject: String,
        body: String,
        inReplyToMessageId: String? = null,
        references: String? = null
    ): Result<GmailDraftResult> = withContext(Dispatchers.IO) {
        val cleanThreadId = threadId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanTo = GmailThreadParser.sanitizeHeaderValue(to)
        val cleanSubject = GmailThreadParser.sanitizeHeaderValue(subject)
        val cleanBody = body.trim()
        if (cleanTo.isEmpty() || !cleanTo.contains("@")) {
            return@withContext Result.failure(GmailOperationException(GmailError.BadRequest("A valid recipient email address (to) is required.")))
        }
        if (cleanBody.isEmpty()) {
            return@withContext Result.failure(GmailOperationException(GmailError.BadRequest("Draft body cannot be empty.")))
        }

        var resolvedReplyTo = inReplyToMessageId?.trim()?.takeIf { it.isNotEmpty() }
        var resolvedRefs = references?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanThreadId != null && resolvedReplyTo == null) {
            getThread(cleanThreadId).getOrNull()?.let { thread ->
                val targetMsg = thread.latestIncomingMessage ?: thread.messages.lastOrNull()
                resolvedReplyTo = targetMsg?.rfcMessageId
                if (resolvedRefs == null) resolvedRefs = targetMsg?.references
            }
        }

        val rawBytes = GmailThreadParser.buildRfc2822Message(
            to = cleanTo,
            subject = cleanSubject,
            body = cleanBody,
            inReplyToMessageId = resolvedReplyTo,
            references = resolvedRefs,
            isReply = cleanThreadId != null
        )
        val encoded = GmailThreadParser.encodeBase64Url(rawBytes)
        withAuthorizedRetry { token, _ ->
            apiService.createDraft(
                accessToken = token,
                rawRfc2822Base64Url = encoded,
                threadId = cleanThreadId
            )
        }
    }

    suspend fun modifyThreadLabels(
        threadId: String,
        addLabels: List<String> = emptyList(),
        removeLabels: List<String> = emptyList()
    ): Result<GmailLabelModifyResult> {
        val addClean = addLabels.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val remClean = removeLabels.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (addClean.isEmpty() && remClean.isEmpty()) {
            return Result.failure(GmailOperationException(GmailError.BadRequest("At least one label to add or remove is required.")))
        }
        // Strict safety guard: never delete or move emails to TRASH automatically.
        if (addClean.any { it.equals("TRASH", ignoreCase = true) }) {
            return Result.failure(GmailOperationException(GmailError.BadRequest("Deleting or moving Gmail threads to TRASH is disabled for safety.")))
        }
        return withAuthorizedRetry { token, _ ->
            apiService.modifyThreadLabels(
                accessToken = token,
                threadId = threadId,
                addLabels = addClean,
                removeLabels = remClean
            )
        }
    }

    suspend fun getProfile(): Result<GmailProfile> = withAuthorizedRetry { token, _ ->
        apiService.getProfile(token)
    }

    private suspend fun <T> withAuthorizedRetry(
        block: suspend (accessToken: String, accountEmail: String) -> Result<T>
    ): Result<T> = withContext(Dispatchers.IO) {
        var forceRefresh = false
        var rateAttempt = 0
        var lastError: Throwable? = null

        while (rateAttempt <= MAX_TRANSIENT_RETRIES) {
            val tokenOutcome = tokenProvider(forceRefresh)
            val (token, email) = when (tokenOutcome) {
                is GmailAuthManager.TokenOutcome.Available -> tokenOutcome.accessToken to tokenOutcome.email
                is GmailAuthManager.TokenOutcome.Unavailable ->
                    return@withContext Result.failure(GmailOperationException(tokenOutcome.error))
            }

            val res = try {
                block(token, email)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(GmailOperationException(GmailErrorHandler.fromThrowable(t), t))
            }

            if (res.isSuccess) return@withContext res
            val ex = res.exceptionOrNull()
            lastError = ex
            val err = (ex as? GmailOperationException)?.error ?: GmailErrorHandler.fromThrowable(ex ?: RuntimeException("Unknown Gmail error"))

            when {
                err is GmailError.Unauthorized && !forceRefresh -> {
                    onUnauthorizedToken(token)
                    forceRefresh = true
                }
                err is GmailError.RateLimited && rateAttempt < MAX_TRANSIENT_RETRIES -> {
                    rateAttempt++
                    delay((err.retryAfterSeconds * 1_000L).coerceIn(500L, 12_000L))
                }
                err is GmailError.ServerError && rateAttempt < MAX_TRANSIENT_RETRIES -> {
                    rateAttempt++
                    delay(800L * rateAttempt)
                }
                else -> return@withContext Result.failure(ex ?: GmailOperationException(err))
            }
        }
        Result.failure(lastError ?: GmailOperationException(GmailError.Network("Gmail request exhausted retries.")))
    }

    private fun computeSendFingerprint(threadId: String, to: String, subject: String, body: String): String {
        val raw = "${threadId.trim()}|${to.lowercase(Locale.ROOT)}|${subject.lowercase(Locale.ROOT)}|${body.trim()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun pruneOldSends(nowMs: Long = System.currentTimeMillis()) {
        val it = recentSends.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowMs - entry.value.sentAtMs > DEDUPE_WINDOW_MS) {
                it.remove()
            }
        }
    }

    companion object {
        private const val MAX_TRANSIENT_RETRIES = 2
        private const val DEDUPE_WINDOW_MS = 5 * 60 * 1000L

        fun fromContext(context: android.content.Context): GmailRepository {
            val auth = GmailAuthManager(context.applicationContext)
            val api = GmailApiService(com.jarvis.assistant.provider.ProviderRuntime.transport())
            return GmailRepository(
                apiService = api,
                tokenProvider = { force -> auth.ensureValidAccessToken(force) },
                onUnauthorizedToken = { expiredToken -> auth.clearCachedTokenQuietly(expiredToken) }
            )
        }
    }
}
