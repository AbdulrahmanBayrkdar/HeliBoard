// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictionary.history

import android.content.Context
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.utils.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight, 100% on-device personal frequency store for the user's most frequently typed
 * words, next-word bigrams, and email addresses across all languages.
 *
 * Works alongside native [UserHistoryDictionary] so frequently typed words (including German
 * compounds, Arabic words without a bundled main dictionary, slang, names, and full email
 * addresses) learn immediately, rank cleanly above generic dictionary guesses, and survive
 * short typing sessions (e.g., quick messages and login forms).
 */
object PersonalVocabularyStore {
    private const val TAG = "PersonalVocabStore"
    private const val FILE_NAME = "personal_vocabulary_v1.json"
    private const val MAX_WORDS_PER_LANG = 4000
    private const val MAX_BIGRAM_CONTEXTS_PER_LANG = 2000
    private const val MAX_NEXT_WORDS_PER_CONTEXT = 12
    private const val MAX_EMAILS = 50
    private const val SAVE_DEBOUNCE_MS = 1200L
    private const val RECENT_UNDO_WINDOW_MS = 12_000L
    private const val SECONDS_PER_DAY = 86_400.0

    private val COMMON_EMAIL_DOMAINS = listOf(
        "gmail.com",
        "gmx.de",
        "mein.gmx",
        "web.de",
        "icloud.com",
        "outlook.com",
        "outlook.de",
        "yahoo.com",
        "proton.me",
        "t-online.de",
        "hotmail.com",
    )

    private val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+\\-]{1,64}@[A-Za-z0-9.\\-]{1,253}\\.[A-Za-z]{2,24}$")
    private val DIACRITIC_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val lock = ReentrantReadWriteLock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var storageFile: File? = null
    @Volatile
    private var initialized = false
    @Volatile
    private var dirty = false
    private var saveJob: Job? = null

    private val wordsByLang = HashMap<String, HashMap<String, WordEntry>>()
    private val bigramsByLang = HashMap<String, HashMap<String, HashMap<String, BigramEntry>>>()
    private val emails = HashMap<String, EmailEntry>()
    private val recentCommits = ArrayDeque<RecentCommit>()

    /** Synthetic dictionary marker used for personal vocabulary suggestions. */
    @JvmField
    val DICTIONARY_PERSONAL_WORD: Dictionary = object : Dictionary(TYPE_USER_HISTORY, Locale.ROOT) {
        override fun getSuggestions(
            composedData: helium314.keyboard.latin.common.ComposedData?,
            ngramContext: helium314.keyboard.latin.NgramContext?,
            proximityInfoHandle: Long,
            settingsValuesForSuggestion: helium314.keyboard.latin.settings.SettingsValuesForSuggestion?,
            sessionId: Int,
            weightForLocale: Float,
            inOutWeightOfLangModelVsSpatialModel: FloatArray?
        ) = null

        override fun isInDictionary(word: String?) = false
    }

    /** Synthetic dictionary marker used for learned email address suggestions. */
    @JvmField
    val DICTIONARY_PERSONAL_EMAIL: Dictionary = object : Dictionary(TYPE_USER_HISTORY, Locale.ROOT) {
        override fun getSuggestions(
            composedData: helium314.keyboard.latin.common.ComposedData?,
            ngramContext: helium314.keyboard.latin.NgramContext?,
            proximityInfoHandle: Long,
            settingsValuesForSuggestion: helium314.keyboard.latin.settings.SettingsValuesForSuggestion?,
            sessionId: Int,
            weightForLocale: Float,
            inOutWeightOfLangModelVsSpatialModel: FloatArray?
        ) = null

        override fun isInDictionary(word: String?) = false
    }

    @Serializable
    data class WordEntry(
        var display: String,
        var count: Int = 1,
        var lastUsedSec: Long = 0L,
        var upperVotes: Int = 0,
        var lowerVotes: Int = 0,
    )

    @Serializable
    data class BigramEntry(
        var display: String,
        var count: Int = 1,
        var lastUsedSec: Long = 0L,
    )

    @Serializable
    data class EmailEntry(
        var display: String,
        var count: Int = 1,
        var lastUsedSec: Long = 0L,
    )

    @Serializable
    private data class Snapshot(
        val version: Int = 1,
        val wordsByLang: Map<String, Map<String, WordEntry>> = emptyMap(),
        val bigramsByLang: Map<String, Map<String, Map<String, BigramEntry>>> = emptyMap(),
        val emails: Map<String, EmailEntry> = emptyMap(),
    )

    private data class RecentCommit(
        val lang: String,
        val wordKey: String,
        val prevWordKey: String?,
        val timestampMs: Long,
        val wasFirstTime: Boolean,
        val wasUpperVote: Boolean,
        val wasLowerVote: Boolean,
    )

    data class ScoredSuggestion(
        val word: String,
        val score: Double,
        val count: Int,
        val isExactPrefix: Boolean,
        val isEmail: Boolean = false,
    )

    @JvmStatic
    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        val file = File(appCtx.filesDir, FILE_NAME)
        if (initialized && storageFile == file) return
        lock.write {
            if (initialized && storageFile == file) return
            storageFile = file
            loadFromDiskLocked(file)
            initialized = true
        }
    }

    /** Test-only initializer pointing at an arbitrary temporary file. */
    internal fun initForTest(file: File) {
        lock.write {
            saveJob?.cancel()
            saveJob = null
            wordsByLang.clear()
            bigramsByLang.clear()
            emails.clear()
            recentCommits.clear()
            storageFile = file
            dirty = false
            loadFromDiskLocked(file)
            initialized = true
        }
    }

    @JvmStatic
    @JvmOverloads
    fun recordWord(
        locale: Locale?,
        rawWord: String?,
        rawPrevWord: String?,
        wasAutoCapitalized: Boolean,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ) {
        val trimmed = rawWord?.trim() ?: return
        if (trimmed.isEmpty()) return

        // If the token itself is an email address, learn it as an email rather than a regular word.
        if (isValidEmail(trimmed)) {
            recordEmail(trimmed, nowSec)
            return
        }

        if (!isLearnableWord(trimmed)) return

        val lang = langKey(locale)
        val lowerLocale = locale ?: Locale.ROOT
        val key = trimmed.lowercase(lowerLocale)
        val firstCharUpper = Character.isUpperCase(trimmed.codePointAt(0))
        val hasInternalUpper = trimmed.drop(1).any { Character.isUpperCase(it) }
        val prevKey = rawPrevWord?.trim()?.takeIf { it.isNotEmpty() && isLearnableWord(it) }
            ?.lowercase(lowerLocale) ?: ""

        lock.write {
            val langWords = wordsByLang.getOrPut(lang) { HashMap() }
            val existing = langWords[key]
            val wasFirstTime = existing == null
            var votedUpper = false
            var votedLower = false

            if (existing == null) {
                val initialDisplay = if (wasAutoCapitalized && firstCharUpper && !hasInternalUpper) {
                    key
                } else {
                    trimmed
                }
                val entry = WordEntry(
                    display = initialDisplay,
                    count = 1,
                    lastUsedSec = nowSec,
                    upperVotes = if (!wasAutoCapitalized && firstCharUpper) 1 else 0,
                    lowerVotes = if (!firstCharUpper) 1 else 0,
                )
                votedUpper = entry.upperVotes > 0
                votedLower = entry.lowerVotes > 0
                langWords[key] = entry
                if (langWords.size > MAX_WORDS_PER_LANG) {
                    pruneWordsLocked(langWords, nowSec)
                }
            } else {
                existing.count = min(existing.count + 1, 100_000)
                existing.lastUsedSec = max(existing.lastUsedSec, nowSec)
                if (!wasAutoCapitalized && firstCharUpper) {
                    existing.upperVotes++
                    votedUpper = true
                } else if (!firstCharUpper) {
                    existing.lowerVotes++
                    votedLower = true
                }
                // Keep the user's preferred casing (e.g. German nouns like "Tastatur", brands like "iPhone").
                if (hasInternalUpper) {
                    existing.display = trimmed
                } else if (existing.upperVotes > existing.lowerVotes && firstCharUpper && !wasAutoCapitalized) {
                    existing.display = trimmed
                } else if (existing.lowerVotes >= existing.upperVotes && !firstCharUpper) {
                    existing.display = trimmed
                }
            }

            // Record next-word bigram (including "" for beginning-of-sentence).
            val langBigrams = bigramsByLang.getOrPut(lang) { HashMap() }
            val nextMap = langBigrams.getOrPut(prevKey) { HashMap() }
            val displayWord = langWords[key]?.display ?: trimmed
            val bg = nextMap[key]
            if (bg == null) {
                nextMap[key] = BigramEntry(display = displayWord, count = 1, lastUsedSec = nowSec)
                if (nextMap.size > MAX_NEXT_WORDS_PER_CONTEXT) {
                    pruneNextWordsLocked(nextMap, nowSec)
                }
            } else {
                bg.count = min(bg.count + 1, 100_000)
                bg.lastUsedSec = max(bg.lastUsedSec, nowSec)
                bg.display = displayWord
            }
            if (langBigrams.size > MAX_BIGRAM_CONTEXTS_PER_LANG) {
                pruneBigramContextsLocked(langBigrams, nowSec)
            }

            recentCommits.addLast(
                RecentCommit(
                    lang = lang,
                    wordKey = key,
                    prevWordKey = prevKey,
                    timestampMs = System.currentTimeMillis(),
                    wasFirstTime = wasFirstTime,
                    wasUpperVote = votedUpper,
                    wasLowerVote = votedLower,
                )
            )
            while (recentCommits.size > 12) {
                recentCommits.removeFirst()
            }
            dirty = true
        }
        scheduleSave()
    }

    @JvmStatic
    @JvmOverloads
    fun recordEmail(rawEmail: String?, nowSec: Long = System.currentTimeMillis() / 1000L): Boolean {
        val cleaned = cleanEmailCandidate(rawEmail) ?: return false
        if (!isValidEmail(cleaned)) return false
        val key = cleaned.lowercase(Locale.ROOT)
        lock.write {
            val existing = emails[key]
            if (existing == null) {
                emails[key] = EmailEntry(display = cleaned, count = 1, lastUsedSec = nowSec)
                if (emails.size > MAX_EMAILS) {
                    pruneEmailsLocked(nowSec)
                }
            } else {
                existing.count = min(existing.count + 1, 100_000)
                existing.lastUsedSec = max(existing.lastUsedSec, nowSec)
                existing.display = cleaned
            }
            dirty = true
        }
        scheduleSave()
        return true
    }

    /**
     * Scans the tail of [textBeforeCursor] for a complete email address (e.g. right after
     * typing Space, Enter, Comma, or finishing an email field) and learns it if valid.
     */
    @JvmStatic
    @JvmOverloads
    fun recordEmailFromTextBeforeCursor(
        textBeforeCursor: CharSequence?,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): Boolean {
        val candidate = extractCompletedEmailFromTail(textBeforeCursor) ?: return false
        return recordEmail(candidate, nowSec)
    }

    /**
     * Undoes a very recent commit (e.g. user pressed Backspace right after a typo or
     * reverted an autocorrect) so mistakes are not permanently remembered.
     */
    @JvmStatic
    fun unlearnRecentWord(locale: Locale?, rawWord: String?) {
        val trimmed = rawWord?.trim() ?: return
        if (trimmed.isEmpty()) return
        val lang = langKey(locale)
        val key = trimmed.lowercase(locale ?: Locale.ROOT)
        val nowMs = System.currentTimeMillis()

        lock.write {
            val idx = recentCommits.indexOfLast {
                it.lang == lang && it.wordKey == key && (nowMs - it.timestampMs) <= RECENT_UNDO_WINDOW_MS
            }
            if (idx < 0) return
            val commit = recentCommits.removeAt(idx)
            val langWords = wordsByLang[lang]
            val entry = langWords?.get(key)
            if (entry != null) {
                entry.count--
                if (commit.wasUpperVote && entry.upperVotes > 0) entry.upperVotes--
                if (commit.wasLowerVote && entry.lowerVotes > 0) entry.lowerVotes--
                if (entry.count <= 0 || commit.wasFirstTime) {
                    langWords.remove(key)
                }
            }
            val prevKey = commit.prevWordKey
            if (prevKey != null) {
                val nextMap = bigramsByLang[lang]?.get(prevKey)
                val bg = nextMap?.get(key)
                if (bg != null) {
                    bg.count--
                    if (bg.count <= 0) {
                        nextMap.remove(key)
                    }
                }
            }
            dirty = true
        }
        scheduleSave()
    }

    /**
     * Permanently removes a word or email address (triggered when the user long-presses
     * a suggestion chip and chooses "Remove suggestion").
     */
    @JvmStatic
    fun removeWordOrEmail(word: String?) {
        val trimmed = word?.trim() ?: return
        if (trimmed.isEmpty()) return
        val lowerRoot = trimmed.lowercase(Locale.ROOT)
        var changed = false
        lock.write {
            if (emails.remove(lowerRoot) != null) {
                changed = true
            }
            for ((_, langWords) in wordsByLang) {
                if (langWords.remove(lowerRoot) != null) changed = true
                val toRemove = langWords.entries.filter { it.value.display.equals(trimmed, ignoreCase = true) }.map { it.key }
                for (k in toRemove) {
                    langWords.remove(k)
                    changed = true
                }
            }
            for ((_, langBigrams) in bigramsByLang) {
                if (langBigrams.remove(lowerRoot) != null) changed = true
                for ((_, nextMap) in langBigrams) {
                    if (nextMap.remove(lowerRoot) != null) changed = true
                }
            }
            if (changed) dirty = true
        }
        if (changed) scheduleSave()
    }

    @JvmStatic
    fun clearAll() {
        lock.write {
            saveJob?.cancel()
            saveJob = null
            wordsByLang.clear()
            bigramsByLang.clear()
            emails.clear()
            recentCommits.clear()
            dirty = false
            storageFile?.let { file ->
                runCatching { if (file.exists()) file.delete() }
            }
        }
    }

    @JvmStatic
    fun flushAsync() {
        if (!dirty) return
        scope.launch { flushNow() }
    }

    fun flushNow() {
        val file = storageFile ?: return
        val snapshot: Snapshot = lock.read {
            if (!dirty) return
            Snapshot(
                version = 1,
                wordsByLang = wordsByLang.mapValues { (_, m) -> m.mapValues { (_, v) -> v.copy() } },
                bigramsByLang = bigramsByLang.mapValues { (_, m) ->
                    m.mapValues { (_, next) -> next.mapValues { (_, v) -> v.copy() } }
                },
                emails = emails.mapValues { (_, v) -> v.copy() },
            )
        }
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(Snapshot.serializer(), snapshot))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
            lock.write { dirty = false }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to persist personal vocabulary", e)
        }
    }

    @JvmStatic
    fun hasSavedEmails(): Boolean = lock.read { emails.isNotEmpty() }

    @JvmStatic
    fun getPersonalWordCount(locale: Locale?, word: String?): Int {
        val trimmed = word?.trim() ?: return 0
        if (trimmed.isEmpty()) return 0
        val lang = langKey(locale)
        val key = trimmed.lowercase(locale ?: Locale.ROOT)
        return lock.read { wordsByLang[lang]?.get(key)?.count ?: 0 }
    }

    /**
     * Computes a score boost factor for an existing dictionary suggestion that the user
     * actually types frequently. Returns 0 when the word is not in personal history.
     */
    @JvmStatic
    @JvmOverloads
    fun getPersonalBoostScore(
        locale: Locale?,
        candidateWord: String,
        prevWord: String?,
        isPrediction: Boolean,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): Int {
        val lang = langKey(locale)
        val l = locale ?: Locale.ROOT
        val key = candidateWord.lowercase(l)
        val prevKey = prevWord?.trim()?.lowercase(l) ?: ""
        return lock.read {
            val wordEntry = wordsByLang[lang]?.get(key)
            val bigramEntry = bigramsByLang[lang]?.get(prevKey)?.get(key)
            if (wordEntry == null && bigramEntry == null) return@read 0
            val wordWeight = wordEntry?.let { frequencyRecencyScore(it.count, it.lastUsedSec, nowSec) } ?: 0.0
            val bigramWeight = bigramEntry?.let { frequencyRecencyScore(it.count, it.lastUsedSec, nowSec) } ?: 0.0
            if (isPrediction) {
                // Native next-word prediction scores are typically in 0..255.
                val raw = (bigramWeight * 140.0 + wordWeight * 35.0).toInt()
                raw.coerceIn(0, 900)
            } else {
                // Native typing scores are typically 300,000..2,000,000.
                val raw = (wordWeight * 240_000.0 + bigramWeight * 180_000.0).toInt()
                raw.coerceIn(0, 1_400_000)
            }
        }
    }

    /**
     * Matches the user's most frequently typed personal words against [typedPrefix] (exact prefix,
     * diacritic-folded prefix, or gentle 1-edit fuzzy match for prefixes >= 3 chars).
     */
    @JvmStatic
    @JvmOverloads
    fun matchWords(
        locale: Locale?,
        typedPrefix: String,
        prevWord: String?,
        limit: Int = 5,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): List<ScoredSuggestion> {
        val prefix = typedPrefix.trim()
        if (prefix.isEmpty() || limit <= 0) return emptyList()
        val lang = langKey(locale)
        val l = locale ?: Locale.ROOT
        val lowerPrefix = prefix.lowercase(l)
        val foldedPrefix = foldDiacritics(lowerPrefix)
        val prevKey = prevWord?.trim()?.lowercase(l) ?: ""
        val allowFuzzy = lowerPrefix.length >= 3

        return lock.read {
            val langWords = wordsByLang[lang] ?: return@read emptyList()
            if (langWords.isEmpty()) return@read emptyList()
            val prevBigrams = bigramsByLang[lang]?.get(prevKey)
            val matches = ArrayList<ScoredSuggestion>()

            for ((key, entry) in langWords) {
                if (key.length < lowerPrefix.length && !allowFuzzy) continue
                val exactPrefix = key.startsWith(lowerPrefix)
                val foldedExactPrefix = !exactPrefix && foldDiacritics(key).startsWith(foldedPrefix)
                val fuzzyDist = if (!exactPrefix && !foldedExactPrefix && allowFuzzy
                    && abs(key.length - lowerPrefix.length) <= 2
                    && key.isNotEmpty() && key[0] == lowerPrefix[0]
                ) {
                    // Check 1-edit distance against either full word or matching-length prefix
                    val fullDist = boundedEditDistance1(lowerPrefix, key)
                    if (fullDist <= 1) fullDist
                    else if (key.length > lowerPrefix.length) {
                        boundedEditDistance1(lowerPrefix, key.substring(0, lowerPrefix.length))
                    } else 2
                } else 2

                if (!exactPrefix && !foldedExactPrefix && fuzzyDist > 1) continue

                val baseFreq = frequencyRecencyScore(entry.count, entry.lastUsedSec, nowSec)
                val bigramBonus = prevBigrams?.get(key)?.let {
                    frequencyRecencyScore(it.count, it.lastUsedSec, nowSec) * 1.4
                } ?: 0.0
                val exactMatchMultiplier = when {
                    key == lowerPrefix -> 1.35
                    exactPrefix -> 1.15
                    foldedExactPrefix -> 1.05
                    else -> 0.55 // 1-edit fuzzy typo match
                }
                // Slightly prefer completions closer in length to what the user typed
                val lengthFactor = 1.0 / (1.0 + max(0, key.length - lowerPrefix.length) * 0.04)
                val score = (baseFreq + bigramBonus) * exactMatchMultiplier * lengthFactor
                matches.add(
                    ScoredSuggestion(
                        word = entry.display,
                        score = score,
                        count = entry.count,
                        isExactPrefix = exactPrefix || foldedExactPrefix,
                    )
                )
            }
            matches.sortByDescending { it.score }
            if (matches.size > limit) matches.subList(0, limit) else matches
        }
    }

    /**
     * Returns the user's top personal next-word predictions following [prevWord] (or favorite
     * sentence-starting words when [prevWord] is empty/null).
     */
    @JvmStatic
    @JvmOverloads
    fun getNextWordPredictions(
        locale: Locale?,
        prevWord: String?,
        limit: Int = 4,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): List<ScoredSuggestion> {
        if (limit <= 0) return emptyList()
        val lang = langKey(locale)
        val l = locale ?: Locale.ROOT
        val prevKey = prevWord?.trim()?.lowercase(l) ?: ""

        return lock.read {
            val result = ArrayList<ScoredSuggestion>()
            val seen = HashSet<String>()

            // 1. Direct personal bigram predictions for prevWord (or beginning-of-sentence "")
            val nextMap = bigramsByLang[lang]?.get(prevKey)
            if (nextMap != null && nextMap.isNotEmpty()) {
                val sorted = nextMap.entries
                    .map { (k, bg) ->
                        val unigramBoost = wordsByLang[lang]?.get(k)?.let {
                            frequencyRecencyScore(it.count, it.lastUsedSec, nowSec) * 0.25
                        } ?: 0.0
                        val score = frequencyRecencyScore(bg.count, bg.lastUsedSec, nowSec) * 2.0 + unigramBoost
                        k to ScoredSuggestion(bg.display, score, bg.count, true)
                    }
                    .sortedByDescending { it.second.score }
                for ((k, s) in sorted) {
                    if (seen.add(k)) {
                        result.add(s)
                        if (result.size >= limit) return@read result
                    }
                }
            }

            // 2. If beginning-of-sentence (empty prevKey) and still room, fill with user's top frequent words
            if (prevKey.isEmpty()) {
                val langWords = wordsByLang[lang]
                if (langWords != null && langWords.isNotEmpty()) {
                    val topWords = langWords.entries
                        .filter { it.value.count >= 2 && it.key !in seen }
                        .map { (k, e) ->
                            k to ScoredSuggestion(
                                e.display,
                                frequencyRecencyScore(e.count, e.lastUsedSec, nowSec) * 0.85,
                                e.count,
                                true,
                            )
                        }
                        .sortedByDescending { it.second.score }
                    for ((k, s) in topWords) {
                        if (seen.add(k)) {
                            result.add(s)
                            if (result.size >= limit) break
                        }
                    }
                }
            }
            result
        }
    }

    /**
     * Matches saved personal email addresses (plus smart `@domain` completions once `@` is typed).
     *
     * - In an email field with empty [token], returns the user's top saved email addresses for 1-tap entry.
     * - In an email field with any non-empty [token], matches saved emails by prefix or domain/substring.
     * - In a regular text field, only activates when [token] contains `@` or has >= 3 chars matching a saved email prefix.
     */
    @JvmStatic
    @JvmOverloads
    fun matchEmails(
        token: String,
        isEmailField: Boolean,
        limit: Int = 3,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): List<ScoredSuggestion> {
        if (limit <= 0) return emptyList()
        val trimmed = token.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        val hasAt = lower.contains('@')
        if (!isEmailField && !hasAt && lower.length < 3) return emptyList()

        return lock.read {
            val matches = ArrayList<ScoredSuggestion>()
            val seen = HashSet<String>()

            if (lower.isEmpty()) {
                // Empty email field: surface top saved email addresses immediately for 1-tap input.
                if (!isEmailField || emails.isEmpty()) return@read emptyList()
                return@read emails.values
                    .map { e ->
                        ScoredSuggestion(
                            word = e.display,
                            score = frequencyRecencyScore(e.count, e.lastUsedSec, nowSec) * 3.0,
                            count = e.count,
                            isExactPrefix = true,
                            isEmail = true,
                        )
                    }
                    .sortedByDescending { it.score }
                    .take(limit)
            }

            // 1. Saved emails matching prefix, local+domain prefix (e.g. "abdul@m" -> "abdulrahman@mein.gmx"),
            //    or domain/substring in email fields.
            val typedAtIdx = lower.indexOf('@')
            val typedLocal = if (typedAtIdx > 0) lower.substring(0, typedAtIdx) else ""
            val typedDomain = if (typedAtIdx >= 0) lower.substring(typedAtIdx + 1) else ""
            for ((key, entry) in emails) {
                if (key == lower) continue // already typed in full
                val isPrefix = key.startsWith(lower)
                val savedAtIdx = key.indexOf('@')
                val isSplitPrefix = !isPrefix && hasAt && typedLocal.isNotEmpty() && savedAtIdx > 0
                    && key.substring(0, savedAtIdx).startsWith(typedLocal)
                    && (typedDomain.isEmpty() || key.substring(savedAtIdx + 1).startsWith(typedDomain))
                val isSubstring = !isPrefix && !isSplitPrefix && isEmailField && lower.length >= 2 && key.contains(lower)
                if (!isPrefix && !isSplitPrefix && !isSubstring) continue
                val base = frequencyRecencyScore(entry.count, entry.lastUsedSec, nowSec)
                val multiplier = when {
                    isPrefix -> 3.5
                    isSplitPrefix -> 3.0
                    else -> 1.8
                }
                val score = base * multiplier
                if (seen.add(key)) {
                    matches.add(
                        ScoredSuggestion(
                            word = entry.display,
                            score = score,
                            count = entry.count,
                            isExactPrefix = isPrefix || isSplitPrefix,
                            isEmail = true,
                        )
                    )
                }
            }
            matches.sortByDescending { it.score }

            // 2. If user typed "local@" or "local@dom", also offer smart domain completions
            if (hasAt && matches.size < limit) {
                val atIdx = trimmed.indexOf('@')
                if (atIdx >= 1 && trimmed.indexOf('@', atIdx + 1) == -1) {
                    val localPart = trimmed.substring(0, atIdx)
                    val domainPrefix = lower.substring(atIdx + 1)
                    if (localPart.all { isEmailLocalChar(it) }) {
                        // Prioritize domains from user's own saved emails first, then common domains.
                        val userDomains = emails.values
                            .sortedByDescending { frequencyRecencyScore(it.count, it.lastUsedSec, nowSec) }
                            .mapNotNull { it.display.substringAfter('@', "").lowercase(Locale.ROOT).takeIf(String::isNotEmpty) }
                            .distinct()
                        val candidateDomains = (userDomains + COMMON_EMAIL_DOMAINS).distinct()
                        for ((idx, domain) in candidateDomains.withIndex()) {
                            if (domainPrefix.isNotEmpty() && !domain.startsWith(domainPrefix)) continue
                            if (domain == domainPrefix) continue
                            val full = "$localPart@$domain"
                            val fullKey = full.lowercase(Locale.ROOT)
                            if (seen.add(fullKey) && isValidEmail(full)) {
                                matches.add(
                                    ScoredSuggestion(
                                        word = full,
                                        score = 1.2 - idx * 0.04,
                                        count = 0,
                                        isExactPrefix = true,
                                        isEmail = true,
                                    )
                                )
                                if (matches.size >= limit) break
                            }
                        }
                    }
                }
            }

            if (matches.size > limit) matches.subList(0, limit) else matches
        }
    }

    /**
     * Extracts the contiguous email-like token immediately before the cursor
     * (e.g. "abdulrahman@mei" or "abdul") without crossing whitespace.
     */
    @JvmStatic
    fun extractEmailTokenBeforeCursor(textBeforeCursor: CharSequence?): String {
        if (textBeforeCursor.isNullOrEmpty()) return ""
        var start = textBeforeCursor.length
        while (start > 0 && isEmailTokenChar(textBeforeCursor[start - 1])) {
            start--
        }
        val raw = textBeforeCursor.subSequence(start, textBeforeCursor.length).toString()
        // Strip leading punctuation like '(' or '<' or quotes if somehow matched (none are in isEmailTokenChar, safe guard)
        return raw.trimStart('.')
    }

    /**
     * Extracts a completed email address at the tail of [textBeforeCursor], ignoring trailing
     * whitespace or sentence/list punctuation (',', ';', ')', '>', '.', ':', '!', '?').
     */
    @JvmStatic
    fun extractCompletedEmailFromTail(textBeforeCursor: CharSequence?): String? {
        if (textBeforeCursor.isNullOrEmpty()) return null
        var end = textBeforeCursor.length
        while (end > 0 && isTrailingEmailDelimiter(textBeforeCursor[end - 1])) {
            end--
        }
        if (end <= 4) return null
        var start = end
        while (start > 0 && isEmailTokenChar(textBeforeCursor[start - 1])) {
            start--
        }
        if (start == end) return null
        val candidate = cleanEmailCandidate(textBeforeCursor.subSequence(start, end).toString()) ?: return null
        return if (isValidEmail(candidate)) candidate else null
    }

    @JvmStatic
    fun isValidEmail(text: String?): Boolean {
        if (text == null || text.length < 6 || text.length > 120) return false
        if (!text.contains('@') || text.contains("..") || text.startsWith('.') || text.endsWith('.')) return false
        val at = text.indexOf('@')
        if (at <= 0 || at != text.lastIndexOf('@')) return false
        val domain = text.substring(at + 1)
        if (domain.startsWith('.') || domain.startsWith('-') || domain.endsWith('-')) return false
        return EMAIL_REGEX.matches(text)
    }

    private fun cleanEmailCandidate(raw: String?): String? {
        val s = raw?.trim()?.trim('<', '>', '(', ')', '[', ']', '"', '\'', ',', ';', ':')
            ?.trimEnd('.', '!', '?')
        return s?.takeIf { it.isNotEmpty() }
    }

    private fun isEmailLocalChar(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '.' || c == '_' || c == '%' || c == '+' || c == '-'

    private fun isEmailTokenChar(c: Char): Boolean = isEmailLocalChar(c) || c == '@'

    private fun isTrailingEmailDelimiter(c: Char): Boolean =
        c.isWhitespace() || c == ',' || c == ';' || c == ':' || c == ')' || c == '>' || c == ']' || c == '"' || c == '\'' || c == '!' || c == '?'

    private fun isLearnableWord(word: String): Boolean {
        if (word.length < 2 || word.length > 48) return false
        var letters = 0
        var digits = 0
        var i = 0
        while (i < word.length) {
            val cp = word.codePointAt(i)
            when {
                Character.isLetter(cp) -> letters++
                Character.isDigit(cp) -> digits++
                cp == '\''.code || cp == '-'.code || cp == '\u2019'.code || Character.getType(cp) == Character.NON_SPACING_MARK.toInt() -> {}
                else -> return false
            }
            i += Character.charCount(cp)
        }
        // Reject pure numbers, OTP codes, PINs, or ID strings with mostly digits.
        if (letters < 2) return false
        if (digits > 0 && digits >= letters) return false
        return true
    }

    private fun langKey(locale: Locale?): String =
        locale?.language?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "und"

    private fun frequencyRecencyScore(count: Int, lastUsedSec: Long, nowSec: Long): Double {
        val ageDays = max(0.0, (nowSec - lastUsedSec).toDouble() / SECONDS_PER_DAY)
        // Smooth decay: recent words stay strong, frequently used words stay high even weeks later.
        val recencyFactor = 1.0 / (1.0 + ageDays / 21.0)
        return (1.0 + ln(1.0 + count.toDouble()) * 1.45) * (0.45 + 0.55 * recencyFactor)
    }

    private fun foldDiacritics(input: String): String {
        val normalized = Normalizer.normalize(input, Normalizer.Form.NFD)
        return DIACRITIC_REGEX.replace(normalized, "")
    }

    /** Returns 0, 1 (including adjacent transposition), or 2 (meaning > 1). */
    private fun boundedEditDistance1(a: String, b: String): Int {
        if (a == b) return 0
        val la = a.length
        val lb = b.length
        if (abs(la - lb) > 1) return 2
        if (la == lb) {
            var diff1 = -1
            var diff2 = -1
            for (i in 0 until la) {
                if (a[i] != b[i]) {
                    if (diff1 == -1) diff1 = i
                    else if (diff2 == -1) diff2 = i
                    else return 2
                }
            }
            if (diff2 == -1) return 1 // single substitution
            // Adjacent transposition (e.g. "dnak" vs "dank")
            return if (diff2 == diff1 + 1 && a[diff1] == b[diff2] && a[diff2] == b[diff1]) 1 else 2
        }
        // Single insertion or deletion
        val shorter = if (la < lb) a else b
        val longer = if (la < lb) b else a
        var i = 0
        var j = 0
        var skipped = false
        while (i < shorter.length && j < longer.length) {
            if (shorter[i] == longer[j]) {
                i++
                j++
            } else if (!skipped) {
                skipped = true
                j++
            } else {
                return 2
            }
        }
        return 1
    }

    private fun pruneWordsLocked(map: HashMap<String, WordEntry>, nowSec: Long) {
        val removeCount = map.size - (MAX_WORDS_PER_LANG * 9 / 10)
        if (removeCount <= 0) return
        map.entries
            .sortedBy { frequencyRecencyScore(it.value.count, it.value.lastUsedSec, nowSec) }
            .take(removeCount)
            .forEach { map.remove(it.key) }
    }

    private fun pruneNextWordsLocked(map: HashMap<String, BigramEntry>, nowSec: Long) {
        val removeCount = map.size - MAX_NEXT_WORDS_PER_CONTEXT
        if (removeCount <= 0) return
        map.entries
            .sortedBy { frequencyRecencyScore(it.value.count, it.value.lastUsedSec, nowSec) }
            .take(removeCount)
            .forEach { map.remove(it.key) }
    }

    private fun pruneBigramContextsLocked(map: HashMap<String, HashMap<String, BigramEntry>>, nowSec: Long) {
        val removeCount = map.size - (MAX_BIGRAM_CONTEXTS_PER_LANG * 9 / 10)
        if (removeCount <= 0) return
        map.entries
            .filter { it.key.isNotEmpty() } // keep beginning-of-sentence bucket
            .sortedBy { entry ->
                entry.value.values.maxOfOrNull { frequencyRecencyScore(it.count, it.lastUsedSec, nowSec) } ?: 0.0
            }
            .take(removeCount)
            .forEach { map.remove(it.key) }
    }

    private fun pruneEmailsLocked(nowSec: Long) {
        val removeCount = emails.size - MAX_EMAILS
        if (removeCount <= 0) return
        emails.entries
            .sortedBy { frequencyRecencyScore(it.value.count, it.value.lastUsedSec, nowSec) }
            .take(removeCount)
            .forEach { emails.remove(it.key) }
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(SAVE_DEBOUNCE_MS)
            flushNow()
        }
    }

    private fun loadFromDiskLocked(file: File) {
        if (!file.isFile) return
        try {
            val content = file.readText()
            if (content.isBlank()) return
            val snap = json.decodeFromString(Snapshot.serializer(), content)
            wordsByLang.clear()
            for ((lang, map) in snap.wordsByLang) {
                wordsByLang[lang] = HashMap(map)
            }
            bigramsByLang.clear()
            for ((lang, ctxMap) in snap.bigramsByLang) {
                val target = HashMap<String, HashMap<String, BigramEntry>>()
                for ((prev, nextMap) in ctxMap) {
                    target[prev] = HashMap(nextMap)
                }
                bigramsByLang[lang] = target
            }
            emails.clear()
            emails.putAll(snap.emails)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load personal vocabulary", e)
        }
    }
}
