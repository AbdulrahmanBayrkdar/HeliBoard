// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.tools

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class AiAction(val labelDe: String, val systemInstruction: String) {
    PROOFREAD(
        "Korrigieren",
        "Korrigiere Rechtschreibung, Grammatik und Zeichensetzung im folgenden Text. Behalte exakt die Originalsprache, Bedeutung und den Ton bei. Antworte AUSSCHLIESSLICH mit dem korrigierten Text ohne Erklärungen oder Anführungszeichen."
    ),
    PROFESSIONAL(
        "Professionell",
        "Formuliere den folgenden Text professionell, klar und seriös um. Behalte exakt die Originalsprache bei. Antworte AUSSCHLIESSLICH mit dem umformulierten Text ohne Erklärungen oder Anführungszeichen."
    ),
    CASUAL(
        "Locker",
        "Formuliere den folgenden Text natürlich, locker und freundlich um. Behalte exakt die Originalsprache bei. Antworte AUSSCHLIESSLICH mit dem umformulierten Text ohne Erklärungen oder Anführungszeichen."
    ),
    POLITE(
        "Höflich",
        "Formuliere den folgenden Text besonders höflich und wertschätzend um. Behalte exakt die Originalsprache bei. Antworte AUSSCHLIESSLICH mit dem umformulierten Text ohne Erklärungen oder Anführungszeichen."
    ),
    SHORTER(
        "Kürzer",
        "Kürze den folgenden Text prägnant auf das Wesentliche. Behalte exakt die Originalsprache bei. Antworte AUSSCHLIESSLICH mit dem gekürzten Text ohne Erklärungen oder Anführungszeichen."
    ),
    LONGER(
        "Ausführlicher",
        "Formuliere den folgenden Text etwas ausführlicher und eleganter aus, ohne neue Fakten zu erfinden. Behalte exakt die Originalsprache bei. Antworte AUSSCHLIESSLICH mit dem Text ohne Erklärungen oder Anführungszeichen."
    ),
}

data class TranslateLanguage(val code: String, val displayDe: String, val englishName: String)

data class TranslationResult(val text: String, val poweredByAi: Boolean)

object AiService {
    private val json = Json { ignoreUnknownKeys = true }

    val languages = listOf(
        TranslateLanguage("de", "Deutsch", "German"),
        TranslateLanguage("en", "Englisch", "English"),
        TranslateLanguage("ar", "Arabisch", "Arabic"),
        TranslateLanguage("tr", "Türkisch", "Turkish"),
        TranslateLanguage("fr", "Französisch", "French"),
        TranslateLanguage("es", "Spanisch", "Spanish"),
        TranslateLanguage("it", "Italienisch", "Italian"),
        TranslateLanguage("ru", "Russisch", "Russian"),
        TranslateLanguage("nl", "Niederländisch", "Dutch"),
    )

    val sourceLanguages = listOf(
        TranslateLanguage("auto", "Automatisch", "auto-detected language")
    ) + languages

    fun findLanguageName(code: String): String =
        sourceLanguages.firstOrNull { it.code == code }?.displayDe ?: code.uppercase()

    suspend fun runAction(context: Context, inputText: String, action: AiAction): Result<String> =
        withContext(Dispatchers.IO) {
            val cleaned = inputText.trim()
            if (cleaned.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Kein Text im Eingabefeld gefunden."))
            }
            callConfiguredLlm(context, action.systemInstruction, cleaned)
        }

    suspend fun translate(
        context: Context,
        inputText: String,
        sourceCode: String,
        targetCode: String,
    ): Result<TranslationResult> = withContext(Dispatchers.IO) {
        val cleaned = inputText.trim()
        if (cleaned.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Kein Text zum Übersetzen gefunden."))
        }
        val apiKey = AiSettings.getApiKey(context)
        val targetLang = languages.firstOrNull { it.code == targetCode } ?: languages.first()
        val sourceLang = sourceLanguages.firstOrNull { it.code == sourceCode }

        if (apiKey.isNotEmpty()) {
            val fromClause = if (sourceCode == "auto" || sourceLang == null) {
                "Detect the source language automatically"
            } else {
                "Translate from ${sourceLang.englishName}"
            }
            val instruction = "$fromClause into natural, idiomatic ${targetLang.englishName}. " +
                "Return ONLY the translated text without quotes, notes, or explanations."
            val aiResult = callConfiguredLlm(context, instruction, cleaned)
            aiResult.map { TranslationResult(it, poweredByAi = true) }
        } else {
            // Instant out-of-the-box fallback via free public MyMemory API when no AI key is set yet
            translateWithFreeFallback(cleaned, sourceCode, targetCode)
                .map { TranslationResult(it, poweredByAi = false) }
        }
    }

    suspend fun testConnection(context: Context): Result<String> = withContext(Dispatchers.IO) {
        callConfiguredLlm(
            context,
            "Reply with exactly: OK",
            "Ping"
        )
    }

    private fun callConfiguredLlm(
        context: Context,
        systemInstruction: String,
        userText: String,
    ): Result<String> {
        val apiKey = AiSettings.getApiKey(context)
        if (apiKey.isEmpty()) {
            return Result.failure(IllegalStateException("Kein API-Key hinterlegt. Tippe auf „API-Key einrichten“."))
        }
        val provider = AiSettings.getProvider(context)
        val model = AiSettings.getModel(context)
        return runCatching {
            if (provider == AiSettings.PROVIDER_GEMINI) {
                callGemini(apiKey, model, systemInstruction, userText)
            } else {
                callOpenAiCompatible(AiSettings.getBaseUrl(context), apiKey, model, systemInstruction, userText)
            }
        }
    }

    private fun callGemini(
        apiKey: String,
        model: String,
        systemInstruction: String,
        userText: String,
    ): String {
        val encodedModel = URLEncoder.encode(model, "UTF-8")
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$encodedModel:generateContent"
        val body = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", systemInstruction) })
                })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", userText) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.35)
                put("maxOutputTokens", 1024)
            })
        }.toString()

        val response = postJson(
            urlStr = endpoint,
            jsonBody = body,
            headers = mapOf("x-goog-api-key" to apiKey),
        )
        val root = json.parseToJsonElement(response).jsonObject
        val candidates = root["candidates"]?.jsonArray
            ?: throw IllegalStateException("Keine Antwort von Gemini erhalten.")
        val parts = candidates.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject
            ?.get("parts")?.jsonArray
            ?: throw IllegalStateException("Leere Antwort von Gemini.")
        val resultText = parts.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
            .joinToString("")
            .trim()
        if (resultText.isEmpty()) throw IllegalStateException("Leere Antwort erhalten.")
        return resultText
    }

    private fun callOpenAiCompatible(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemInstruction: String,
        userText: String,
    ): String {
        val endpoint = if (baseUrl.endsWith("/chat/completions")) baseUrl else "$baseUrl/chat/completions"
        val body = buildJsonObject {
            put("model", model)
            put("temperature", 0.35)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemInstruction)
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userText)
                })
            })
        }.toString()

        val response = postJson(
            urlStr = endpoint,
            jsonBody = body,
            headers = mapOf("Authorization" to "Bearer $apiKey"),
        )
        val root = json.parseToJsonElement(response).jsonObject
        val choices = root["choices"]?.jsonArray
            ?: throw IllegalStateException("Keine Antwort vom KI-Server erhalten.")
        val messageContent = choices.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject
            ?.get("content")
        val resultText = when (messageContent) {
            is JsonPrimitive -> messageContent.contentOrNull.orEmpty()
            is JsonArray -> messageContent.mapNotNull {
                (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull
            }.joinToString("")
            else -> ""
        }.trim()
        if (resultText.isEmpty()) throw IllegalStateException("Leere Antwort vom KI-Server.")
        return resultText
    }

    private fun translateWithFreeFallback(
        text: String,
        sourceCode: String,
        targetCode: String,
    ): Result<String> = runCatching {
        val effectiveSource = if (sourceCode == "auto") {
            guessSimpleSourceLang(text, targetCode)
        } else {
            sourceCode
        }
        if (effectiveSource == targetCode) return@runCatching text
        val q = URLEncoder.encode(text.take(480), "UTF-8")
        val langPair = URLEncoder.encode("$effectiveSource|$targetCode", "UTF-8")
        val url = URL("https://api.mymemory.translated.net/get?q=$q&langpair=$langPair")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 12_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use { r -> r.readText() } } ?: ""
            if (code !in 200..299) throw IllegalStateException("Übersetzungsdienst nicht erreichbar ($code).")
            val root = json.parseToJsonElement(body).jsonObject
            val translated = root["responseData"]?.jsonObject?.get("translatedText")?.jsonPrimitive?.contentOrNull?.trim()
                ?: throw IllegalStateException("Übersetzung fehlgeschlagen.")
            translated
        } finally {
            conn.disconnect()
        }
    }

    private fun guessSimpleSourceLang(text: String, targetCode: String): String {
        val hasArabic = text.any { it in '\u0600'..'\u06FF' }
        if (hasArabic) return "ar"
        val hasCyrillic = text.any { it in '\u0400'..'\u04FF' }
        if (hasCyrillic) return "ru"
        val hasGermanChars = text.any { it in "äöüÄÖÜß" }
        if (hasGermanChars) return "de"
        return if (targetCode == "de") "en" else "de"
    }

    private fun postJson(
        urlStr: String,
        jsonBody: String,
        headers: Map<String, String>,
    ): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 12_000
            readTimeout = 25_000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(jsonBody)
                writer.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.let {
                BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use { r -> r.readText() }
            }.orEmpty()
            if (code !in 200..299) {
                val friendly = when (code) {
                    401, 403 -> "Ungültiger API-Key ($code). Bitte in den Einstellungen prüfen."
                    404 -> "Modell oder Endpoint nicht gefunden (404)."
                    429 -> "Limit erreicht (429). Bitte kurz warten."
                    else -> extractErrorMessage(responseText) ?: "Serverfehler ($code)"
                }
                throw IllegalStateException(friendly)
            }
            return responseText
        } finally {
            conn.disconnect()
        }
    }

    private fun extractErrorMessage(raw: String): String? = runCatching {
        val obj = json.parseToJsonElement(raw).jsonObject
        obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull?.take(120)
    }.getOrNull()
}
