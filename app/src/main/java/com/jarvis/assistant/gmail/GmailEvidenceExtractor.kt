package com.jarvis.assistant.gmail

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern

/** Analyzed metadata for a single Gmail thread inside an intelligence audit. */
data class AnalyzedThreadItem(
    val index: Int,
    val threadId: String,
    val subject: String,
    val senderName: String,
    val senderEmail: String,
    val senderRaw: String,
    val category: EmailCategory,
    val dateFormatted: String,
    val timestampMs: Long,
    val isUnread: Boolean,
    val needsReply: Boolean,
    val urgencyScore: Int,
    val summary: String,
    val actionSuggested: String,
    val amountDetected: String?,
    val isMandateVerification: Boolean,
    val isRecurringSubscription: Boolean,
    val gmailUrl: String,
    val replyToMessageId: String?,
    val referencesHeader: String?
)

enum class EmailCategory(val label: String) {
    IMPORTANT_UNREAD("Important Unread"),
    PENDING_MATTER("Pending Matters & Deadlines"),
    FINANCIAL("Financial Alerts & Banking"),
    SUBSCRIPTION("Subscriptions & Memberships"),
    MANDATE("UPI / AutoPay Mandate Activity"),
    NEEDS_REPLY("Awaiting Your Reply"),
    LOW_PRIORITY("Low-Priority / Promotional")
}

data class GmailAuditReportData(
    val reportTitle: String,
    val accountEmail: String,
    val windowLabel: String,
    val generatedAtMs: Long,
    val totalThreadsScanned: Int,
    val importantUnread: List<AnalyzedThreadItem>,
    val pendingMatters: List<AnalyzedThreadItem>,
    val financialAlerts: List<AnalyzedThreadItem>,
    val subscriptions: List<AnalyzedThreadItem>,
    val mandatePings: List<AnalyzedThreadItem>,
    val awaitingReply: List<AnalyzedThreadItem>,
    val lowPriorityCount: Int,
    val executiveSummary: String = ""
)

/**
 * Deterministic email classifier, financial/mandate signal parser, and prompt-injection-safe
 * evidence builder for Gmail intelligence reports.
 */
object GmailEvidenceExtractor {

    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val AMOUNT_REGEX = Regex("""(?i)(?:₹|INR|Rs\.?|\$|USD|EUR|€|£)\s*\d[\d,]*(?:\.\d{1,2})?""")

    private val PROMO_KEYWORDS = listOf(
        "unsubscribe", "sale", "discount", "% off", "offer ends", "promo code", "coupon",
        "newsletter", "marketing", "weekly digest", "deal of the day", "black friday", "flash sale"
    )
    private val NO_REPLY_HINTS = listOf(
        "noreply", "no-reply", "donotreply", "do-not-reply", "mailer-daemon", "notifications@",
        "automated@", "updates@", "alerts@", "newsletter@", "support@youtube.com"
    )
    private val URGENCY_KEYWORDS = listOf(
        "urgent", "action required", "deadline", "overdue", "due date", "expires today",
        "final notice", "verify", "security alert", "unusual sign-in", "interview",
        "offer letter", "contract", "tax", "compliance", "respond by", "follow up", "pending"
    )
    private val FINANCIAL_KEYWORDS = listOf(
        "debited", "credited", "bank", "statement", "transaction", "upi", "neft", "imps",
        "rtgs", "credit card", "debit card", "invoice", "receipt", "payment", "refund",
        "emi", "loan", "salary", "payout", "tax", "gst"
    )
    private val MANDATE_KEYWORDS = listOf(
        "mandate", "autopay", "e-mandate", "auto-debit", "standing instruction",
        "pre-debit", "si hub", "upi mandate", "validation charge", "tokenization",
        "verification amount"
    )
    private val SUBSCRIPTION_KEYWORDS = listOf(
        "subscription", "renewal", "membership", "plan", "netflix", "spotify", "youtube premium",
        "apple", "google one", "icloud", "chatgpt", "openai", "claude", "anthropic",
        "amazon prime", "adobe", "microsoft 365", "github", "figma", "notion", "vercel",
        "monthly billing", "annual plan", "recurring", "will be charged"
    )

    fun analyzeThreads(
        threads: List<GmailThread>,
        accountEmail: String,
        windowLabel: String,
        generatedAtMs: Long = System.currentTimeMillis()
    ): GmailAuditReportData {
        val dateFmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.US)

        val analyzedAll = threads.sortedByDescending { it.latestDateMs }.mapIndexed { idx, thread ->
            val lastMsg = thread.messages.lastOrNull()
            val incoming = thread.latestIncomingMessage ?: lastMsg
            val senderRaw = incoming?.from?.takeIf { it.isNotBlank() }
                ?: thread.participants.firstOrNull().orEmpty()
            val senderEmail = extractEmailAddress(senderRaw)
            val senderName = extractSenderDisplayName(senderRaw, senderEmail)

            val combined = buildString {
                append(thread.subject).append('\n')
                append(senderRaw).append('\n')
                append(thread.snippet).append('\n')
                incoming?.readableBody?.take(2000)?.let { append(it) }
            }
            val lower = combined.lowercase(Locale.ROOT)
            val amountStr = extractPrimaryAmount(combined)
            val amountNumeric = parseAmountNumber(amountStr)

            val isNoReply = NO_REPLY_HINTS.any { senderEmail.lowercase(Locale.ROOT).contains(it) }
            val isPromoLabel = thread.labels.contains("CATEGORY_PROMOTIONS") || thread.labels.contains("CATEGORY_SOCIAL")
            val isPromoText = PROMO_KEYWORDS.count { lower.contains(it) } >= 2
            val isUrgent = URGENCY_KEYWORDS.any { lower.contains(it) }
            val hasFinancialSignal = FINANCIAL_KEYWORDS.any { lower.contains(it) } || amountStr != null
            val hasMandateKeyword = MANDATE_KEYWORDS.any { lower.contains(it) }
            val hasSubKeyword = SUBSCRIPTION_KEYWORDS.any { lower.contains(it) }

            val isMicroMandate = (hasMandateKeyword && (amountNumeric == null || amountNumeric <= 5.0)) ||
                (hasFinancialSignal && amountNumeric != null && amountNumeric <= 5.0 &&
                    (lower.contains("verify") || lower.contains("mandate") || lower.contains("autopay") || lower.contains("registration")))

            val isRecurringSubscription = hasSubKeyword && !isMicroMandate && !isPromoLabel

            val lastFromUser = lastMsg?.isFromUser == true
            val looksQuestionOrRequest = lower.contains("?") ||
                listOf("please let me know", "could you", "can you", "reply", "confirm", "schedule", "follow up", "waiting for", "kindly share")
                    .any { lower.contains(it) }
            val needsReply = !lastFromUser && !isNoReply && !isPromoLabel && !isPromoText &&
                (thread.labels.contains("INBOX") && (thread.hasUnread || looksQuestionOrRequest || isUrgent))

            val category = when {
                isMicroMandate -> EmailCategory.MANDATE
                isRecurringSubscription -> EmailCategory.SUBSCRIPTION
                hasFinancialSignal && !isPromoText -> EmailCategory.FINANCIAL
                needsReply -> EmailCategory.NEEDS_REPLY
                isUrgent && !isPromoText -> EmailCategory.PENDING_MATTER
                thread.hasUnread && !isPromoLabel && !isPromoText -> EmailCategory.IMPORTANT_UNREAD
                isPromoLabel || isPromoText -> EmailCategory.LOW_PRIORITY
                thread.labels.contains("IMPORTANT") || thread.hasUnread -> EmailCategory.IMPORTANT_UNREAD
                else -> EmailCategory.LOW_PRIORITY
            }

            val urgencyScore = computeUrgencyScore(
                unread = thread.hasUnread,
                urgent = isUrgent,
                needsReply = needsReply,
                financial = hasFinancialSignal && !isMicroMandate,
                promo = isPromoLabel || isPromoText,
                isMicroMandate = isMicroMandate
            )

            val summaryText = thread.snippet.ifBlank {
                incoming?.readableBody?.lines()?.firstOrNull { it.isNotBlank() }.orEmpty()
            }.take(220).ifBlank { thread.subject }

            val actionSuggested = when {
                isMicroMandate -> "UPI/AutoPay mandate ping (${amountStr ?: "₹1-₹2"}). No urgent action unless unexpected."
                isRecurringSubscription -> "Verify recurring subscription (${amountStr ?: "check cycle"}) & cancel if unused."
                category == EmailCategory.FINANCIAL -> "Review financial notification (${amountStr ?: "transaction detail"})."
                needsReply -> "Reply suggested to $senderName."
                isUrgent -> "Time-sensitive follow-up recommended."
                else -> if (thread.hasUnread) "Unread inbox item for review." else "Informational only."
            }

            AnalyzedThreadItem(
                index = idx + 1,
                threadId = thread.threadId,
                subject = thread.subject,
                senderName = senderName,
                senderEmail = senderEmail,
                senderRaw = senderRaw,
                category = category,
                dateFormatted = if (thread.latestDateMs > 0L) dateFmt.format(Date(thread.latestDateMs)) else "",
                timestampMs = thread.latestDateMs,
                isUnread = thread.hasUnread,
                needsReply = needsReply,
                urgencyScore = urgencyScore,
                summary = summaryText,
                actionSuggested = actionSuggested,
                amountDetected = amountStr,
                isMandateVerification = isMicroMandate,
                isRecurringSubscription = isRecurringSubscription,
                gmailUrl = thread.gmailUrl,
                replyToMessageId = incoming?.rfcMessageId,
                referencesHeader = incoming?.references
            )
        }

        val importantUnread = analyzedAll.filter { it.isUnread && it.category != EmailCategory.LOW_PRIORITY }
            .sortedByDescending { it.urgencyScore }
        val pendingMatters = analyzedAll.filter {
            it.category == EmailCategory.PENDING_MATTER || it.urgencyScore >= 70
        }.sortedByDescending { it.urgencyScore }
        val financialAlerts = analyzedAll.filter {
            it.category == EmailCategory.FINANCIAL || (it.amountDetected != null && !it.isMandateVerification && it.category != EmailCategory.LOW_PRIORITY)
        }.sortedByDescending { it.timestampMs }
        val subscriptions = analyzedAll.filter { it.isRecurringSubscription }
            .sortedByDescending { it.timestampMs }
        val mandatePings = analyzedAll.filter { it.isMandateVerification }
            .sortedByDescending { it.timestampMs }

        // Assign clean sequential reply numbers #1, #2, #3... for "Reply to #1"
        var replyCounter = 1
        val awaitingReply = analyzedAll
            .filter { it.needsReply }
            .sortedByDescending { it.urgencyScore }
            .map { item -> item.copy(index = replyCounter++) }

        val lowPriorityCount = analyzedAll.count { it.category == EmailCategory.LOW_PRIORITY }

        return GmailAuditReportData(
            reportTitle = "Jarvis Autonomous Gmail Intelligence Report",
            accountEmail = accountEmail.ifBlank { "Connected Gmail" },
            windowLabel = windowLabel,
            generatedAtMs = generatedAtMs,
            totalThreadsScanned = analyzedAll.size,
            importantUnread = importantUnread,
            pendingMatters = pendingMatters,
            financialAlerts = financialAlerts,
            subscriptions = subscriptions,
            mandatePings = mandatePings,
            awaitingReply = awaitingReply,
            lowPriorityCount = lowPriorityCount
        )
    }

    /** Formats grounded, untrusted-delimited digest for Gemini intelligence synthesis. */
    fun buildPromptContextForGemini(data: GmailAuditReportData): String {
        val sb = StringBuilder()
        sb.appendLine("GMAIL AUDIT SNAPSHOT FOR ${data.accountEmail} (${data.windowLabel})")
        sb.appendLine("Total Threads Scanned: ${data.totalThreadsScanned}")
        sb.appendLine("Important Unread: ${data.importantUnread.size}, Pending Matters: ${data.pendingMatters.size}, Financial: ${data.financialAlerts.size}, Subscriptions: ${data.subscriptions.size}, Mandate Pings: ${data.mandatePings.size}, Awaiting Reply: ${data.awaitingReply.size}, Low-Priority/Promo: ${data.lowPriorityCount}")
        sb.appendLine()
        val sampleItems = (data.awaitingReply + data.pendingMatters + data.financialAlerts + data.subscriptions + data.mandatePings + data.importantUnread)
            .distinctBy { it.threadId }
            .take(28)
        for (item in sampleItems) {
            val tag = if (item.needsReply) "#${item.index} " else ""
            val content = "[$tag${item.category.label}] Subject: ${item.subject} | From: ${item.senderRaw} | Date: ${item.dateFormatted} | Amount: ${item.amountDetected ?: "none"} | MandatePing: ${item.isMandateVerification} | Snippet: ${item.summary} | Link: ${item.gmailUrl}"
            sb.appendLine(GmailThreadParser.wrapUntrustedEmailContent(content, "thread:${item.threadId}"))
        }
        return sb.toString()
    }

    /** Builds deterministic executive markdown report (Output A) for ChatBox when online or fallback. */
    fun buildChatReportMarkdown(data: GmailAuditReportData, aiNarrative: String? = null): String {
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy • hh:mm a", Locale.US)
        val sb = StringBuilder()
        sb.appendLine("## 📧 Jarvis Weekly Gmail Intelligence Report")
        sb.appendLine("**Account:** `${data.accountEmail}` • **Window:** ${data.windowLabel}")
        sb.appendLine("**Generated:** ${fmt.format(Date(data.generatedAtMs))} • **Threads Analyzed:** ${data.totalThreadsScanned}")
        sb.appendLine()

        if (!aiNarrative.isNullOrBlank()) {
            sb.appendLine("### Executive Intelligence Summary")
            sb.appendLine(aiNarrative.trim())
            sb.appendLine()
        } else {
            sb.appendLine("### Executive Summary")
            sb.appendLine(buildDefaultExecutiveSummary(data))
            sb.appendLine()
        }

        if (data.awaitingReply.isNotEmpty()) {
            sb.appendLine("### ✉️ Replies Needed (Say `\"Reply to #1\"` to draft/send)")
            for (item in data.awaitingReply.take(8)) {
                sb.appendLine("- **#${item.index} — ${item.subject}** from **${item.senderName}** (`${item.senderEmail.ifBlank { item.senderRaw }}`)")
                sb.appendLine("  ${item.summary.take(160)} — [Open in Gmail](${item.gmailUrl})")
            }
            sb.appendLine()
        }

        if (data.pendingMatters.isNotEmpty()) {
            sb.appendLine("### ⏳ Pending Matters & Deadlines (${data.pendingMatters.size})")
            for (item in data.pendingMatters.take(8)) {
                sb.appendLine("- **${item.subject}** (${item.senderName} • ${item.dateFormatted}) — ${item.actionSuggested} [Open](${item.gmailUrl})")
            }
            sb.appendLine()
        }

        if (data.importantUnread.isNotEmpty()) {
            sb.appendLine("### 🔔 Important Unread Highlights (${data.importantUnread.size})")
            for (item in data.importantUnread.take(8)) {
                sb.appendLine("- **${item.subject}** — ${item.senderName} (${item.dateFormatted}) [Open](${item.gmailUrl})")
            }
            sb.appendLine()
        }

        if (data.financialAlerts.isNotEmpty() || data.subscriptions.isNotEmpty() || data.mandatePings.isNotEmpty()) {
            sb.appendLine("### 💳 Financial Notifications, Subscriptions & Mandates")
            for (sub in data.subscriptions.take(8)) {
                val amt = sub.amountDetected?.let { " • **$it**" } ?: ""
                sb.appendLine("- **Subscription:** ${sub.subject} (${sub.senderName})$amt — [Open](${sub.gmailUrl})")
            }
            for (fin in data.financialAlerts.take(8)) {
                val amt = fin.amountDetected?.let { " • **$it**" } ?: ""
                sb.appendLine("- **Financial Alert:** ${fin.subject} (${fin.senderName})$amt — [Open](${fin.gmailUrl})")
            }
            for (mand in data.mandatePings.take(6)) {
                val amt = mand.amountDetected ?: "Micro verification"
                sb.appendLine("- **Mandate Verification Ping ($amt):** ${mand.subject} (${mand.senderName}) — _Separated from active subscriptions._ [Open](${mand.gmailUrl})")
            }
            sb.appendLine()
        }

        sb.appendLine("### 🗂 Low-Priority & Promotional Volume")
        sb.appendLine("${data.lowPriorityCount} promotional/social/automated newsletter threads detected and excluded from priority alerts.")
        sb.appendLine()
        sb.appendLine("📎 **PDF Report attached below** with clickable Gmail thread links.")
        return sb.toString().trim()
    }

    fun buildDefaultExecutiveSummary(data: GmailAuditReportData): String {
        val parts = ArrayList<String>()
        parts.add("Scanned ${data.totalThreadsScanned} recent threads in ${data.windowLabel}.")
        if (data.awaitingReply.isNotEmpty()) {
            parts.add("${data.awaitingReply.size} conversation(s) appear to await your reply (ranked #1–#${data.awaitingReply.size}).")
        } else {
            parts.add("No urgent unanswered personal/business replies were detected.")
        }
        if (data.subscriptions.isNotEmpty() || data.mandatePings.isNotEmpty()) {
            parts.add("Identified ${data.subscriptions.size} recurring subscription notice(s) and separated ${data.mandatePings.size} ₹1–₹2/micro mandate ping(s).")
        }
        if (data.financialAlerts.isNotEmpty()) {
            parts.add("Flagged ${data.financialAlerts.size} bank/transaction notification(s).")
        }
        return parts.joinToString(" ")
    }

    private fun computeUrgencyScore(
        unread: Boolean,
        urgent: Boolean,
        needsReply: Boolean,
        financial: Boolean,
        promo: Boolean,
        isMicroMandate: Boolean
    ): Int {
        var score = 15
        if (unread) score += 25
        if (urgent) score += 35
        if (needsReply) score += 25
        if (financial) score += 15
        if (isMicroMandate) score -= 20
        if (promo) score -= 45
        return score.coerceIn(0, 100)
    }

    internal fun extractEmailAddress(raw: String): String =
        EMAIL_REGEX.find(raw)?.value?.trim().orEmpty()

    internal fun extractSenderDisplayName(raw: String, email: String): String {
        val cleaned = raw.replace("<$email>", "", ignoreCase = true)
            .replace("\"", "")
            .replace("<", "")
            .replace(">", "")
            .trim()
        return cleaned.ifBlank { email.substringBefore('@').ifBlank { raw } }
    }

    internal fun extractPrimaryAmount(text: String): String? =
        AMOUNT_REGEX.find(text)?.value?.replace(Regex("\\s+"), " ")?.trim()

    internal fun parseAmountNumber(amountStr: String?): Double? {
        if (amountStr.isNullOrBlank()) return null
        val m = Regex("""(\d[\d,]*(?:\.\d{1,2})?)""").find(amountStr) ?: return null
        return m.groupValues[1].replace(",", "").toDoubleOrNull()
    }
}
