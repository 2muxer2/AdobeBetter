package com.adobebetter.app.engine.translate

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class DocumentTranslationEngine(@Suppress("UNUSED_PARAMETER") private val context: Context) {

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun detectLanguage(sampleText: String): DetectedLanguageInfo = withContext(Dispatchers.Default) {
        val sample = sampleText.trim().take(2500)
        if (sample.isEmpty()) {
            return@withContext DetectedLanguageInfo("und", null, 0f)
        }

        val heuristic = AbbreviationProcessor.heuristicDetectLanguage(sample)

        val mlDetected: DetectedLanguageInfo? = runCatching {
            val identifier = LanguageIdentification.getClient(
                LanguageIdentificationOptions.Builder()
                    .setConfidenceThreshold(0.35f)
                    .build()
            )
            try {
                val possibles = identifier.identifyPossibleLanguages(sample).awaitTask()
                val top = possibles.firstOrNull { it.languageTag != "und" }
                if (top != null) {
                    val code = top.languageTag.lowercase(Locale.ROOT).substringBefore('-')
                    DetectedLanguageInfo(
                        code = code,
                        knownLanguage = TranslationLanguage.fromCode(code),
                        confidence = top.confidence
                    )
                } else {
                    null
                }
            } finally {
                runCatching { identifier.close() }
            }
        }.getOrNull()

        when {
            heuristic != null && heuristic.knownLanguage == TranslationLanguage.RUSSIAN -> heuristic
            mlDetected != null && mlDetected.knownLanguage != null -> mlDetected
            heuristic != null -> heuristic
            mlDetected != null -> mlDetected
            else -> DetectedLanguageInfo("und", null, 0f)
        }
    }

    suspend fun translateBatch(
        segments: List<String>,
        sourceLangCode: String?,
        targetLang: TranslationLanguage,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): Pair<List<String>, Pair<String, TranslationEngineUsed>> = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) {
            val src = sourceLangCode ?: targetLang.code
            return@withContext emptyList<String>() to (src to TranslationEngineUsed.ONLINE_NEURAL)
        }

        val normalizedSrc = sourceLangCode
            ?.takeIf { it.isNotBlank() && it != "auto" && it != "und" }
            ?.lowercase(Locale.ROOT)
            ?.substringBefore('-')

        // If source is already confirmed equal to target language, return originals directly
        if (normalizedSrc != null && normalizedSrc == targetLang.code) {
            return@withContext segments to (normalizedSrc to TranslationEngineUsed.ONLINE_NEURAL)
        }

        val uniqueInputs = LinkedHashSet<String>()
        for (s in segments) {
            if (AbbreviationProcessor.isTranslatableText(s)) {
                uniqueInputs.add(s)
            }
        }

        val resolvedMap = HashMap<String, String>(uniqueInputs.size)
        val pendingForTranslator = mutableListOf<String>()

        for (seg in uniqueInputs) {
            val direct = AbbreviationProcessor.tryDirectAbbreviationLookup(seg, normalizedSrc, targetLang)
            if (direct != null) {
                resolvedMap[seg] = direct
            } else {
                pendingForTranslator.add(seg)
            }
        }

        var detectedSrcOut = normalizedSrc ?: "auto"
        var engineUsed = TranslationEngineUsed.ONLINE_NEURAL

        if (pendingForTranslator.isNotEmpty()) {
            onProgress(0, pendingForTranslator.size)

            val onlineSucceeded = runCatching {
                val (onlineMap, detectedSrc) = translateViaOnlineBatches(
                    segments = pendingForTranslator,
                    sourceCode = normalizedSrc,
                    targetLang = targetLang,
                    onProgress = onProgress
                )
                if (detectedSrc.isNotBlank() && detectedSrc != "auto" && detectedSrc != "und") {
                    detectedSrcOut = detectedSrc
                }
                for ((k, v) in onlineMap) {
                    resolvedMap[k] = AbbreviationProcessor.postProcessTranslation(
                        original = k,
                        translated = v,
                        sourceCode = detectedSrcOut.takeIf { it != "auto" },
                        targetLanguage = targetLang
                    )
                }
                engineUsed = TranslationEngineUsed.ONLINE_NEURAL
            }.isSuccess

            if (!onlineSucceeded) {
                val offlineResult = translateViaMlKitFallback(
                    segments = pendingForTranslator,
                    sourceHint = normalizedSrc,
                    targetLang = targetLang,
                    onProgress = onProgress
                )
                detectedSrcOut = offlineResult.second
                for ((k, v) in offlineResult.first) {
                    resolvedMap[k] = AbbreviationProcessor.postProcessTranslation(
                        original = k,
                        translated = v,
                        sourceCode = detectedSrcOut,
                        targetLanguage = targetLang
                    )
                }
                engineUsed = TranslationEngineUsed.ON_DEVICE_MLKIT
            }
        }

        val outputList = segments.map { orig -> resolvedMap[orig] ?: orig }
        outputList to (detectedSrcOut to engineUsed)
    }

    private suspend fun translateViaOnlineBatches(
        segments: List<String>,
        sourceCode: String?,
        targetLang: TranslationLanguage,
        onProgress: (Int, Int) -> Unit
    ): Pair<Map<String, String>, String> {
        val resultMap = HashMap<String, String>(segments.size)
        var detectedSrc = sourceCode ?: "auto"
        var processed = 0
        val total = segments.size

        // Pack into batches of up to 8 segments and ~1800 characters
        val batches = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var currentChars = 0
        for (seg in segments) {
            if (current.isNotEmpty() && (current.size >= 8 || currentChars + seg.length > 1800)) {
                batches.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(seg)
            currentChars += seg.length + 24
        }
        if (current.isNotEmpty()) {
            batches.add(current)
        }

        for (batch in batches) {
            coroutineContext.ensureActive()
            if (batch.size == 1) {
                val single = batch.first()
                val (trans, src) = requestOnlineSingle(single, sourceCode, targetLang.code)
                if (detectedSrc == "auto" && src.isNotBlank()) detectedSrc = src
                resultMap[single] = trans
                processed++
                onProgress(processed, total)
            } else {
                val packed = buildString {
                    batch.forEachIndexed { idx, s ->
                        if (idx > 0) append("\n")
                        append("⟦S${idx}⟧\n")
                        append(s)
                    }
                }
                val batchAttempt = runCatching {
                    requestOnlineSingle(packed, sourceCode, targetLang.code)
                }.getOrNull()

                val unpacked = if (batchAttempt != null) {
                    if (detectedSrc == "auto" && batchAttempt.second.isNotBlank()) {
                        detectedSrc = batchAttempt.second
                    }
                    unpackMarkedBatch(batchAttempt.first, batch.size)
                } else {
                    null
                }

                if (unpacked != null && unpacked.size == batch.size) {
                    for (i in batch.indices) {
                        resultMap[batch[i]] = unpacked[i]
                    }
                    processed += batch.size
                    onProgress(processed, total)
                } else {
                    // Marker mismatch or chunk failure — translate segments individually to guarantee integrity
                    for (seg in batch) {
                        coroutineContext.ensureActive()
                        val (trans, src) = requestOnlineSingle(seg, sourceCode, targetLang.code)
                        if (detectedSrc == "auto" && src.isNotBlank()) detectedSrc = src
                        resultMap[seg] = trans
                        processed++
                        onProgress(processed, total)
                    }
                }
            }
        }
        return resultMap to detectedSrc
    }

    private fun unpackMarkedBatch(responseText: String, expectedCount: Int): List<String>? {
        val markerPositions = ArrayList<IntRange>(expectedCount)
        var searchFrom = 0
        for (idx in 0 until expectedCount) {
            val regex = Regex("""⟦\s*S\s*$idx\s*⟧""")
            val match = regex.find(responseText, searchFrom) ?: return null
            markerPositions.add(match.range)
            searchFrom = match.range.last + 1
        }
        val items = ArrayList<String>(expectedCount)
        for (idx in 0 until expectedCount) {
            val start = markerPositions[idx].last + 1
            val end = if (idx + 1 < expectedCount) markerPositions[idx + 1].first else responseText.length
            if (start > end) return null
            items.add(responseText.substring(start, end).trim())
        }
        return items
    }

    private fun requestOnlineSingle(
        text: String,
        sourceCode: String?,
        targetCode: String
    ): Pair<String, String> {
        val sl = sourceCode ?: "auto"
        val primaryErr: Throwable
        try {
            return executeGoogleGtx(text, sl, targetCode)
        } catch (t: Throwable) {
            primaryErr = t
        }
        return try {
            executeGoogleClients5(text, sl, targetCode)
        } catch (_: Throwable) {
            throw primaryErr
        }
    }

    private fun executeGoogleGtx(text: String, sl: String, tl: String): Pair<String, String> {
        val body = FormBody.Builder()
            .add("client", "gtx")
            .add("sl", sl)
            .add("tl", tl)
            .add("dt", "t")
            .add("dj", "1")
            .add("q", text)
            .build()

        val request = Request.Builder()
            .url("https://translate.googleapis.com/translate_a/single")
            .header("User-Agent", "AdobeBetter/1.3 (Android)")
            .post(body)
            .build()

        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("Translation service HTTP ${resp.code}")
            }
            val raw = resp.body?.string() ?: error("Empty translation response")
            val json = JSONObject(raw)
            val sentences = json.optJSONArray("sentences") ?: error("Malformed translation JSON")
            val sb = StringBuilder()
            for (i in 0 until sentences.length()) {
                val obj = sentences.optJSONObject(i) ?: continue
                sb.append(obj.optString("trans", ""))
            }
            val detected = json.optString("src", sl).lowercase(Locale.ROOT).substringBefore('-')
            return sb.toString() to detected
        }
    }

    private fun executeGoogleClients5(text: String, sl: String, tl: String): Pair<String, String> {
        val body = FormBody.Builder()
            .add("client", "dict-chrome-ex")
            .add("sl", sl)
            .add("tl", tl)
            .add("q", text)
            .build()

        val request = Request.Builder()
            .url("https://clients5.google.com/translate_a/t")
            .header("User-Agent", "AdobeBetter/1.3 (Android)")
            .post(body)
            .build()

        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("Backup translation service HTTP ${resp.code}")
            }
            val raw = resp.body?.string()?.trim() ?: error("Empty backup translation response")
            return if (raw.startsWith("[")) {
                val arr = JSONArray(raw)
                val first = arr.opt(0)
                when (first) {
                    is JSONArray -> (first.optString(0, "")) to first.optString(1, sl)
                    is String -> first to sl
                    else -> error("Unexpected translation format")
                }
            } else {
                val obj = JSONObject(raw)
                val sentences = obj.optJSONArray("sentences") ?: error("Unexpected JSON object")
                val sb = StringBuilder()
                for (i in 0 until sentences.length()) {
                    sb.append(sentences.optJSONObject(i)?.optString("trans", "").orEmpty())
                }
                sb.toString() to obj.optString("src", sl)
            }
        }
    }

    private suspend fun translateViaMlKitFallback(
        segments: List<String>,
        sourceHint: String?,
        targetLang: TranslationLanguage,
        onProgress: (Int, Int) -> Unit
    ): Pair<Map<String, String>, String> {
        val resolvedSrcCode = if (sourceHint != null && sourceHint != "auto" && sourceHint != "und") {
            sourceHint
        } else {
            val sample = segments.take(12).joinToString(" ").take(1500)
            detectLanguage(sample).code.takeIf { it != "und" } ?: "en"
        }

        val mlSrc = TranslateLanguage.fromLanguageTag(resolvedSrcCode)
            ?: error("Offline language pack unavailable for '$resolvedSrcCode'")
        val mlTarget = TranslateLanguage.fromLanguageTag(targetLang.code)
            ?: error("Target language unavailable: ${targetLang.code}")

        if (mlSrc == mlTarget) {
            return segments.associateWith { it } to resolvedSrcCode
        }

        val options = TranslatorOptions.Builder()
            .setSourceLanguage(mlSrc)
            .setTargetLanguage(mlTarget)
            .build()
        val translator = Translation.getClient(options)
        try {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitTask()
            val out = HashMap<String, String>(segments.size)
            segments.forEachIndexed { idx, seg ->
                coroutineContext.ensureActive()
                val res = translator.translate(seg).awaitTask()
                out[seg] = res
                onProgress(idx + 1, segments.size)
            }
            return out to resolvedSrcCode
        } finally {
            runCatching { translator.close() }
        }
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { exc ->
            if (cont.isActive) cont.resumeWithException(exc)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }
}
