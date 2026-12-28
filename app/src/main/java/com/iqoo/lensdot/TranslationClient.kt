package com.iqoo.lensdot

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object TranslationClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .build()

    // Cache key: "$targetLang|$normalizedText"
    private val cache = ConcurrentHashMap<String, String>()
    private val semaphore = Semaphore(6)

    suspend fun translateSingle(text: String, targetLangCode: String): String {
        val clean = text.trim()
        if (clean.isEmpty()) return ""
        if (targetLangCode == LangMode.ORIGINAL.code) return clean
        if (shouldSkipTranslation(clean)) return clean

        val key = "$targetLangCode|$clean"
        cache[key]?.let { return it }

        return withContext(Dispatchers.IO) {
            semaphore.withPermit {
                cache[key]?.let { return@withPermit it }
                val translated = fetchGtxTranslation(clean, targetLangCode) ?: clean
                cache[key] = translated
                translated
            }
        }
    }

    suspend fun translateBlocks(
        blocks: List<TextLineBlock>,
        targetLang: LangMode
    ): List<TextLineBlock> = coroutineScope {
        if (targetLang == LangMode.ORIGINAL || blocks.isEmpty()) return@coroutineScope blocks
        val code = targetLang.code

        val tasks = blocks.map { block ->
            async {
                val existing = if (targetLang == LangMode.BN) block.bnText else block.enText
                if (!existing.isNullOrBlank()) {
                    return@async block
                }
                if (block.isBrandOrUnchanged || shouldSkipTranslation(block.originalText)) {
                    return@async if (targetLang == LangMode.BN) {
                        block.copy(bnText = block.originalText, isBrandOrUnchanged = true)
                    } else {
                        block.copy(enText = block.originalText, isBrandOrUnchanged = true)
                    }
                }
                val result = translateSingle(block.originalText, code)
                val unchanged = result.equals(block.originalText.trim(), ignoreCase = true)
                if (targetLang == LangMode.BN) {
                    block.copy(bnText = result, isBrandOrUnchanged = block.isBrandOrUnchanged || unchanged)
                } else {
                    block.copy(enText = result, isBrandOrUnchanged = block.isBrandOrUnchanged || unchanged)
                }
            }
        }
        tasks.awaitAll()
    }

    fun clearCache() {
        cache.clear()
    }

    private fun shouldSkipTranslation(text: String): Boolean {
        val compact = text.trim()
        // Keep phone numbers, codes, IDs, pure digits/punctuation untouched
        if (compact.none { it.isLetter() }) return true
        // Skip URLs & emails from translation so exact handles stay copyable
        if (compact.contains("://") || compact.startsWith("www.", ignoreCase = true)) return true
        if (Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$").matches(compact)) return true
        if (KnownBrands.isExactBrand(compact)) return true
        return false
    }

    private fun fetchGtxTranslation(text: String, targetLang: String): String? {
        return try {
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url =
                "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&dt=t&q=$encoded"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val root = JSONArray(body)
                val sentences = root.optJSONArray(0) ?: return null
                val sb = StringBuilder()
                for (i in 0 until sentences.length()) {
                    val seg = sentences.optJSONArray(i) ?: continue
                    val part = seg.optString(0, "")
                    sb.append(part)
                }
                val finalStr = sb.toString().trim()
                finalStr.takeIf { it.isNotEmpty() }
            }
        } catch (_: Throwable) {
            null
        }
    }
}

object KnownBrands {
    private val exactNames = setOf(
        "bkash", "nagad", "rocket", "upay", "youtube", "pinterest", "chrome",
        "whatsapp", "telegram", "facebook", "messenger", "instagram", "tiktok",
        "google", "lens", "iqoo", "vivo", "originos", "android", "spotify",
        "netflix", "uber", "pathao", "daraz", "linkedin", "github", "gmail"
    )

    fun isExactBrand(text: String): Boolean {
        val norm = text.trim().lowercase().replace(Regex("[®™©]"), "").trim()
        return norm in exactNames
    }
}
