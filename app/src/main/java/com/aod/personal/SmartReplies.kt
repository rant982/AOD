package com.aod.personal

import com.google.mlkit.nl.smartreply.SmartReply
import com.google.mlkit.nl.smartreply.SmartReplySuggestionResult
import com.google.mlkit.nl.smartreply.TextMessage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Replies that fit the message in front of you. First Google's on-device model (English; it reads the last few lines of the
 * chat and nothing leaves the phone), then simple rules for what it misses (a photo, a question, thanks, ...).
 */
object SmartReplies {
    private val client by lazy { SmartReply.getClient() }

    suspend fun suggest(n: NotifItem): List<String> {
        val ml = try {
            fromModel(n)
        } catch (e: Exception) {
            AodLog.add("smart reply model failed: ${e.message}")
            emptyList()
        }
        val rules = fromRules((n.text.ifBlank { n.full }).lowercase())
        return (ml.take(3) + rules).map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(4)
    }

    private suspend fun fromModel(n: NotifItem): List<String> {
        val lines = n.full.ifBlank { n.text }.lines().map { it.trim() }.filter { it.isNotEmpty() }.takeLast(8)
        if (lines.isEmpty()) return emptyList()
        val base = System.currentTimeMillis() - lines.size * 1000L
        var lastIsMine = false
        val conv = lines.mapIndexed { i, l ->
            val who = if (l.contains(": ")) l.substringBefore(": ") else n.title
            val msg = if (l.contains(": ")) l.substringAfter(": ") else l
            lastIsMine = who.equals("You", ignoreCase = true)
            if (lastIsMine) TextMessage.createForLocalUser(msg, base + i * 1000L)
            else TextMessage.createForRemoteUser(msg, base + i * 1000L, who.ifBlank { "them" })
        }
        if (lastIsMine) return emptyList() // the last word was yours: nothing to answer
        return suspendCancellableCoroutine { cont ->
            client.suggestReplies(conv)
                .addOnSuccessListener { r -> cont.resume(if (r.status == SmartReplySuggestionResult.STATUS_SUCCESS) r.suggestions.map { it.text } else emptyList()) }
                .addOnFailureListener { cont.resume(emptyList()) }
        }
    }

    private fun fromRules(t: String): List<String> = when {
        Regex("photo|picture|image|video|sticker|gif|\\uD83D\\uDCF7|\\uD83C\\uDFA5").containsMatchIn(t) -> listOf("Nice one!", "Love it", "Haha, great", "\uD83D\uDC4D")
        Regex("thank|thanks|cheers").containsMatchIn(t) -> listOf("You're welcome", "No problem", "Anytime")
        Regex("congrat|well done|great news").containsMatchIn(t) -> listOf("Thank you!", "Thanks so much")
        Regex("sorry").containsMatchIn(t) -> listOf("No worries", "All good")
        Regex("call me|ring me|give me a call|can you talk").containsMatchIn(t) -> listOf("Will call you shortly", "Can't talk now, later?", "Call you in 10")
        Regex("when |what time|where ").containsMatchIn(t) && t.contains("?") -> listOf("Let me check", "I'll let you know shortly")
        t.contains("?") -> listOf("Yes", "No", "Let me check")
        Regex("^(hi|hello|hey|morning|good morning|evening|good evening)\\b").containsMatchIn(t) -> listOf("Hi!", "Hello, how are you?")
        else -> emptyList()
    }
}
