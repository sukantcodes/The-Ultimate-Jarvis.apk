package com.jarvis.assistant.gmail

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.PermissionPolicy
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec

/**
 * Registers all autonomous Gmail & PDF report tools into Jarvis's shared [com.jarvis.assistant.tools.ToolRegistry]
 * so both Gemini text/ChatBox tool-calling and Gemini Live voice use the exact same REST execution layer.
 */
class GmailBackgroundTool(
    private val context: Context,
    private val repositoryProvider: () -> GmailRepository = { GmailRepository.fromContext(context.applicationContext) },
    private val coordinatorProvider: () -> EmailActionCoordinator = { EmailActionCoordinator(context.applicationContext) },
    private val auditServiceProvider: () -> GmailAuditService = { GmailAuditService(context.applicationContext) }
) {
    fun all(): List<Tool> = listOf(
        SearchGmailTool(),
        ReadGmailThreadTool(),
        ReplyToEmailTool(),
        CreateGmailDraftTool(),
        ModifyGmailLabelsTool(),
        GeneratePdfReportTool()
    )

    inner class SearchGmailTool : Tool {
        override val spec = ToolSpec(
            name = "search_gmail",
            description = "Search the user's Gmail threads using standard Gmail query syntax (e.g. 'is:unread newer_than:7d', 'from:bank', 'subscription OR invoice'). Returns thread IDs, snippets, and direct Gmail links. If the result contains next_page_cursor, pass that value as page_token to fetch the next page.",
            params = listOf(
                ToolParam("query", "string", "Gmail search query (e.g., 'is:unread newer_than:7d', 'in:inbox').", required = true),
                ToolParam("max_results", "integer", "Max threads to return (1-100, default 25)."),
                ToolParam("page_token", "string", "Optional pagination token from a previous search_gmail result.")
            ),
            risk = Risk.NETWORK,
            group = PermissionPolicy.GMAIL_GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val query = args.strArg("query").orEmpty()
            if (query.isBlank()) return ToolResult.Error("query is required.")
            val maxResults = (args.intArg("max_results") ?: 25).coerceIn(1, 100)
            val pageToken = args.strArg("page_token")
            val repo = repositoryProvider()
            val res = if (!pageToken.isNullOrBlank()) {
                repo.searchThreads(query, maxResults, pageToken)
            } else {
                repo.searchThreadsPaginated(query, maxResults)
            }
            return res.fold(
                onSuccess = { found ->
                    if (found.threads.isEmpty()) {
                        val cursorLine = found.nextPageToken?.takeIf { it.isNotBlank() }
                            ?.let { "\nnext_page_cursor=$it\nMore results may exist. Call search_gmail again with page_token set to the next_page_cursor value above." }
                            .orEmpty()
                        ToolResult.Ok("No Gmail threads matched query \"$query\".$cursorLine")
                    } else {
                        val sb = StringBuilder()
                        sb.appendLine("Found ${found.threads.size} Gmail thread(s) (estimate: ${found.resultSizeEstimate}):")
                        found.threads.forEachIndexed { idx, t ->
                            val cleanSnippet = t.snippet.replace("\n", " ").take(220)
                            sb.appendLine("${idx + 1}. thread_id=${t.threadId} | link=${t.gmailUrl}")
                            if (cleanSnippet.isNotBlank()) {
                                sb.appendLine("   " + GmailThreadParser.wrapUntrustedEmailContent(cleanSnippet, "snippet:${t.threadId}"))
                            }
                        }
                        // Label is "next_page_cursor", not "next_page_token": the tool-output secret
                        // redactor masks anything shaped like token=<value>, which used to eat the real
                        // page token before the model saw it and made pagination impossible.
                        found.nextPageToken?.takeIf { it.isNotBlank() }?.let { cursor ->
                            sb.appendLine("next_page_cursor=$cursor")
                            sb.appendLine("More results exist. To fetch the next page, call search_gmail again with the same query and page_token set to the next_page_cursor value above.")
                        }
                        ToolResult.Ok(sb.toString().trim())
                    }
                },
                onFailure = { err ->
                    ToolResult.Error(err.message ?: "Failed to search Gmail.")
                }
            )
        }
    }

    inner class ReadGmailThreadTool : Tool {
        override val spec = ToolSpec(
            name = "read_gmail_thread",
            description = "Retrieve a full Gmail email thread including all headers (Subject, From, To, CC, Date, Message-ID, In-Reply-To, References), labels, decoded message bodies, attachments, and canonical Gmail URL.",
            params = listOf(
                ToolParam("thread_id", "string", "Gmail threadId (or #number such as #1 from the latest Gmail report).", required = true),
                ToolParam("max_messages", "integer", "Max messages from the thread to include (default 15).")
            ),
            risk = Risk.NETWORK,
            group = PermissionPolicy.GMAIL_GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val rawId = args.strArg("thread_id")?.trim().orEmpty()
            if (rawId.isEmpty()) return ToolResult.Error("thread_id is required.")
            val resolvedId = resolveThreadIdOrNumber(rawId) ?: rawId
            val maxMsgs = (args.intArg("max_messages") ?: 15).coerceIn(1, 50)

            return repositoryProvider().getThread(resolvedId).fold(
                onSuccess = { thread ->
                    val sb = StringBuilder()
                    sb.appendLine("Thread ID: ${thread.threadId}")
                    sb.appendLine("Gmail Link: ${thread.gmailUrl}")
                    sb.appendLine("Subject: ${GmailThreadParser.wrapUntrustedEmailContent(thread.subject, "subject:${thread.threadId}")}")
                    sb.appendLine("Labels: ${thread.labels.joinToString(", ")}")
                    sb.appendLine("Unread: ${thread.hasUnread} | Messages (${thread.messages.size}):")
                    thread.messages.takeLast(maxMsgs).forEachIndexed { idx, msg ->
                        sb.appendLine("--- Message ${idx + 1} (id=${msg.messageId}) ---")
                        sb.appendLine("From: ${msg.from}")
                        sb.appendLine("To: ${msg.to}")
                        if (msg.cc.isNotBlank()) sb.appendLine("CC: ${msg.cc}")
                        sb.appendLine("Date: ${msg.dateHeader}")
                        msg.rfcMessageId?.let { sb.appendLine("Message-ID: $it") }
                        msg.inReplyTo?.let { sb.appendLine("In-Reply-To: $it") }
                        msg.references?.let { sb.appendLine("References: $it") }
                        if (msg.attachments.isNotEmpty()) {
                            sb.appendLine("Attachments: " + msg.attachments.joinToString { "${it.filename} (${it.mimeType}, ${it.sizeBytes} bytes)" })
                        }
                        val bodyWrapped = GmailThreadParser.wrapUntrustedEmailContent(
                            msg.readableBody.ifBlank { msg.snippet },
                            "message:${msg.messageId}"
                        )
                        sb.appendLine(bodyWrapped)
                    }
                    ToolResult.Ok(sb.toString().trim())
                },
                onFailure = { err ->
                    ToolResult.Error(err.message ?: "Failed to retrieve Gmail thread $resolvedId.")
                }
            )
        }
    }

    inner class ReplyToEmailTool : Tool {
        override val spec = ToolSpec(
            name = "reply_to_email",
            description = "Prepare (in Confirmation Required mode) or send (only if Autonomous Mode is enabled AND user explicitly asked to send) an email reply on an existing Gmail thread. Always call read_gmail_thread first to get accurate thread_id, to, subject, and Message-ID.",
            params = listOf(
                ToolParam("thread_id", "string", "Gmail threadId (or #number like #1 from the latest Gmail report).", required = true),
                ToolParam("to", "string", "Recipient email address (optional if resolvable from #number or thread).", required = false),
                ToolParam("subject", "string", "Email subject line (optional if resolvable from thread).", required = false),
                ToolParam("body", "string", "Complete UTF-8 plain text email reply body.", required = true),
                ToolParam("in_reply_to_message_id", "string", "RFC 2822 Message-ID of the email being replied to."),
                ToolParam("references", "string", "RFC 2822 References header chain."),
                ToolParam("explicit_send_confirmed", "boolean", "Set true ONLY when the user explicitly instructed to send the email immediately.")
            ),
            risk = Risk.WRITE,
            group = PermissionPolicy.GMAIL_GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val rawThreadArg = args.strArg("thread_id")?.trim().orEmpty()
            val body = args.strArg("body")?.trim().orEmpty()
            if (body.isEmpty()) return ToolResult.Error("Reply body is required.")

            val numbered = parseIndex(rawThreadArg)?.let { GmailAuditService.resolveNumberedReplyTarget(context, it) }
            val resolvedThreadId = numbered?.threadId ?: rawThreadArg
            if (resolvedThreadId.isBlank()) return ToolResult.Error("thread_id is required.")

            var to = args.strArg("to")?.trim().orEmpty()
            var subject = args.strArg("subject")?.trim().orEmpty()
            var inReplyTo = args.strArg("in_reply_to_message_id")?.trim()
            var refs = args.strArg("references")?.trim()

            if (numbered != null) {
                if (to.isBlank()) to = numbered.senderEmail.ifBlank { GmailEvidenceExtractor.extractEmailAddress(numbered.senderRaw) }
                if (subject.isBlank()) subject = numbered.subject
                if (inReplyTo.isNullOrBlank()) inReplyTo = numbered.replyToMessageId
                if (refs.isNullOrBlank()) refs = numbered.referencesHeader
            }

            // Always look at the thread when possible: the recipient must be the other participant, never
            // the user. Deriving "to" from the latest message replies to yourself whenever your own message
            // is last, so only the latest *incoming* message may supply the recipient, and a resolved "to"
            // that matches one of the user's own addresses in the thread is refused outright.
            val thread = repositoryProvider().getThread(resolvedThreadId).getOrNull()
            if (thread != null) {
                val target = thread.latestIncomingMessage?.takeIf { !it.isFromUser }
                if (to.isBlank()) {
                    if (target == null) {
                        return ToolResult.Error("Thread $resolvedThreadId has no incoming message to reply to (its messages are all from you), so there is no recipient other than yourself. Pass an explicit 'to' if you meant to write to someone else.")
                    }
                    to = GmailEvidenceExtractor.extractEmailAddress(target.from).ifBlank { target.from }
                }
                if (subject.isBlank()) subject = thread.subject
                if (inReplyTo.isNullOrBlank()) inReplyTo = target?.rfcMessageId
                    ?: thread.messages.lastOrNull()?.rfcMessageId
                if (refs.isNullOrBlank()) refs = target?.references
                    ?: thread.messages.lastOrNull()?.references

                val ownAddresses = thread.messages.filter { it.isFromUser }
                    .map { GmailEvidenceExtractor.extractEmailAddress(it.from).ifBlank { it.from }.trim().lowercase() }
                    .filter { it.contains("@") }.toSet()
                val recipient = GmailEvidenceExtractor.extractEmailAddress(to).ifBlank { to }.trim().lowercase()
                if (recipient in ownAddresses) {
                    return ToolResult.Error("Refusing to reply to your own address ($recipient) on thread $resolvedThreadId. Reply to the other participant instead.")
                }
            }

            if (to.isBlank() || !to.contains("@")) {
                return ToolResult.Error("Could not resolve a valid recipient email address (to) for thread $resolvedThreadId.")
            }

            val explicitConfirmed = args.boolArg("explicit_send_confirmed") == true
            val userText = EmailActionCoordinator.activeUserInstructionText

            return when (
                val outcome = coordinatorProvider().prepareOrExecuteReply(
                    threadId = resolvedThreadId,
                    to = to,
                    subject = subject.ifBlank { "Reply" },
                    body = body,
                    inReplyToMessageId = inReplyTo,
                    references = refs,
                    userRequestText = userText,
                    explicitToolConfirmed = explicitConfirmed
                )
            ) {
                is EmailActionCoordinator.ReplyPreparationResult.SentAutonomously -> {
                    ToolResult.Ok(
                        "Reply SENT via Gmail.\n" +
                            "To: ${outcome.action.to}\n" +
                            "Subject: ${outcome.action.subject}\n" +
                            "Message ID: ${outcome.sendResult.messageId}\n" +
                            "Gmail Link: ${outcome.action.threadUrl}"
                    )
                }
                is EmailActionCoordinator.ReplyPreparationResult.QueuedForConfirmation -> {
                    ToolResult.Ok(
                        "Email Reply Preview Card is ready for confirmation (Action ID: ${outcome.action.actionId}). Nothing has been sent yet.\n" +
                            "To: ${outcome.action.to}\n" +
                            "Subject: ${outcome.action.subject}\n" +
                            "Body:\n${outcome.action.body}\n\n" +
                            "Ask the user to tap Send, Save Draft, or Cancel on the preview card — or say \"Yes, send it.\""
                    )
                }
                is EmailActionCoordinator.ReplyPreparationResult.Failed -> {
                    ToolResult.Error(outcome.reason)
                }
            }
        }
    }

    inner class CreateGmailDraftTool : Tool {
        override val spec = ToolSpec(
            name = "create_gmail_draft",
            description = "Create and save a Gmail draft (associated with an existing threadId or as a standalone draft). Never sends automatically.",
            params = listOf(
                ToolParam("to", "string", "Recipient email address.", required = true),
                ToolParam("subject", "string", "Subject line.", required = true),
                ToolParam("body", "string", "Draft email body.", required = true),
                ToolParam("thread_id", "string", "Optional Gmail threadId to attach this draft to."),
                ToolParam("in_reply_to_message_id", "string", "Optional RFC 2822 Message-ID."),
                ToolParam("references", "string", "Optional RFC 2822 References header.")
            ),
            risk = Risk.WRITE,
            group = PermissionPolicy.GMAIL_GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val to = args.strArg("to")?.trim().orEmpty()
            val subject = args.strArg("subject")?.trim().orEmpty()
            val body = args.strArg("body")?.trim().orEmpty()
            val threadArg = args.strArg("thread_id")?.trim()
            val resolvedThreadId = threadArg?.let { resolveThreadIdOrNumber(it) ?: it }
            val inReplyTo = args.strArg("in_reply_to_message_id")?.trim()
            val refs = args.strArg("references")?.trim()

            return repositoryProvider().createDraft(
                threadId = resolvedThreadId,
                to = to,
                subject = subject,
                body = body,
                inReplyToMessageId = inReplyTo,
                references = refs
            ).fold(
                onSuccess = { draft ->
                    val linkPart = draft.gmailUrl?.let { "\nGmail Link: $it" }.orEmpty()
                    ToolResult.Ok("Gmail draft saved.\nDraft ID: ${draft.draftId}$linkPart")
                },
                onFailure = { err ->
                    ToolResult.Error(err.message ?: "Failed creating Gmail draft.")
                }
            )
        }
    }

    inner class ModifyGmailLabelsTool : Tool {
        override val spec = ToolSpec(
            name = "modify_gmail_labels",
            description = "Add or remove Gmail labels on a thread (for example remove UNREAD, add STARRED, archive by removing INBOX). Never deletes emails.",
            params = listOf(
                ToolParam("thread_id", "string", "Target Gmail threadId.", required = true),
                ToolParam("add_labels", "array", "Label IDs to add (e.g. STARRED, IMPORTANT)."),
                ToolParam("remove_labels", "array", "Label IDs to remove (e.g. UNREAD, INBOX).")
            ),
            risk = Risk.WRITE,
            group = PermissionPolicy.GMAIL_GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val rawId = args.strArg("thread_id")?.trim().orEmpty()
            val resolvedId = resolveThreadIdOrNumber(rawId) ?: rawId
            val add = args.strListArg("add_labels")
            val remove = args.strListArg("remove_labels")

            return repositoryProvider().modifyThreadLabels(resolvedId, add, remove).fold(
                onSuccess = { res ->
                    ToolResult.Ok(
                        "Updated labels on thread ${res.threadId}.\nAdded: ${res.addedLabels}\nRemoved: ${res.removedLabels}\nCurrent labels: ${res.labelIds}\nGmail Link: ${res.gmailUrl}"
                    )
                },
                onFailure = { err ->
                    ToolResult.Error(err.message ?: "Failed modifying Gmail labels.")
                }
            )
        }
    }

    inner class GeneratePdfReportTool : Tool {
        override val spec = ToolSpec(
            name = "generate_pdf_report",
            description = "Generates a real multi-page PDF report with clickable Gmail links and attaches it directly as a downloadable card in ChatBox. Use mode='gmail_audit' for an intelligence report of recent Gmail threads, or mode='custom' with title & body.",
            params = listOf(
                ToolParam("mode", "string", "Either 'gmail_audit' (default) or 'custom'.", required = false, enumValues = listOf("gmail_audit", "custom")),
                ToolParam("query", "string", "Optional Gmail query for gmail_audit mode (default last 7 days + unread)."),
                ToolParam("max_threads", "integer", "Optional max threads to analyze (default 30, max 60)."),
                ToolParam("title", "string", "Title for custom PDF report mode."),
                ToolParam("body", "string", "Markdown/text content for custom PDF report mode."),
                ToolParam("file_name", "string", "Optional output PDF filename ending in .pdf.")
            ),
            risk = Risk.WRITE,
            group = PermissionPolicy.GMAIL_GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val mode = args.strArg("mode")?.lowercase()?.trim().orEmpty().ifBlank { "gmail_audit" }
            val auditService = auditServiceProvider()

            return if (mode == "custom") {
                val title = args.strArg("title")?.takeIf { it.isNotBlank() } ?: "Jarvis Report"
                val body = args.strArg("body")?.takeIf { it.isNotBlank() }
                    ?: return ToolResult.Error("body is required for mode='custom'.")
                val fileName = args.strArg("file_name")
                val (file, pdfMeta) = auditService.generateCustomPdfReport(title, body, fileName)
                EmailActionCoordinator.stageFileForCurrentTurn(file)
                ToolResult.Ok(
                    output = "Generated PDF report: ${file.name} (${pdfMeta.pageCount} page(s), ${file.length()} bytes). Attached as a downloadable artifact.",
                    artifacts = listOf(ToolArtifact(file.absolutePath, file.name, "application/pdf"))
                )
            } else {
                val query = args.strArg("query")?.takeIf { it.isNotBlank() } ?: GmailAuditService.DEFAULT_AUDIT_QUERY
                val maxThreads = (args.intArg("max_threads") ?: 30).coerceIn(5, 60)
                when (
                    val res = auditService.runAuditAndDeliver(
                        userPromptLabel = "Gmail Intelligence Report",
                        query = query,
                        maxThreads = maxThreads,
                        postToChatBox = false
                    )
                ) {
                    is GmailAuditService.AuditOutcome.Success -> {
                        EmailActionCoordinator.stageFileForCurrentTurn(res.pdfFile)
                        ToolResult.Ok(
                            output = res.chatMarkdown + "\n\nPDF File: ${res.pdfFile.name} (${res.pdfFile.length()} bytes)",
                            artifacts = listOf(
                                ToolArtifact(res.pdfFile.absolutePath, res.pdfFile.name, "application/pdf")
                            )
                        )
                    }
                    is GmailAuditService.AuditOutcome.SkippedNoAuth -> ToolResult.Error(res.reason)
                    is GmailAuditService.AuditOutcome.Failed -> ToolResult.Error(res.reason)
                }
            }
        }
    }

    private fun resolveThreadIdOrNumber(raw: String): String? {
        val idx = parseIndex(raw) ?: return null
        return GmailAuditService.resolveNumberedReplyTarget(context, idx)?.threadId
    }

    private fun parseIndex(raw: String): Int? {
        val trimmed = raw.trim()
        val m = Regex("""^#?(\d{1,3})$""").find(trimmed) ?: return null
        return m.groupValues[1].toIntOrNull()?.takeIf { it > 0 }
    }

    private fun JsonObject.strArg(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.intArg(name: String): Int? =
        get(name)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() }

    private fun JsonObject.boolArg(name: String): Boolean? =
        get(name)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asBoolean }.getOrNull() }

    private fun JsonObject.strListArg(name: String): List<String> =
        get(name)?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { el -> el.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() } }
            ?: emptyList()
}
