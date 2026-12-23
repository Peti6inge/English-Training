package com.peti6inge.englishtraining.voicenotes

import java.text.Normalizer
import kotlin.math.max
import kotlin.math.min

/**
 * Fuzzy trailing trigger detection for French « prends une note » (V3).
 * [miscEnabled] defaults false — only structured note patterns match.
 */
object TriggerMatcher {
  const val DEFAULT_SIMILARITY_THRESHOLD = 0.85
  const val KEYWORD_WORD_THRESHOLD = 0.72

  @Volatile var miscEnabled: Boolean = false

  private val primaryPhrases =
    listOf(
      "prends une note",
      "prend une note",
      "prendre une note",
      "prenez une note",
      "prenons une note",
      "prends note",
      "prend note",
    )
  private val miscPhrases = listOf("note vocale", "nouvelle note", "enregistre une note")

  data class Match(val phrase: String, val via: String, val score: Double)

  fun matchAtEnd(buffer: String): Match? {
    val raw = buffer.trim()
    if (raw.isEmpty()) return null
    val phrases = buildList {
      addAll(primaryPhrases)
      if (miscEnabled) addAll(miscPhrases)
    }
    for (phrase in phrases) {
      matchPhraseAtEnd(raw, phrase)?.let { return it }
    }
    if (miscEnabled) {
      matchPhraseAtEnd(raw, "note")?.let { return it }
    }
    return null
  }

  private fun matchPhraseAtEnd(raw: String, phrase: String): Match? {
    val keywords = keywordsInOrder(raw, phrase)
    if (keywords.ok) return Match(phrase, "keywords", 1.0)
    val normTail = normalize(raw)
    val normPhrase = normalize(phrase)
    if (normTail.endsWith(normPhrase)) {
      return Match(phrase, "suffix", 1.0)
    }
    val tailWords = tokenize(raw).takeLast(tokenize(phrase).size.coerceAtLeast(1))
    val tail = tailWords.joinToString(" ")
    if (tail.isNotEmpty()) {
      val score = levenshteinSimilarity(normalize(tail), normPhrase)
      if (score >= DEFAULT_SIMILARITY_THRESHOLD) {
        return Match(phrase, "similarity", score)
      }
    }
    return null
  }

  private data class KeywordResult(val ok: Boolean, val score: Double)

  private fun keywordsInOrder(spoken: String, expected: String): KeywordResult {
    val spokenTokens = tokenize(spoken)
    val expectedTokens = tokenize(expected)
    if (expectedTokens.isEmpty()) return KeywordResult(true, 1.0)
    if (spokenTokens.isEmpty()) return KeywordResult(false, 0.0)
    var si = 0
    var matched = 0
    for (want in expectedTokens) {
      var found = false
      while (si < spokenTokens.size) {
        if (tokensMatch(spokenTokens[si], want)) {
          found = true
          si += 1
          matched += 1
          break
        }
        si += 1
      }
      if (!found) break
    }
    val ok = matched == expectedTokens.size
    val score = if (ok) 1.0 else matched.toDouble() / expectedTokens.size
    return KeywordResult(ok, score)
  }

  private fun tokensMatch(spoken: String, expected: String): Boolean {
    if (spoken == expected) return true
    val shortest = min(spoken.length, expected.length)
    if (shortest <= 2) return spoken == expected
    val sim = tokenSimilarity(spoken, expected)
    val threshold = if (shortest <= 4) max(KEYWORD_WORD_THRESHOLD, 0.75) else KEYWORD_WORD_THRESHOLD
    return sim >= threshold
  }

  private fun tokenSimilarity(a: String, b: String): Double {
    if (a == b) return 1.0
    return max(levenshteinSimilarity(a, b), diceCoefficient(a, b))
  }

  internal fun normalize(input: String): String {
    if (input.isEmpty()) return ""
    var text = Normalizer.normalize(input, Normalizer.Form.NFKC).lowercase()
    text = Normalizer.normalize(text, Normalizer.Form.NFD).replace("\\p{Mn}+".toRegex(), "")
    text = text.replace("[^\\p{L}\\p{N}\\s']".toRegex(), " ")
    text = text.replace("\\s+".toRegex(), " ").trim()
    return text
  }

  internal fun tokenize(input: String): List<String> =
    normalize(input).split(' ').filter { it.isNotEmpty() }

  internal fun levenshtein(a: String, b: String): Int {
    if (a == b) return 0
    if (a.isEmpty()) return b.length
    if (b.isEmpty()) return a.length
    var x = a
    var y = b
    if (x.length > y.length) {
      val tmp = x
      x = y
      y = tmp
    }
    val prev = IntArray(x.length + 1) { it }
    val curr = IntArray(x.length + 1)
    for (j in 1..y.length) {
      curr[0] = j
      for (i in 1..x.length) {
        val cost = if (x[i - 1] == y[j - 1]) 0 else 1
        curr[i] = min(min(curr[i - 1] + 1, prev[i] + 1), prev[i - 1] + cost)
      }
      for (i in prev.indices) prev[i] = curr[i]
    }
    return prev[x.length]
  }

  internal fun levenshteinSimilarity(a: String, b: String): Double {
    if (a.isEmpty() && b.isEmpty()) return 1.0
    val dist = levenshtein(a, b)
    val maxLen = max(a.length, b.length).coerceAtLeast(1)
    return 1.0 - dist.toDouble() / maxLen
  }

  internal fun diceCoefficient(a: String, b: String): Double {
    if (a == b) return 1.0
    if (a.length < 2 || b.length < 2) return if (a == b) 1.0 else 0.0
    val counts = mutableMapOf<String, Int>()
    for (i in 0 until a.length - 1) {
      val bg = a.substring(i, i + 2)
      counts[bg] = (counts[bg] ?: 0) + 1
    }
    var overlap = 0
    for (i in 0 until b.length - 1) {
      val bg = b.substring(i, i + 2)
      val n = counts[bg] ?: 0
      if (n > 0) {
        counts[bg] = n - 1
        overlap += 1
      }
    }
    return (2.0 * overlap) / (a.length - 1 + (b.length - 1))
  }
}