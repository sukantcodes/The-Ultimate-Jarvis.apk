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
    private data class RecentSendEntry(
        val sentAtMs: Long,
        val result: GmailSendResult
    )

    private data class RecentDraftEntry(
        val createdAtMs: Long,
        val result: GmailDraftResult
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

        // Dedupe on BOTH keys: the caller's idempotency key (when it is stable across retries) and a content
        // fingerprint. Checking only the caller key never fired in practice, because the coordinator mints a
        // fresh random actionId per attempt; checking only the fingerprint would miss a retried action whose
        // body was edited. The cache/mutex are process-wide (companion), because a new repository is created
        // per tool call — per-instance state could never see the previous send.
        val fingerprint = computeSendFingerprint(cleanThreadId, cleanTo, cleanSubject, cleanBody)
        val dedupeKeys = listOfNotNull(idempotencyKey?.trim()?.takeIf { it.isNotEmpty() }, fingerprint).distinct()

        // Never reply to ourselves: when the thread's latest message is the user's own, recipient derivation
        // upstream can resolve "to" back to the user's address. Fail open if the profile lookup fails.
        val ownEmail = getProfile().getOrNull()?.emailAddress?.trim()?.lowercase(Locale.ROOT)
        val recipientEmail = GmailEvidenceExtractor.extractEmailAddress(cleanTo).ifBlank { cleanTo }
            .trim().lowercase(Locale.ROOT)
        if (!ownEmail.isNullOrBlank() && recipientEmail == ownEmail) {
            return@withContext Result.failure(
                GmailOperationException(
                    GmailError.BadRequest("Refusing to send a reply to your own address ($ownEmail). The thread's latest message appears to be yours; reply to the other participant instead.")
                )
            )
        }

        sendMutex.withLock {
            pruneOldSends()
            for (key in dedupeKeys) {
                recentSends[key]?.let { prev ->
                    return@withContext Result.success(prev.result.copy(deduplicated = true))
                }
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
            val sent = withAuthorizedRetry(idempotent = false) { token, _ ->
                apiService.sendMessage(
                    accessToken = token,
                    rawRfc2822Base64Url = encoded,
                    threadId = cleanThreadId
                )
            }
            sent.onSuccess { res ->
                val entry = RecentSendEntry(System.currentTimeMillis(), res)
                for (key in dedupeKeys) recentSends[key] = entry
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

        // Same duplicate protection as sending: an identical draft created again within the dedupe window
        // (model retry, replayed turn) returns the first draft instead of piling up copies in Drafts.
        val fingerprint = "draft:" + computeSendFingerprint(cleanThreadId.orEmpty(), cleanTo, cleanSubject, cleanBody)
        sendMutex.withLock {
            pruneOldSends()
            recentDrafts[fingerprint]?.let { prev ->
                return@withContext Result.success(prev.result)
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
            val created = withAuthorizedRetry(idempotent = false) { token, _ ->
                apiService.createDraft(
                    accessToken = token,
                    rawRfc2822Base64Url = encoded,
                    threadId = cleanThreadId
                )
            }
            created.onSuccess { res ->
                recentDrafts[fingerprint] = RecentDraftEntry(System.currentTimeMillis(), res)
            }
            created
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

    /**
     * Retries only failures that prove the request was not acted on: 401 (rejected before processing) and
     * 429 (rate-limited, not processed). A 5xx on a non-idempotent call (send/draft) is ambiguous — Gmail may
     * have accepted it and only the answer failed — so it is returned to the caller instead of replayed,
     * which would duplicate the email/draft. Idempotent calls (reads, label modify) may retry 5xx.
     */
    private suspend fun <T> withAuthorizedRetry(
        idempotent: Boolean = true,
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
                err is GmailError.ServerError && idempotent && rateAttempt < MAX_TRANSIENT_RETRIES -> {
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
        val dit = recentDrafts.entries.iterator()
        while (dit.hasNext()) {
            val entry = dit.next()
            if (nowMs - entry.value.createdAtMs > DEDUPE_WINDOW_MS) {
                dit.remove()
            }
        }
    }

    companion object {
        private const val MAX_TRANSIENT_RETRIES = 2
        private const val DEDUPE_WINDOW_MS = 5 * 60 * 1000L

        // Process-wide on purpose: fromContext() and the tool/coordinator providers create a fresh
        // GmailRepository per call, so instance fields would reset the dedupe cache every time and
        // duplicate protection would never see the previous send. The mutex also serializes sends
        // across instances, so an in-flight duplicate waits and then hits the cache.
        private val sendMutex = Mutex()
        private val recentSends = ConcurrentHashMap<String, RecentSendEntry>()
        private val recentDrafts = ConcurrentHashMap<String, RecentDraftEntry>()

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
