package com.jarvis.assistant.identity

import java.util.Locale

/**
 * Natural-language voice command router for summoning, switching, and delegating across all 9 AI identities.
 *
 * Pure Kotlin (zero Android deps) so it is thoroughly unit-tested on the JVM.
 *
 * Core safety guarantees:
 * - Distinguishes SWITCH ("Switch to Ares", "Jarvis, call Vision") from DELEGATE ("Ask Friday to summarize this").
 * - Preserves the user's original query verbatim for delegation.
 * - Rejects incidental mentions of ordinary English words like "vision", "friday", "edit", "half", "areas".
 * - Works naturally across English, Hindi, and Hinglish (including Devanagari spellings).
 */
object AIIdentityCommandRouter {

    sealed class RouteDecision {
        object None : RouteDecision()
        data class SwitchIdentity(
            val target: AIIdentityId,
            val originalText: String,
            val reason: String
        ) : RouteDecision()
        data class DelegateRequest(
            val target: AIIdentityId,
            val query: String,
            val originalText: String,
            val restorePrevious: Boolean = true
        ) : RouteDecision()
    }

    /** Phonetic & multilingual aliases as speech recognition commonly transcribes them. */
    private val aliasPatterns: Map<AIIdentityId, String> = linkedMapOf(
        AIIdentityId.ULTRON to "(?:ultron|ultra+on|altron|ultr+an|ult+r[ao]n|ul+[ie]tra+n|अल्ट्रोन|उल्ट्रोन|अलट्रॉन|उलट्रॉन)",
        AIIdentityId.KYRAA to "(?:ky+a*r+a+|ki+a*r+a+|ki+y+a+r+a+|ka+i+r+a+|ka+y+r+a+|kai[\\s-]?ra+h?|क्यारा|कायरा|कीरा|कियारा|किआरा|कैरा|काइरा)",
        AIIdentityId.VISION to "(?:vision|vij+an|vish+an|विज़न|विजन|विशन)",
        AIIdentityId.EDITH to "(?:e\\.?d\\.?i\\.?t\\.?h\\.?|edith|edis|idith|eedeeth|ईडिथ|एडिथ|इडिथ)",
        AIIdentityId.ARES to "(?:ares|aress|air+e?s|एरेस|अरेस|एरीस)",
        AIIdentityId.FRIDAY to "(?:friday|fri-day|fryday|फ्राइडे|फ्राईडे)",
        AIIdentityId.K2 to "(?:k[\\s-]?2|k[\\s-]?two|kay[\\s-]?two|के[\\s-]?2|के[\\s-]?टू)",
        AIIdentityId.HAL to "(?:hal(?:[\\s-]?9000)?|हॉल\\s*9000|हाल\\s*9000|हॉल)",
        AIIdentityId.VENOM to "(?:venom|venum|वेनम|वीनम|वेनॉम)",
        AIIdentityId.JARVIS to "(?:jarvis|jervis|jarvish|jarwis|जार्विस|जारविस|जारवीस)"
    )

    private val compiledNames: Map<AIIdentityId, Regex> = aliasPatterns.mapValues { (_, pat) ->
        Regex("(?<![\\p{L}\\p{N}])$pat(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    }

    /** Optional leading addressee prefix stripped before matching ("Jarvis, call Vision"). */
    private val leadingAddressPrefix = Regex(
        "^(?:hey|hi|hello|ok|okay|suno|sunno|sun|हे|हेलो|हैलो|सुनो|सुन)?[\\s,]*(?:${aliasPatterns.values.joinToString("|")})?[\\s,:;!-]+",
        RegexOption.IGNORE_CASE
    )

    /**
     * Explicit delegation patterns capturing (1) identity alias and (2) remaining request.
     * Supports English + Hinglish.
     */
    private val delegatePatterns: List<Pair<AIIdentityId, List<Regex>>> = compiledNames.keys.associateWith { id ->
        val name = aliasPatterns.getValue(id)
        listOf(
            // "ask Vision to explain X", "tell Edith to scan X", "have Ares debug X"
            Regex("^(?:please\\s+)?(?:ask|tell|have|get)\\s+$name\\s+(?:to\\s+)?(.+)$", RegexOption.IGNORE_CASE),
            // "let Friday handle this", "let Vision answer that"
            Regex("^(?:please\\s+)?let\\s+$name\\s+(handle|answer|do|solve|review|explain|analyze|analyse|check|debug|summarize|summarise|write|take care of)(.*)$", RegexOption.IGNORE_CASE),
            // "Vision, explain X" / "Friday: summarize this" / "Hey Ares, debug this code"
            Regex("^(?:hey|hi|hello|ok|okay|suno)?[\\s,]*$name\\s*[,:]\\s*(.{4,})$", RegexOption.IGNORE_CASE),
            // Hinglish: "Vision se pucho X", "Friday ko bolo X"
            Regex("^$name\\s+(?:se\\s+pucho|se\\s+poocho|ko\\s+bolo|se\\s+karwao|se\\s+puchho)\\s+(.+)$", RegexOption.IGNORE_CASE),
            // Devanagari: "विज़न से पूछो X", "फ्राइडे को बोलो X"
            Regex("^$name\\s+(?:से\\s+पूछो|को\\s+बोलो|से\\s+करवाओ)\\s+(.+)$", RegexOption.IGNORE_CASE)
        )
    }.toList()

    /**
     * Explicit switch/summon patterns that unambiguously mean "change active AI identity".
     */
    private val switchPatterns: List<Pair<AIIdentityId, Regex>> = compiledNames.map { (id, _) ->
        val name = aliasPatterns.getValue(id)
        val pattern = Regex(
            "(?:^|\\b)(?:" +
                "(?:call|summon|activate|enable|wake(?:\\s+up)?|start|launch|boot(?:\\s+up)?|engage|connect(?:\\s+me)?(?:\\s+to|\\s+with)?|bring|switch\\s+(?:me\\s+)?(?:back\\s+)?to|change\\s+(?:back\\s+)?to|go\\s+back\\s+to|return\\s+to|revert\\s+to|back\\s+to|transfer\\s+(?:me\\s+)?to|hand\\s+over\\s+to|put\\s+on|get\\s+me|let\\s+me\\s+(?:talk|speak)\\s+(?:to|with)|i\\s+want\\s+to\\s+(?:talk|speak|chat)\\s+(?:to|with)|can\\s+i\\s+(?:talk|speak)\\s+(?:to|with)|talk\\s+(?:to|with)|speak\\s+(?:to|with))\\s+$name(?:\\s+online|\\s+up|\\s+now|\\s+please|\\s+back)?\\b" +
                "|bring\\s+$name\\s+(?:online|up|in|back|here|on)" +
                "|put\\s+$name\\s+(?:on|online|in)" +
                "|get\\s+$name\\s+(?:online|here|on)" +
                "|$name\\s+(?:online|activate|bulao|ko\\s+bulao|se\\s+baat\\s+(?:karao|karwao|karna|karni|karo)|ko\\s+lao|aa\\s+jao|aao|बुलाओ|आओ|से\\s+बात\\s+कराओ|को\\s+बुलाओ)" +
                "|^(?:hey|hi|hello|suno|sunno|ok|okay|हे|हेलो|हैलो|सुनो)\\s+$name(?:\\s+online)?[\\s.!?।]*$" +
                ")",
            RegexOption.IGNORE_CASE
        )
        id to pattern
    }

    /** Unambiguous names that may switch even when spoken bare (e.g., "K2", "Ultron"). Common words like vision/friday/hal/edith are excluded. */
    private val bareSwitchAllowed = setOf(
        AIIdentityId.JARVIS, AIIdentityId.ULTRON, AIIdentityId.KYRAA, AIIdentityId.K2, AIIdentityId.VENOM
    )

    /** Guardrail phrases indicating an identity name is used as an ordinary noun/day/verb/time phrase. */
    private val falsePositiveContext = mapOf(
        AIIdentityId.VISION to Regex("\\b(?:my|his|her|their|our|good|bad|blurry|clear|night|tunnel|double|20/20|future|great|big|shared|computer)\\s+vision\\b|\\bvision\\s+(?:board|statement|loss|problem|test|care|of\\s+the\\s+future|for\\s+the\\s+future)\\b", RegexOption.IGNORE_CASE),
        AIIdentityId.FRIDAY to Regex("\\b(?:on|next|this|last|every|until|till|by|before|after|happy|good|black|casual)\\s+friday\\b|\\bfriday\\s+(?:night|morning|afternoon|evening|meeting|deadline|release|party|plan)\\b", RegexOption.IGNORE_CASE),
        AIIdentityId.EDITH to Regex("\\bedit(?:ing|ed|s|or)?\\b", RegexOption.IGNORE_CASE),
        AIIdentityId.HAL to Regex("\\bhalf\\b|\\bhall\\b(?!\\s*9000)", RegexOption.IGNORE_CASE),
        AIIdentityId.ARES to Regex("\\bareas?\\b", RegexOption.IGNORE_CASE),
        AIIdentityId.VENOM to Regex("\\b(?:snake|spider|cobra|viper|scorpion|bee|wasp|frog|jellyfish|poison(?:ous)?|deadly|toxic|anti|symbiote\\s+movie|spit(?:ting)?|full\\s+of)\\s+venom\\b|\\bvenom\\s+(?:gland|sac|bite|toxin|movie|film|antidote|serum)\\b", RegexOption.IGNORE_CASE)
    )

    /**
     * Routes [rawText] given the currently active [currentIdentity].
     * Never returns [RouteDecision.SwitchIdentity] targeting [currentIdentity] itself.
     */
    fun route(rawText: String, currentIdentity: AIIdentityId): RouteDecision {
        val normalized = rawText
            .replace('’', '\'')
            .trim()
            .replace(Regex("\\s+"), " ")
        if (normalized.length < 2 || normalized.length > 260) return RouteDecision.None

        val candidates = buildList {
            add(normalized)
            val stripped = stripLeadingAddressee(normalized)
            if (stripped.isNotBlank() && stripped != normalized) add(stripped)
        }

        // 1. Check DELEGATE requests first ("Ask Friday to summarize this", "Jarvis, ask Ares to debug this code")
        for (candidate in candidates) {
            for ((targetId, regexes) in delegatePatterns) {
                if (targetId == currentIdentity && !candidate.lowercase(Locale.ROOT).startsWith("ask ")) {
                    // Direct addressing of the already-active identity ("Vision, explain X") stays normal speech.
                    if (regexes[2].matches(candidate)) continue
                }
                for (regex in regexes) {
                    val m = regex.find(candidate) ?: continue
                    val fullMatch = m.value
                    // Reject obvious ordinary-word collisions unless the verb explicitly targets an AI
                    if (isLikelyOrdinaryWordUse(targetId, normalized, explicitDelegate = true)) continue
                    val query = when {
                        regex === delegatePatterns.first { it.first == targetId }.second[1] -> {
                            val verb = m.groupValues.getOrNull(1).orEmpty().trim()
                            val rest = m.groupValues.getOrNull(2).orEmpty().trim()
                            "$verb $rest".trim()
                        }
                        else -> m.groupValues.getOrNull(1).orEmpty().trim()
                    }
                    if (query.length < 2) continue
                    // If delegating specifically to the already active identity with "ask X to ...", just treat as regular speech.
                    if (targetId == currentIdentity) return RouteDecision.None
                    // Don't misclassify "ask Vision to come online" as delegation
                    if (Regex("^(?:come\\s+online|wake\\s+up|take\\s+over|switch\\s+in|join)$", RegexOption.IGNORE_CASE).matches(query)) {
                        return RouteDecision.SwitchIdentity(targetId, normalized, "summon:$fullMatch")
                    }
                    return RouteDecision.DelegateRequest(
                        target = targetId,
                        query = query.trimEnd('.', '!', '?').ifBlank { query },
                        originalText = normalized,
                        restorePrevious = true
                    )
                }
            }
        }

        // 2. Check explicit SWITCH / SUMMON commands
        for (candidate in candidates) {
            for ((targetId, regex) in switchPatterns) {
                if (!regex.containsMatchIn(candidate)) continue
                if (isLikelyOrdinaryWordUse(targetId, normalized, explicitDelegate = false)) continue
                if (targetId == currentIdentity) return RouteDecision.None
                return RouteDecision.SwitchIdentity(targetId, normalized, "explicit_switch")
            }
        }

        // 3. Check exact bare unambiguous name utterances (e.g. just "K2" or "Ultron")
        val cleanedBare = normalized.trimEnd('.', '!', '?', '।', ',').trim()
        val bareWords = cleanedBare.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (bareWords.size <= 2) {
            for (targetId in bareSwitchAllowed) {
                if (targetId == currentIdentity) continue
                val nameRegex = compiledNames.getValue(targetId)
                if (nameRegex.matches(cleanedBare)) {
                    return RouteDecision.SwitchIdentity(targetId, normalized, "bare_name")
                }
            }
        }

        return RouteDecision.None
    }

    /** Returns true if [rawText] explicitly mentions a wake prefix for any of the 9 identities. */
    fun detectWakeIdentity(rawText: String): AIIdentityId? {
        val clean = rawText.replace('’', '\'').trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return null
        val greetings = "(?:hey|hi|hello|ok|okay|wake up|suno|sunno|sunao|sun|हे|हेलो|हैलो|सुनो|सुन)"
        for ((id, pat) in aliasPatterns) {
            val regex = if (id == AIIdentityId.JARVIS) {
                Regex("^(?:$greetings\\s+)?$pat(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE)
            } else {
                Regex("^$greetings\\s+$pat(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE)
            }
            if (regex.containsMatchIn(clean)) return id
        }
        return null
    }

    /** Strips a leading identity name addressed before a command, e.g., "Jarvis, call Vision" -> "call Vision". */
    private fun stripLeadingAddressee(text: String): String {
        val m = leadingAddressPrefix.find(text) ?: return text
        if (m.range.first != 0) return text
        // Only strip when it actually started with an identity name (not just "ask ...")
        val matched = m.value
        val containsAnyIdentity = compiledNames.values.any { it.containsMatchIn(matched) }
        if (!containsAnyIdentity) return text
        // Keep "Vision, explain X" intact for direct comma-delegation check
        if (matched.contains(",") || matched.contains(":")) {
            val after = text.substring(m.range.last + 1).trim()
            val afterStartsWithCommand = Regex("^(?:call|summon|activate|ask|tell|have|let|switch|bring|put|connect|talk|speak|wake|get|enable|launch|boot|change|transfer)\\b", RegexOption.IGNORE_CASE)
                .containsMatchIn(after)
            return if (afterStartsWithCommand) after else text
        }
        return text
    }

    private fun isLikelyOrdinaryWordUse(id: AIIdentityId, fullText: String, explicitDelegate: Boolean): Boolean {
        val guard = falsePositiveContext[id] ?: return false
        if (!guard.containsMatchIn(fullText)) return false
        // Explicit "ask friday to ..." or "call vision" overrides ordinary noun heuristics only if framed cleanly
        val lower = fullText.lowercase(Locale.ROOT)
        if (explicitDelegate && (lower.startsWith("ask ") || lower.startsWith("let ") || lower.startsWith("have ") || lower.startsWith("tell "))) {
            return false
        }
        val strongSummon = Regex("\\b(?:call|summon|activate|switch\\s+(?:back\\s+)?to|go\\s+back\\s+to|return\\s+to|bring\\s+\\w+\\s+online|talk\\s+to|speak\\s+(?:to|with))\\b", RegexOption.IGNORE_CASE)
        return !strongSummon.containsMatchIn(fullText)
    }
}
