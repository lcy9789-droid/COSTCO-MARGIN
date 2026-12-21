package com.costcomargin.hunter.network

import com.costcomargin.hunter.engine.CostcoParser
import com.costcomargin.hunter.engine.DaangnHtmlParser
import com.costcomargin.hunter.engine.DaangnMatchResult
import com.costcomargin.hunter.engine.NaverCandidate
import com.costcomargin.hunter.engine.NaverHtmlParser
import com.costcomargin.hunter.engine.NaverMatchOutput
import com.costcomargin.hunter.engine.NaverMatcher
import com.costcomargin.hunter.engine.RawCostcoItem
import com.costcomargin.hunter.engine.WeeklyCocoParser
import com.costcomargin.hunter.engine.WeeklyCocoStoreEntry
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/**
 * 스마트폰에서 직접 코스트코 · 주간코코 · 네이버 · 당근을 실시간 파싱하는 OkHttp 클라이언트.
 */
object HttpClients {

    val sharedClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val MOBILE_UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1"

    fun fetchText(url: String, headers: Map<String, String> = emptyMap()): Result<Pair<Int, String>> {
        return try {
            val reqBuilder = Request.Builder().url(url).get()
            if ("User-Agent" !in headers) {
                reqBuilder.header("User-Agent", DESKTOP_UA)
            }
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            sharedClient.newCall(reqBuilder.build()).execute().use { resp ->
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                Result.success(resp.code to bytes.toString(Charsets.UTF_8))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun fetchBytes(url: String): Result<ByteArray> {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
                .get()
                .build()
            sharedClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Result.failure(IllegalStateException("HTTP ${resp.code}"))
                } else {
                    Result.success(resp.body?.bytes() ?: ByteArray(0))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun postJson(url: String, jsonBody: String, timeoutSec: Long = 30L): Result<Pair<Int, String>> {
        return try {
            val mediaType = "application/json; charset=utf-8".toMediaType()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
                .post(jsonBody.toRequestBody(mediaType))
                .build()
            val client = if (timeoutSec == 15L) {
                sharedClient
            } else {
                sharedClient.newBuilder().readTimeout(timeoutSec, TimeUnit.SECONDS).build()
            }
            client.newCall(req).execute().use { resp ->
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                Result.success(resp.code to bytes.toString(Charsets.UTF_8))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

class CostcoLiveClient {
    data class FetchResult(
        val ok: Boolean,
        val status: String,
        val message: String,
        val items: List<RawCostcoItem>,
    )

    fun fetchCostcoOnlineLive(maxItems: Int = 260, includeCategories: Boolean = true): FetchResult {
        val baseUrl = "https://www.costco.co.kr/rest/v2/korea/products/search"
        val plans = mutableListOf<Triple<String, Int, Int>>()
        val specialTarget = min(240, max(48, maxItems))
        val pages = max(1, min(5, (specialTarget + 47) / 48))
        for (page in 0 until pages) {
            val rem = specialTarget - page * 48
            if (rem <= 0) break
            plans.add(Triple(":relevance:allCategories:SpecialPriceOffers", page, min(48, rem)))
        }
        if (includeCategories) {
            plans.add(Triple(":relevance:allCategories:BeautyHouseholdPersonal-Care", 0, 24))
            plans.add(Triple(":relevance:allCategories:ClothingBagsAccessories", 0, 24))
            plans.add(Triple(":relevance:allCategories:Appliances", 0, 24))
            plans.add(Triple(":relevance:allCategories:HealthSupplement", 0, 24))
        }

        val collected = linkedMapOf<String, RawCostcoItem>()
        var totalSpecial = 0

        for ((qStr, pageNum, pageSize) in plans) {
            if (collected.size >= maxItems + 60) break
            val url = baseUrl.toHttpUrl().newBuilder()
                .addQueryParameter("query", qStr)
                .addQueryParameter("pageSize", pageSize.toString())
                .addQueryParameter("currentPage", pageNum.toString())
                .addQueryParameter("fields", "FULL")
                .build()
                .toString()

            val res = HttpClients.fetchText(
                url,
                mapOf("Accept" to "application/json", "Accept-Language" to "ko-KR,ko;q=0.9"),
            )
            if (res.isFailure) {
                if (collected.isNotEmpty()) break
                val errName = res.exceptionOrNull()?.javaClass?.simpleName ?: "Exception"
                return FetchResult(false, "network_error", "코스트코 온라인몰 연결 실패 ($errName)", emptyList())
            }
            val (code, body) = res.getOrThrow()
            if (code in setOf(401, 403, 429, 503)) {
                if (collected.isNotEmpty()) break
                return FetchResult(false, "waf_blocked", "코스트코 온라인몰 접근 제한 (HTTP $code)", emptyList())
            }
            if (code != 200 || !body.trimStart().startsWith("{")) continue

            try {
                val payload = JSONObject(body)
                val (tot, parsed) = CostcoParser.parseCostcoApiPayload(payload)
                if ("SpecialPriceOffers" in qStr && pageNum == 0) totalSpecial = tot
                for (item in parsed) {
                    collected[item.costcoCode] = item
                }
            } catch (_: Exception) {
            }
        }

        val sorted = collected.values.sortedWith(
            compareByDescending<RawCostcoItem> {
                if (it.costcoRegularPrice > 0) it.costcoDiscount.toDouble() / it.costcoRegularPrice else 0.0
            }.thenByDescending { it.costcoDiscount }
        )
        return FetchResult(
            ok = sorted.isNotEmpty(),
            status = if (sorted.isNotEmpty()) "success" else "empty",
            message = "코스트코 온라인 수집 ${sorted.size}건" +
                (if (totalSpecial > 0) " (스페셜 ${"%,d".format(totalSpecial)}건 중)" else ""),
            items = sorted,
        )
    }
}

class WeeklyCocoClient {
    @Volatile
    private var cache: Map<String, WeeklyCocoStoreEntry> = emptyMap()

    @Volatile
    private var fetchedAtMs: Long = 0L

    fun getStorePriceMap(forceRefresh: Boolean = false): Map<String, WeeklyCocoStoreEntry> {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cache.isNotEmpty() && (now - fetchedAtMs) < 30 * 60 * 1000L) {
            return cache
        }
        val res = HttpClients.fetchText(
            WeeklyCocoParser.WEEKLYCOCO_URL,
            mapOf("Accept" to "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8", "Accept-Language" to "ko-KR,ko;q=0.9"),
        )
        res.onSuccess { (code, html) ->
            if (code == 200) {
                val parsed = WeeklyCocoParser.parseWeeklyCocoHtml(html)
                if (parsed.isNotEmpty()) {
                    cache = parsed
                    fetchedAtMs = System.currentTimeMillis()
                }
            }
        }
        return cache
    }
}

class NaverLiveClient(
    private val excludeOversea: Boolean = true,
) {
    private val mobileHeaders = mapOf(
        "User-Agent" to "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1",
        "Accept" to "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8",
        "Accept-Language" to "ko-KR,ko;q=0.9,en-US;q=0.8",
    )
    private val pcHeaders = mapOf(
        "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        "Accept" to "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8",
        "Accept-Language" to "ko-KR,ko;q=0.9,en-US;q=0.8",
    )

    fun searchDirect(query: String, excludeOverseaOverride: Boolean = excludeOversea): Pair<Boolean, List<NaverCandidate>> {
        val q = query.trim()
        if (q.isEmpty()) return false to emptyList()

        val mobUrl = "https://m.search.naver.com/search.naver".toHttpUrl().newBuilder()
            .addQueryParameter("where", "m")
            .addQueryParameter("query", q)
            .build()
            .toString()

        val mobRes = HttpClients.fetchText(mobUrl, mobileHeaders).getOrNull()
        if (mobRes != null) {
            val (code, html) = mobRes
            if (code == 200) {
                val items = NaverHtmlParser.parseNaverSearchHtml(html, excludeOverseaOverride)
                if (items.isNotEmpty()) return true to items
            } else if (code in setOf(403, 418, 429)) {
                return false to emptyList()
            }
        }

        val pcUrl = "https://search.naver.com/search.naver".toHttpUrl().newBuilder()
            .addQueryParameter("where", "nexearch")
            .addQueryParameter("query", q)
            .build()
            .toString()
        val pcRes = HttpClients.fetchText(pcUrl, pcHeaders).getOrNull()
        if (pcRes != null) {
            val (code, html) = pcRes
            if (code == 200) {
                val items = NaverHtmlParser.parseNaverSearchHtml(html, excludeOverseaOverride)
                if (items.isNotEmpty()) return true to items
                if (excludeOverseaOverride) {
                    val all = NaverHtmlParser.parseNaverSearchHtml(html, false)
                    if (all.isNotEmpty()) return true to all
                }
                return true to emptyList()
            }
        }
        return false to emptyList()
    }

    fun testConnection(): Pair<Boolean, String> {
        val (ok, items) = searchDirect("오쏘몰 이뮨 멀티비타민 30일분")
        return if (ok && items.isNotEmpty()) {
            val top = items.first()
            true to "폰 직접 네이버 웹 파싱 정상! (${items.size}건 · 예: ${top.title.take(24)} ${"%,d".format(top.lprice)}원)"
        } else {
            false to "네이버 검색 파싱 응답 없음 (네트워크 상태를 확인하세요)"
        }
    }

    fun matchProduct(
        costcoName: String,
        costcoBrand: String,
        costcoPrice: Int,
        allowLive: Boolean = true,
    ): NaverMatchOutput {
        val query = NaverMatcher.buildNaverSearchQuery(costcoName, costcoBrand)
        val searchUrl = "https://search.shopping.naver.com/search/all?query=${URLEncoder.encode(query, "UTF-8").replace("+", "%20")}"

        if (allowLive) {
            val (ok1, items1) = searchDirect(query)
            if (ok1 && items1.isNotEmpty()) {
                val m = NaverMatcher.matchBestNaverPrices(costcoName, costcoBrand, costcoPrice, items1)
                if (m.matched) {
                    return m.copy(naverSource = "naver_web_live", searchQuery = query, searchUrl = searchUrl)
                }
            }
            val shortQ = query.split(" ").filter { it.isNotBlank() }.take(4).joinToString(" ")
            if (ok1 && shortQ.isNotBlank() && shortQ != query) {
                val (ok2, items2) = searchDirect(shortQ)
                if (ok2 && items2.isNotEmpty()) {
                    val m = NaverMatcher.matchBestNaverPrices(costcoName, costcoBrand, costcoPrice, items2)
                    if (m.matched) {
                        val sUrl = "https://search.shopping.naver.com/search/all?query=${URLEncoder.encode(shortQ, "UTF-8").replace("+", "%20")}"
                        return m.copy(naverSource = "naver_web_live", searchQuery = shortQ, searchUrl = sUrl)
                    }
                }
            }
        }

        return NaverMatchOutput(
            matched = false,
            naverLowestPrice = 0,
            naverMedianPrice = 0,
            matchConfidence = 0.0,
            matchedTitle = "",
            matchedMall = "",
            matchedUrl = searchUrl,
            matchedImage = "",
            topMatches = emptyList(),
            naverPurchaseCount = 0,
            naverReviewCount = 0,
            naverKeepCount = 0,
            naverSellerCount = 0,
            naverSource = "not_found",
            searchQuery = query,
            searchUrl = searchUrl,
        )
    }
}

class DaangnLiveClient {
    private val headers = mapOf(
        "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        "Accept" to "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8",
        "Accept-Language" to "ko-KR,ko;q=0.9,en-US;q=0.8",
    )

    fun matchProduct(
        costcoName: String,
        costcoBrand: String,
        costcoPrice: Int,
        allowLive: Boolean = true,
    ): DaangnMatchResult {
        val query = DaangnHtmlParser.buildDaangnSearchQuery(costcoName, costcoBrand)
        val searchUrl = DaangnHtmlParser.buildDaangnSearchUrl(query)
        if (!allowLive || query.isBlank()) {
            return DaangnMatchResult(false, 0, 0, 0, 0, 0, 0, 0, emptyList(), searchUrl)
        }

        val url = DaangnHtmlParser.DAANGN_SEARCH_URL.toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .build()
            .toString()

        val res = HttpClients.fetchText(url, headers)
        val (ok, articles) = res.fold(
            onSuccess = { (code, html) ->
                if (code == 200) true to DaangnHtmlParser.parseDaangnSearchHtml(html)
                else false to emptyList()
            },
            onFailure = { false to emptyList() },
        )

        val matched = DaangnHtmlParser.matchDaangnMarketPrices(
            costcoName = costcoName,
            costcoBrand = costcoBrand,
            costcoPrice = costcoPrice,
            articles = articles,
            searchUrl = searchUrl,
        )
        if (matched.found) return matched

        val shortQ = query.split(" ").filter { it.isNotBlank() }.take(2).joinToString(" ")
        if (ok && articles.isEmpty() && shortQ.isNotBlank() && shortQ != query) {
            val sUrl = DaangnHtmlParser.buildDaangnSearchUrl(shortQ)
            val fullSUrl = DaangnHtmlParser.DAANGN_SEARCH_URL.toHttpUrl().newBuilder()
                .addQueryParameter("q", shortQ)
                .build()
                .toString()
            val shortPair = HttpClients.fetchText(fullSUrl, headers).getOrNull()
            if (shortPair != null && shortPair.first == 200) {
                val arts2 = DaangnHtmlParser.parseDaangnSearchHtml(shortPair.second)
                if (arts2.isNotEmpty()) {
                    return DaangnHtmlParser.matchDaangnMarketPrices(
                        costcoName = costcoName,
                        costcoBrand = costcoBrand,
                        costcoPrice = costcoPrice,
                        articles = arts2,
                        searchUrl = sUrl,
                    )
                }
            }
        }
        return matched
    }
}
