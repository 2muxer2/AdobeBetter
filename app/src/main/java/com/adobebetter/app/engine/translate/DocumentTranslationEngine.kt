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
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class DocumentTranslationEngine(@Suppress("UNUSED_PARAMETER") private val context: Context) {

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(28, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val browserUserAgent =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    suspend fun detectLanguage(sampleText: String): DetectedLanguageInfo = withContext(Dispatchers.Default) {
        val sample = AbbreviationProcessor.normalizeForTranslation(sampleText).trim().take(2500)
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

        val initialSrc = sourceLangCode
            ?.takeIf { it.isNotBlank() && it != "auto" && it != "und" }
            ?.lowercase(Locale.ROOT)
            ?.substringBefore('-')

        // If source is already confirmed equal to target language, return originals directly
        if (initialSrc != null && initialSrc == targetLang.code) {
            return@withContext segments to (initialSrc to TranslationEngineUsed.ONLINE_NEURAL)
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
            val direct = AbbreviationProcessor.tryDirectAbbreviationLookup(seg, initialSrc, targetLang)
            if (direct != null) {
                resolvedMap[seg] = direct
            } else {
                pendingForTranslator.add(seg)
            }
        }

        // Lock detected document language once upfront so short headings/cells aren't misdetected independently
        var lockedSrc: String? = initialSrc
        if (lockedSrc == null && pendingForTranslator.isNotEmpty()) {
            val docSample = buildString {
                for (seg in pendingForTranslator) {
                    if (length > 0) append(' ')
                    append(seg)
                    if (length >= 2500) break
                }
            }.take(2500)
            val detected = detectLanguage(docSample)
            if (detected.knownLanguage != null || (detected.code != "und" && detected.confidence >= 0.45f)) {
                lockedSrc = detected.code
            }
        }

        if (lockedSrc != null && lockedSrc == targetLang.code) {
            return@withContext segments to (lockedSrc to TranslationEngineUsed.ONLINE_NEURAL)
        }

        var detectedSrcOut = lockedSrc ?: "auto"
        var engineUsed = TranslationEngineUsed.ONLINE_NEURAL

        if (pendingForTranslator.isNotEmpty()) {
            onProgress(0, pendingForTranslator.size)

            val onlineTranslatedMap = HashMap<String, String>(pendingForTranslator.size)
            val onlineSrc = translateViaOnlineBatches(
                segments = pendingForTranslator,
                sourceCode = lockedSrc,
                targetLang = targetLang,
                outMap = onlineTranslatedMap,
                onProgress = onProgress
            )
            if (onlineSrc.isNotBlank() && onlineSrc != "auto" && onlineSrc != "und") {
                detectedSrcOut = onlineSrc
            }

            for ((k, v) in onlineTranslatedMap) {
                resolvedMap[k] = AbbreviationProcessor.postProcessTranslation(
                    original = k,
                    translated = v,
                    sourceCode = detectedSrcOut.takeIf { it != "auto" },
                    targetLanguage = targetLang
                )
            }

            val remainingForMlKit = pendingForTranslator.filterNot { onlineTranslatedMap.containsKey(it) }
            if (remainingForMlKit.isNotEmpty()) {
                val baseDone = onlineTranslatedMap.size
                val offlineResult = runCatching {
                    translateViaMlKitFallback(
                        segments = remainingForMlKit,
                        sourceHint = detectedSrcOut.takeIf { it != "auto" } ?: lockedSrc,
                        targetLang = targetLang,
                        onProgress = { done, _ ->
                            onProgress(baseDone + done, pendingForTranslator.size)
                        }
                    )
                }.getOrNull()

                if (offlineResult != null) {
                    if (detectedSrcOut == "auto" && offlineResult.second.isNotBlank()) {
                        detectedSrcOut = offlineResult.second
                    }
                    for ((k, v) in offlineResult.first) {
                        resolvedMap[k] = AbbreviationProcessor.postProcessTranslation(
                            original = k,
                            translated = v,
                            sourceCode = detectedSrcOut.takeIf { it != "auto" },
                            targetLanguage = targetLang
                        )
                    }
                } else if (onlineTranslatedMap.isEmpty()) {
                    error("Translation service unavailable")
                }

                engineUsed = if (onlineTranslatedMap.size * 2 >= pendingForTranslator.size) {
                    TranslationEngineUsed.ONLINE_NEURAL
                } else {
                    TranslationEngineUsed.ON_DEVICE_MLKIT
                }
            } else {
                engineUsed = TranslationEngineUsed.ONLINE_NEURAL
            }
        }

        val outputList = segments.map { orig -> resolvedMap[orig] ?: orig }
        outputList to (detectedSrcOut to engineUsed)
    }

    private suspend fun translateViaOnlineBatches(
        segments: List<String>,
        sourceCode: String?,
        targetLang: TranslationLanguage,
        outMap: MutableMap<String, String>,
        onProgress: (Int, Int) -> Unit
    ): String {
        var detectedSrc = sourceCode ?: "auto"
        var processed = 0
        val total = segments.size

        // Pack full context batches of up to 12 segments and ~2600 characters in document order
        val batches = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var currentChars = 0
        for (seg in segments) {
            if (current.isNotEmpty() && (current.size >= 12 || currentChars + seg.length > 2600)) {
                batches.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(seg)
            currentChars += seg.length + 16
        }
        if (current.isNotEmpty()) {
            batches.add(current)
        }

        for ((batchIdx, batch) in batches.withIndex()) {
            coroutineContext.ensureActive()
            if (batchIdx > 0) delay(100)
            val batchSrc = translateOnlineBatchRecursive(
                batch = batch,
                sourceCode = sourceCode,
                targetCode = targetLang.code,
                outMap = outMap,
                onItemDone = { count ->
                    processed += count
                    onProgress(processed.coerceAtMost(total), total)
                }
            )
            if (detectedSrc == "auto" && batchSrc != null && batchSrc.isNotBlank() && batchSrc != "auto") {
                detectedSrc = batchSrc
            }
        }
        return detectedSrc
    }

    private suspend fun translateOnlineBatchRecursive(
        batch: List<String>,
        sourceCode: String?,
        targetCode: String,
        outMap: MutableMap<String, String>,
        onItemDone: (Int) -> Unit
    ): String? {
        coroutineContext.ensureActive()
        if (batch.isEmpty()) return sourceCode

        if (batch.size == 1) {
            val single = batch.first()
            val attempt = runCatching { requestOnlineWithRetry(single, sourceCode, targetCode) }.getOrNull()
            return if (attempt != null) {
                outMap[single] = attempt.first
                onItemDone(1)
                attempt.second
            } else {
                onItemDone(1)
                null
            }
        }

        val markerBase = pickSafeMarkerBase(batch)
        val packed = packMarkedBatch(batch, markerBase)
        val batchAttempt = runCatching {
            requestOnlineWithRetry(packed, sourceCode, targetCode)
        }.getOrNull()

        val unpacked = batchAttempt?.let { unpackMarkedBatch(it.first, batch.size, markerBase) }
        if (unpacked != null && unpacked.size == batch.size) {
            for (i in batch.indices) {
                outMap[batch[i]] = unpacked[i]
            }
            onItemDone(batch.size)
            return batchAttempt.second
        }

        // Split mismatched batch in half instead of losing whole-sentence/paragraph context at once
        val mid = batch.size / 2
        val leftSrc = translateOnlineBatchRecursive(batch.subList(0, mid), sourceCode, targetCode, outMap, onItemDone)
        delay(80)
        val rightSrc = translateOnlineBatchRecursive(batch.subList(mid, batch.size), sourceCode, targetCode, outMap, onItemDone)
        return leftSrc?.takeIf { it.isNotBlank() && it != "auto" } ?: rightSrc
    }

    internal companion object {
        internal fun pickSafeMarkerBase(batch: List<String>): Int {
            val combined = batch.joinToString("\n")
            var base = 9100
            while (true) {
                val collides = (0 until batch.size).any { idx ->
                    combined.contains("${base + idx}")
                }
                if (!collides) return base
                base += 100
            }
        }

        internal fun packMarkedBatch(batch: List<String>, base: Int): String {
            return buildString {
                batch.forEachIndexed { idx, s ->
                    if (idx > 0) append("\n\n")
                    append("[${base + idx}]\n")
                    append(s)
                }
            }
        }

        internal fun unpackMarkedBatch(responseText: String, expectedCount: Int, base: Int = 9100): List<String>? {
            val markerPositions = ArrayList<IntRange>(expectedCount)
            var searchFrom = 0
            for (idx in 0 until expectedCount) {
                val idNum = base + idx
                val lineMarkerRegex = Regex("""(?:^|\n)\s*[\[\(【⟦«]\s*$idNum\s*[\]\)】⟧»]\s*(?:\n|$)""")
                val inlineMarkerRegex = Regex("""[\[\(【⟦«]\s*$idNum\s*[\]\)】⟧»]""")
                val match = lineMarkerRegex.find(responseText, searchFrom)
                    ?: inlineMarkerRegex.find(responseText, searchFrom)
                    ?: return null
                markerPositions.add(match.range)
                searchFrom = match.range.last + 1
            }
            val items = ArrayList<String>(expectedCount)
            for (idx in 0 until expectedCount) {
                val start = markerPositions[idx].last + 1
                val end = if (idx + 1 < expectedCount) markerPositions[idx + 1].first else responseText.length
                if (start > end) return null
                val cleaned = responseText.substring(start, end)
                    .trim()
                    .removePrefix("]")
                    .removePrefix("】")
                    .removePrefix(")")
                    .trim()
                items.add(cleaned)
            }
            return items
        }
    }

    private suspend fun requestOnlineWithRetry(
        text: String,
        sourceCode: String?,
        targetCode: String
    ): Pair<String, String> {
        val sl = sourceCode ?: "auto"
        val backoffsMs = longArrayOf(350L, 1000L)
        var lastErr: Throwable? = null

        for (attempt in 0..2) {
            coroutineContext.ensureActive()
            val orderedEndpoints: List<() -> Pair<String, String>> = when (attempt % 3) {
                0 -> listOf(
                    { executeGoogleGtx(text, sl, targetCode) },
                    { executeGoogleTranslateWeb(text, sl, targetCode) },
                    { executeGoogleClients5(text, sl, targetCode) }
                )
                1 -> listOf(
                    { executeGoogleTranslateWeb(text, sl, targetCode) },
                    { executeGoogleClients5(text, sl, targetCode) },
                    { executeGoogleGtx(text, sl, targetCode) }
                )
                else -> listOf(
                    { executeGoogleClients5(text, sl, targetCode) },
                    { executeGoogleGtx(text, sl, targetCode) },
                    { executeGoogleTranslateWeb(text, sl, targetCode) }
                )
            }

            for (call in orderedEndpoints) {
                try {
                    return call()
                } catch (t: Throwable) {
                    lastErr = t
                }
            }
            if (attempt < backoffsMs.size) {
                delay(backoffsMs[attempt])
            }
        }
        throw lastErr ?: IOException("All online translation attempts failed")
    }

    private fun executeGoogleGtx(text: String, sl: String, tl: String): Pair<String, String> {
        return executeGoogleSingleEndpoint("https://translate.googleapis.com/translate_a/single", text, sl, tl)
    }

    private fun executeGoogleTranslateWeb(text: String, sl: String, tl: String): Pair<String, String> {
        return executeGoogleSingleEndpoint("https://translate.google.com/translate_a/single", text, sl, tl)
    }

    private fun executeGoogleSingleEndpoint(baseUrl: String, text: String, sl: String, tl: String): Pair<String, String> {
        val url = baseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", sl)
            .addQueryParameter("tl", tl)
            .addQueryParameter("dt", "t")
            .addQueryParameter("dj", "1")
            .build()

        val body = FormBody.Builder()
            .add("q", text)
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", browserUserAgent)
            .header("Accept", "application/json,text/plain,*/*")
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
        val url = "https://clients5.google.com/translate_a/t".toHttpUrl().newBuilder()
            .addQueryParameter("client", "dict-chrome-ex")
            .addQueryParameter("sl", sl)
            .addQueryParameter("tl", tl)
            .build()

        val body = FormBody.Builder()
            .add("q", text)
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", browserUserAgent)
            .header("Accept", "application/json,text/plain,*/*")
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
