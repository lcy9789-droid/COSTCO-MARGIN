package com.costcomargin.hunter.engine

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * HTML/JSON 직접 파싱 유틸리티 모음 (코스트코 · 주간코코 · 네이버 · 당근).
 * Android Context에 의존하지 않는 순수 Kotlin 구현으로 JVM 단위테스트 지원.
 */
object JsonSliceScanner {
    /**
     * startIdx 위치의 '{'에서 시작하는 완전한 JSON 객체 끝 인덱스(포함)를 반환 (문자열 이스케이프 고려).
     */
    fun findMatchingBraceEnd(text: String, startIdx: Int, maxLen: Int = 24000): Int {
        if (startIdx < 0 || startIdx >= text.length || text[startIdx] != '{') return -1
        var depth = 0
        var inStr = false
        var escaped = false
        val limit = min(text.length, startIdx + maxLen)
        for (i in startIdx until limit) {
            val ch = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (inStr) {
                when (ch) {
                    '\\' -> escaped = true
                    '"' -> inStr = false
                }
                continue
            }
            when (ch) {
                '"' -> inStr = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    fun tryDecodeObjectContaining(text: String, markerPos: Int, scanBackLimit: Int = 4500): Pair<JSONObject, Int>? {
        val minStart = max(0, markerPos - scanBackLimit)
        var depth = 0
        for (i in markerPos downTo minStart) {
            when (text[i]) {
                '}' -> depth++
                '{' -> {
                    if (depth == 0) {
                        val endIdx = findMatchingBraceEnd(text, i)
                        if (endIdx >= markerPos) {
                            try {
                                val obj = JSONObject(text.substring(i, endIdx + 1))
                                return obj to (endIdx + 1)
                            } catch (_: Exception) {
                            }
                        }
                    } else {
                        depth--
                    }
                }
            }
        }
        return null
    }
}

object CostcoParser {

    private val KNOWN_BRANDS = listOf(
        "커클랜드", "센트룸", "종근당건강", "고려은단", "오쏘몰", "나우푸드",
        "세타필", "에스트라", "리쥬란", "닥터지", "피지오겔", "조말론",
        "브라운", "오랄비", "애플", "필립스", "닌자", "다이슨", "발뮤다",
        "브리타", "스탠리", "테팔", "캘빈클라인", "크록스", "스타벅스",
        "초즌푸드", "마누카헬스", "호놀룰루쿠키", "삼성", "LG", "비비고",
    )

    private val CATEGORY_MAP: List<Pair<String, List<String>>> = listOf(
        "정육/축산" to listOf("소고기", "돼지고기", "삼겹살", "목살", "한우", "갈비", "닭가슴살", "스테이크", "불고기"),
        "수산/해산물" to listOf("연어", "고등어", "초밥", "새우", "갈치", "전복", "랍스터", "회 ", "오징어"),
        "청과/과일" to listOf("딸기", "사과", "샤인머스캣", "블루베리", "체리", "바나나", "망고", "토마토"),
        "베이커리" to listOf("케이크", "크루아상", "머핀", "베이글", "식빵", "디너롤", "타르트"),
        "냉동식품" to listOf("냉동", "만두", "아이스크림", "하겐다즈", "감자튀김"),
        "가구" to listOf("소파", "리클라이너", "매트리스", "침대", "책상", "식탁", "선반", "철제선반", "안마의자"),
        "대형가전" to listOf("냉장고", "세탁기", "건조기", "스타일러", "에어컨", "qled", "oled", "스마트 tv", "식기세척기"),
        "건강기능식품" to listOf("비타민", "오메가", "유산균", "락토핏", "센트룸", "오쏘몰", "밀크씨슬", "루테인", "마그네슘", "프로폴리스", "콜라겐", "영양제"),
        "뷰티/화장품" to listOf("크림", "앰플", "세럼", "로션", "선스틱", "샴푸", "바디워시", "향수", "코롱", "세타필", "에스트라", "닥터지", "리쥬란", "피지오겔", "조말론", "가히"),
        "소형가전" to listOf("면도기", "전동칫솔", "에어팟", "드라이어", "에어랩", "블렌더", "믹서기", "커피머신", "청소기", "에어프라이어", "브라운", "오랄비", "필립스", "다이슨", "닌자"),
        "주방/생활" to listOf("브리타", "필터", "텀블러", "스탠리", "프라이팬", "테팔", "냄비", "화장지", "키친타월", "세제", "섬유유연제"),
        "패션/잡화" to listOf("드로즈", "팬티", "양말", "크록스", "운동화", "패딩", "자켓", "후드", "티셔츠", "캘빈클라인", "폴로", "노스페이스", "나이키", "아디다스"),
        "상온식품/커피" to listOf("원두", "캡슐", "커피", "올리브오일", "아보카도 오일", "마누카", "꿀", "쿠키", "초콜릿", "아몬드", "견과", "쌀", "생수", "라면", "스팸"),
    )

    private val THOUSAND_COMMA_RE = Regex("""(\d),(\d{3})(?!\d)""")
    private val FREEFORM_LINE_RE = Regex("""^(.+?)\s+([0-9]{3,})\s*(?:원|₩)?$""")
    private val LEADING_BRACKET_RE = Regex("""^\[[^\]]+\]\s*""")

    fun inferCategory(name: String): String {
        val lower = name.lowercase()
        for ((cat, kws) in CATEGORY_MAP) {
            if (kws.any { it in lower }) return cat
        }
        return "기타"
    }

    fun inferBrand(name: String): String {
        val lower = name.lowercase()
        for (b in KNOWN_BRANDS) {
            if (b.lowercase() in lower) return b
        }
        val first = LEADING_BRACKET_RE.replace(name.trim(), "").split(Regex("""\s+""")).firstOrNull() ?: ""
        return first.take(20)
    }

    fun mapUrlToCategory(urlPath: String, name: String): Pair<String, String> {
        val lower = urlPath.lowercase()
        return when {
            "/frozen" in lower -> "냉동식품" to "frozen"
            listOf("/chilled", "/refrigerated", "/meat", "/seafood", "/fresh", "/bakery", "/deli", "/produce").any { it in lower } ->
                "신선식품" to "chilled"
            listOf("/furniture", "/mattresses", "/patio", "/outdoor-living").any { it in lower } -> "가구" to "ambient"
            "/tires" in lower || "/automotive" in lower -> "자동차/타이어" to "ambient"
            listOf("/refrigerators", "/washers", "/dryers", "/tvs", "/electric-ranges", "/gas-stoves", "/dishwashers", "/air-conditioners").any { it in lower } ->
                "대형가전" to "ambient"
            "/healthsupplement" in lower || ("/health-beauty" in lower && listOf("비타민", "오메가", "유산균", "효소", "캡슐", "정").any { it in name }) ->
                "건강기능식품" to "ambient"
            "/beautyhouseholdpersonal-care" in lower || "/beauty" in lower || "/personal-care" in lower -> {
                if (listOf("치약", "세제", "휴지", "화장지", "타월", "청소", "필터").any { it in name.lowercase() }) {
                    "주방/생활" to "ambient"
                } else {
                    "뷰티/화장품" to "ambient"
                }
            }
            "/appliances" in lower || "/electronics" in lower || "/computers" in lower -> "소형가전" to "ambient"
            listOf("/clothingbagsaccessories", "/clothing", "/jewelry", "/shoes").any { it in lower } -> "패션/잡화" to "ambient"
            listOf("/kitchen", "/home", "/household", "/hardware").any { it in lower } -> "주방/생활" to "ambient"
            listOf("/grocery", "/food", "/beverages", "/coffee").any { it in lower } -> "상온식품/커피" to "ambient"
            else -> inferCategory(name) to "ambient"
        }
    }

    fun parseCostcoApiPayload(payload: JSONObject): Pair<Int, List<RawCostcoItem>> {
        val totalAvail = payload.optJSONObject("pagination")?.optInt("totalResults", 0) ?: 0
        val arr = payload.optJSONArray("products") ?: return totalAvail to emptyList()
        val items = mutableListOf<RawCostcoItem>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val code = p.optString("code", "").trim()
            val name = p.optString("name", "").trim()
            val priceVal = p.optJSONObject("price")?.optDouble("value", 0.0)?.roundToInt() ?: 0
            if (code.isEmpty() || name.isEmpty() || priceVal <= 0) continue

            val stockStatus = p.optJSONObject("stock")?.optString("stockLevelStatus", "inStock") ?: "inStock"
            if (stockStatus == "outOfStock") continue

            val regularVal = p.optJSONObject("basePrice")?.optDouble("value", priceVal.toDouble())?.roundToInt() ?: priceVal
            val discObj = p.optJSONObject("discountPrice")
            val discount = discObj?.optDouble("value", max(0, regularVal - priceVal).toDouble())?.roundToInt()
                ?: max(0, regularVal - priceVal)

            val coupon = p.optJSONObject("couponDiscount")
            val endRaw = (coupon?.optString("discountEndDate", "")?.takeIf { it.isNotBlank() }
                ?: p.optString("discountEndDate", ""))
            val endDate = if (endRaw.length >= 10) endRaw.take(10) else ""

            var imgUrl = ""
            val images = p.optJSONArray("images")
            if (images != null && images.length() > 0) {
                var picked: JSONObject? = null
                for (j in 0 until images.length()) {
                    val im = images.optJSONObject(j) ?: continue
                    val fmt = im.optString("format", "")
                    if (fmt == "product" || fmt == "thumbnail") {
                        picked = im
                        break
                    }
                }
                if (picked == null) picked = images.optJSONObject(0)
                val rawImg = picked?.optString("url", "") ?: ""
                if (rawImg.isNotBlank()) {
                    imgUrl = if (rawImg.startsWith("http")) rawImg else "https://www.costco.co.kr$rawImg"
                }
            }

            val rawUrl = p.optString("url", "")
            val prodUrl = when {
                rawUrl.startsWith("http") -> rawUrl
                rawUrl.isNotBlank() -> "https://www.costco.co.kr$rawUrl"
                else -> ""
            }
            val (category, storageType) = mapUrlToCategory(rawUrl, name)
            val avgWeight = p.optDouble("averageWeight", Double.NaN).takeIf { !it.isNaN() && it > 0.0 }
            val isTire = p.optBoolean("tire", false)

            val descParts = mutableListOf<String>()
            if (discount > 0 && endDate.isNotEmpty()) {
                descParts.add("코스트코 공식 할인 -${"%,d".format(discount)}원 (~$endDate)")
            } else if (discount > 0) {
                descParts.add("코스트코 공식 할인 -${"%,d".format(discount)}원")
            }
            if (p.optBoolean("shippingIncluded", false)) {
                descParts.add("배송비포함 온라인가")
            }

            items.add(
                RawCostcoItem(
                    costcoCode = "COSTCO-$code",
                    name = name,
                    brand = inferBrand(name),
                    category = category,
                    subcategory = "코스트코실시간",
                    storageType = storageType,
                    sourceType = "costco_online_live",
                    costcoPrice = priceVal,
                    costcoRegularPrice = max(regularVal, priceVal),
                    costcoDiscount = discount,
                    isOnSale = discount > 0,
                    costcoUrl = prodUrl,
                    imageUrl = imgUrl,
                    weightKg = avgWeight,
                    isTire = isTire,
                    description = descParts.joinToString(" · ").ifBlank { "코스트코 코리아 실시간 수집 상품" },
                )
            )
        }
        return totalAvail to items
    }

    fun parseBulkCostcoText(rawText: String): List<RawCostcoItem> {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val result = mutableListOf<RawCostcoItem>()
        for ((idx, line) in lines.withIndex()) {
            if (idx == 0 &&
                listOf("상품명", "품목명", "product", "name").any { it in line.lowercase() } &&
                listOf("가격", "금액", "시세", "price").any { it in line.lowercase() }
            ) {
                continue
            }

            var normLine = line
            while (true) {
                val replaced = THOUSAND_COMMA_RE.replace(normLine, "$1$2")
                if (replaced == normLine) break
                normLine = replaced
            }

            var name = ""
            var price = 0
            var cat = ""

            fun parseIntPrice(s: String): Int = s.filter(Char::isDigit).toIntOrNull() ?: 0

            when {
                "|" in normLine -> {
                    val parts = normLine.split("|").map { it.trim() }
                    name = parts.getOrElse(0) { "" }
                    price = parseIntPrice(parts.getOrElse(1) { "" })
                    cat = parts.getOrElse(2) { "" }
                }
                "\t" in normLine -> {
                    val parts = normLine.split("\t").map { it.trim() }
                    name = parts.getOrElse(0) { "" }
                    price = parseIntPrice(parts.getOrElse(1) { "" })
                    cat = parts.getOrElse(2) { "" }
                }
                "," in normLine -> {
                    val parts = normLine.split(",").map { it.trim() }
                    if (parts.size >= 2) {
                        val p = parseIntPrice(parts[1])
                        if (p >= 500) {
                            name = parts[0]
                            price = p
                            cat = parts.getOrElse(2) { "" }
                        }
                    }
                }
            }

            if (name.isEmpty() || price <= 0) {
                val m = FREEFORM_LINE_RE.find(normLine)
                if (m != null) {
                    name = m.groupValues[1].trim(' ', '-', '·', '•')
                    price = parseIntPrice(m.groupValues[2])
                }
            }

            if (name.isEmpty() || price < 500) continue
            val finalCat = cat.ifBlank { inferCategory(name) }
            val hashBytes = MessageDigest.getInstance("MD5").digest(name.toByteArray(Charsets.UTF_8))
            val hexHash = hashBytes.take(4).joinToString("") { "%02X".format(it) }
            result.add(
                RawCostcoItem(
                    costcoCode = "USER-$hexHash",
                    name = name,
                    brand = inferBrand(name),
                    category = finalCat,
                    subcategory = "사용자등록",
                    storageType = "ambient",
                    sourceType = "user_import",
                    costcoPrice = price,
                    costcoRegularPrice = price,
                    costcoDiscount = 0,
                    costcoOfflinePrice = price,
                    offlinePriceSource = "manual",
                    description = "사용자 일괄 등록 상품",
                )
            )
        }
        return result
    }
}

data class WeeklyCocoStoreEntry(
    val productCode: String,
    val name: String,
    val storePrice: Int,
    val originalPrice: Int,
    val discountPrice: Int,
    val saleEndDate: String,
    val updatedDate: String,
    val sourceType: String,
    val isVerifiedStore: Boolean,
    val priceTagUrl: String,
    val productImageUrl: String,
    val detailUrl: String,
    val categoryRaw: String,
    val richness: Int,
)

object WeeklyCocoParser {
    const val WEEKLYCOCO_URL = "https://weeklycoco.kr/"
    private val NEXT_F_RE = Regex("""self\.__next_f\.push\(\[1,"(.*?)"\]\)""", RegexOption.DOT_MATCHES_ALL)

    fun parseWeeklyCocoHtml(htmlText: String): Map<String, WeeklyCocoStoreEntry> {
        if (htmlText.isBlank()) return emptyMap()
        val matches = NEXT_F_RE.findAll(htmlText).toList()
        if (matches.isEmpty()) return emptyMap()

        val joined = buildString {
            for (m in matches) {
                val rawChunk = m.groupValues[1]
                val decoded = try {
                    JSONArray("""["$rawChunk"]""").getString(0)
                } catch (_: Exception) {
                    rawChunk.replace("\\\"", "\"").replace("\\\\", "\\")
                }
                append(decoded)
            }
        }

        val marker = "\"product_code\""
        val byCode = mutableMapOf<String, WeeklyCocoStoreEntry>()
        var idx = 0
        while (idx < joined.length) {
            val pos = joined.indexOf(marker, idx)
            if (pos == -1) break

            val decoded = JsonSliceScanner.tryDecodeObjectContaining(joined, pos, scanBackLimit = 2200)
            if (decoded == null) {
                idx = pos + marker.length
                continue
            }
            val (obj, nextIdx) = decoded
            idx = max(nextIdx, pos + marker.length)

            val rawCode = obj.optString("product_code", "")
            val code = rawCode.filter(Char::isDigit)
            val lastPrice = obj.optDouble("last_price", 0.0).roundToInt()
            if (code.isEmpty() || lastPrice <= 0) continue

            if (obj.optBoolean("is_online_only", false) || obj.optString("source_type", "") == "online") {
                continue
            }

            val origPrice = obj.optDouble("original_price", lastPrice.toDouble()).roundToInt()
            val discPrice = obj.optDouble("discount_price", max(0, origPrice - lastPrice).toDouble()).roundToInt()
            val rawImg = obj.optString("image_url", "")
            val prodImg = obj.optString("product_image_url", "")
            val priceTagUrl = if ("price-tags" in rawImg) rawImg else ""
            val srcTypeRaw = obj.optString("source_type", "")
            val isVerified = srcTypeRaw == "store" || priceTagUrl.isNotEmpty()
            val updatedRaw = obj.optString("updated_at", "").ifBlank { obj.optString("sale_start_date", "") }
            val updatedDate = if (updatedRaw.length >= 10) updatedRaw.take(10) else ""
            val saleEnd = obj.optString("sale_end_date", "").let { if (it.length >= 10) it.take(10) else it }
            val wcId = obj.optString("id", "")
            val detailUrl = if (wcId.isNotBlank()) "https://weeklycoco.kr/product/$wcId" else WEEKLYCOCO_URL
            val srcType = srcTypeRaw.ifBlank { if (priceTagUrl.isNotEmpty()) "store_tag" else "catalog" }

            val entry = WeeklyCocoStoreEntry(
                productCode = code,
                name = obj.optString("name", "").trim(),
                storePrice = lastPrice,
                originalPrice = max(origPrice, lastPrice),
                discountPrice = discPrice,
                saleEndDate = saleEnd,
                updatedDate = updatedDate,
                sourceType = srcType,
                isVerifiedStore = isVerified,
                priceTagUrl = priceTagUrl,
                productImageUrl = prodImg.ifBlank { rawImg },
                detailUrl = detailUrl,
                categoryRaw = obj.optString("category", ""),
                richness = obj.length() + (if (srcTypeRaw == "store") 10 else 0),
            )

            val prev = byCode[code]
            if (prev == null || entry.richness > prev.richness) {
                byCode[code] = entry
            }
        }
        return byCode
    }

    fun enrichItemWithOfflinePrice(item: RawCostcoItem, storeMap: Map<String, WeeklyCocoStoreEntry>): RawCostcoItem {
        if (storeMap.isEmpty() || item.offlinePriceSource == "weeklycoco_store") return item
        val numericCode = item.costcoCode.filter(Char::isDigit)
        if (numericCode.isEmpty()) return item
        val info = storeMap[numericCode] ?: return item
        if (info.storePrice <= 0 || !info.isVerifiedStore) return item
        if (item.costcoPrice > 0 && info.storePrice > item.costcoPrice) return item

        return item.copy(
            costcoOfflinePrice = info.storePrice,
            offlinePriceSource = "weeklycoco_store",
            offlinePriceDate = info.updatedDate,
            offlinePriceTagUrl = info.priceTagUrl,
            offlineSourceUrl = info.detailUrl,
        )
    }

    fun getStoreOnlyItems(
        existingCodes: Set<String>,
        storeMap: Map<String, WeeklyCocoStoreEntry>,
        maxExtra: Int = 180,
        settings: AppSettings = AppSettings(),
    ): List<RawCostcoItem> {
        val candidates = storeMap.values
            .filter { v ->
                v.productCode !in existingCodes &&
                    v.isVerifiedStore &&
                    v.storePrice >= 5000 &&
                    v.name.isNotBlank()
            }
            .sortedWith(
                compareByDescending<WeeklyCocoStoreEntry> { if (it.sourceType == "store") 1 else 0 }
                    .thenByDescending { if (it.discountPrice > 0) 1 else 0 }
                    .thenByDescending { if (it.originalPrice > 0) it.discountPrice.toDouble() / it.originalPrice else 0.0 }
                    .thenByDescending { it.discountPrice }
                    .thenByDescending { it.updatedDate }
            )

        val extras = mutableListOf<RawCostcoItem>()
        for (v in candidates) {
            if (extras.size >= maxExtra) break
            val inferredCat = CostcoParser.inferCategory(v.name)
            val dec = EligibilityFilter.evaluateProductEligibility(
                name = v.name,
                category = inferredCat,
                subcategory = v.categoryRaw,
                storageType = "ambient",
                settings = settings,
            )
            if (!dec.allowed) continue

            val desc = buildString {
                append("주간코코 실제 오프라인 매장 가격표")
                if (v.discountPrice > 0) {
                    append(" (-${"%,d".format(v.discountPrice)}원 할인")
                    if (v.saleEndDate.isNotBlank()) append(", ~${v.saleEndDate}")
                    append(")")
                }
            }
            extras.add(
                RawCostcoItem(
                    costcoCode = "COSTCO-${v.productCode}",
                    name = v.name,
                    brand = CostcoParser.inferBrand(v.name),
                    category = inferredCat,
                    subcategory = "오프라인매장전용",
                    storageType = "ambient",
                    sourceType = "costco_offline_live",
                    costcoPrice = v.storePrice,
                    costcoRegularPrice = v.originalPrice,
                    costcoDiscount = v.discountPrice,
                    costcoOfflinePrice = v.storePrice,
                    offlinePriceSource = "weeklycoco_store",
                    offlinePriceDate = v.updatedDate,
                    offlinePriceTagUrl = v.priceTagUrl,
                    offlineSourceUrl = v.detailUrl,
                    isOnSale = v.discountPrice > 0,
                    costcoUrl = v.detailUrl,
                    imageUrl = v.productImageUrl,
                    description = desc,
                )
            )
        }
        return extras
    }
}

object NaverHtmlParser {

    fun parseNaverSearchHtml(htmlText: String, excludeOversea: Boolean = true): List<NaverCandidate> {
        if (htmlText.isBlank() || "discountedSalePrice" !in htmlText) return emptyList()

        val marker = "\"discountedSalePrice\""
        val results = mutableListOf<NaverCandidate>()
        val seenKeys = mutableSetOf<String>()
        var idx = 0

        while (idx < htmlText.length) {
            val pos = htmlText.indexOf(marker, idx)
            if (pos == -1) break

            val decoded = JsonSliceScanner.tryDecodeObjectContaining(htmlText, pos, scanBackLimit = 4500)
            if (decoded == null) {
                idx = pos + marker.length
                continue
            }
            val (obj, nextIdx) = decoded
            idx = max(nextIdx, pos + marker.length)

            if (!obj.has("productName") && !obj.has("title")) continue
            val isOversea = obj.optBoolean("isOverseaProduct", false)
            if (excludeOversea && isOversea) continue

            val cleanName = NaverMatcher.stripHtml(
                obj.optString("productName", "").ifBlank { obj.optString("title", "") }
            )
            if (cleanName.isBlank()) continue

            val extra = obj.optJSONObject("shoppingExtraInfo")
            val discPrice = obj.optInt("discountedSalePrice", 0)
            val salePrice = obj.optInt("salePrice", 0)
            val deliveryPrice = extra?.optInt("deliveryPrice", 0) ?: 0
            val lprice = if (deliveryPrice > 0 && (discPrice == 0 || deliveryPrice >= discPrice)) {
                deliveryPrice
            } else {
                if (discPrice > 0) discPrice else salePrice
            }
            if (lprice <= 0) continue

            val nvMid = obj.optString("nvMid", "").trim()
            val rawMall = obj.optString("mallName", "").trim()
            val mallName = rawMall.ifBlank { "네이버 가격비교" }
            val dedupKey = nvMid.ifBlank { "$cleanName:$mallName:$lprice" }
            if (!seenKeys.add(dedupKey)) continue

            var link = ""
            val prodUrlVal = obj.opt("productUrl")
            if (prodUrlVal is JSONObject) {
                link = prodUrlVal.optString("pcUrl", "").ifBlank { prodUrlVal.optString("mobileUrl", "") }.trim()
            } else if (prodUrlVal is String) {
                link = prodUrlVal.trim()
            }
            if (link.isEmpty() && nvMid.isNotEmpty()) {
                link = "https://search.shopping.naver.com/catalog/$nvMid"
            }

            var imageUrl = ""
            val images = obj.optJSONArray("images")
            if (images != null && images.length() > 0) {
                val first = images.opt(0)
                if (first is JSONObject) {
                    imageUrl = first.optString("imageUrl", "")
                } else if (first is String) {
                    imageUrl = first
                }
            }

            results.add(
                NaverCandidate(
                    title = cleanName,
                    lprice = lprice,
                    mallName = mallName,
                    link = link,
                    image = imageUrl,
                    productId = nvMid,
                    productType = if (rawMall.isEmpty()) "1" else "2",
                    brand = obj.optString("brandName", ""),
                    maker = "",
                    purchaseCount = obj.optInt("purchaseCount", 0),
                    reviewCount = obj.optInt("totalReviewCount", 0),
                    keepCount = extra?.optInt("keepCount", 0) ?: 0,
                    reviewScore = obj.optDouble("averageReviewScore", 0.0),
                    isOversea = isOversea,
                )
            )
        }
        return results
    }
}

data class DaangnArticle(
    val id: String,
    val title: String,
    val price: Int,
    val status: String = "Ongoing",
    val region: String = "",
    val content: String = "",
    val createdAt: String = "",
    val boostedAt: String = "",
    val url: String = "",
    val thumbnail: String = "",
)

data class DaangnMatchResult(
    val found: Boolean,
    val daangnListingCount: Int,
    val daangnExcludedUsedCount: Int,
    val daangnTotalListings: Int,
    val daangnRecent14dCount: Int,
    val daangnMinPrice: Int,
    val daangnMedianPrice: Int,
    val daangnAvgPrice: Int,
    val daangnTopListings: List<DaangnListingItem>,
    val daangnSearchUrl: String,
)

object DaangnHtmlParser {
    const val DAANGN_SEARCH_URL = "https://www.daangn.com/kr/search/buy-sell/"

    private val REMIX_RE = Regex("""window\.__remixContext\s*=\s*(\{.*?\});\s*</script>""", RegexOption.DOT_MATCHES_ALL)
    private val LD_JSON_RE = Regex("""<script[^>]*type="application/ld\+json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
    private val MG_NOISE_RE = Regex("""\d+(?:,\d+)*(?:\.\d+)?\s*(?:mg|mcg|iu)\b""", RegexOption.IGNORE_CASE)
    private val BOX_BUNDLE_RE = Regex("""(\d+)\s*(?:박스|box|장\s*묶음|개\s*묶음|묶음)""")
    private val SUPER_SINGLE_RE = Regex("""슈퍼\s*싱글|\bss\b""")
    private val SINGLE_BED_RE = Regex("""(?<!슈퍼)(?<!슈퍼 )싱글|\bsingle\b""")
    private val QUEEN_BED_RE = Regex("""퀸|\bqueen\b""")
    private val KING_BED_RE = Regex("""킹|\bking\b""")

    private val USED_OR_OPENED_KEYWORDS = listOf(
        "중고", "개봉", "뜯은", "뜯어", "먹다남은", "쓰다남은", "반쯤", "몇번", "몇 번",
        "사용감", "실사용", "사용했", "사용한", "사용하던", "착용했", "착용한", "입었", "입은",
        "신었", "신은", "시착", "세탁했", "세탁한", "빨래",
        "택제거", "택 제거", "택없", "택 없", "택 뗌", "택뗌", "박스없", "박스 없",
        "단순개봉", "개봉만", "개봉품", "테스트만",
        "1회 사용", "1회 착용", "1회 시착", "2회 사용", "2회 착용",
        "한번 입", "한번 사용", "한번 착용", "두번 입", "두번 사용", "잠깐 입", "잠깐 사용",
        "하자", "기스", "스크래치", "얼룩", "오염", "찢어", "잔량",
        "먹다 남은", "쓰다 남은", "빈통", "빈병", "공병", "빈박스", "소분", "나눔", "무료나눔",
        "유통기한 지남", "소비기한 지남", "부품용", "고장",
    )

    private val SAFE_NEGATION_PHRASES = listOf(
        "미개봉", "미사용", "미착용", "개봉안함", "개봉 안함", "개봉안한", "개봉 안한",
        "사용안함", "사용 안함", "사용안한", "사용 안한", "사용x", "사용 x",
        "착용안함", "착용 안함", "착용x", "착용 x",
        "하자없", "하자 없", "오염없", "오염 없", "기스없", "기스 없", "사용감없", "사용감 없",
    )

    private val UNOPENED_HINTS = listOf(
        "미개봉", "새상품", "새제품", "미사용", "미착용", "신품",
        "택달린", "택 달린", "택채", "택있는", "택 있는", "택 그대로",
        "새거", "새것", "완전새", "미개봉품",
    )

    private val APPAREL_TYPE_GROUPS: List<Pair<String, List<String>>> = listOf(
        "bottom" to listOf("바지", "팬츠", "조거", "레깅스", "슬랙스", "청바지", "반바지", "치마", "스커트"),
        "top_outer" to listOf("자켓", "재킷", "집업", "후드", "맨투맨", "니트", "티셔츠", "셔츠", "블라우스", "점퍼", "코트", "조끼", "가디건"),
        "underwear" to listOf("팬티", "드로즈", "브라", "내의", "양말", "파자마", "잠옷"),
        "footwear" to listOf("운동화", "워킹화", "러닝화", "신발", "슈즈", "부츠", "슬리퍼"),
    )

    private val SINGLE_UNIT_HINTS = listOf(
        "낱개", "단품", "1개만", "한개만", "1개 판매", "1개판매", "1개 가격", "1개가격", "개당", "1병", "1통", "1팩만",
    )

    private fun parseIntPrice(raw: Any?): Int {
        if (raw is Number) return raw.toDouble().roundToInt()
        return raw?.toString()?.filter(Char::isDigit)?.toIntOrNull() ?: 0
    }

    fun parseDaangnSearchHtml(htmlText: String): List<DaangnArticle> {
        if (htmlText.isBlank()) return emptyList()
        val articles = mutableListOf<DaangnArticle>()
        val seen = mutableSetOf<String>()

        val mRemix = REMIX_RE.find(htmlText)
        if (mRemix != null) {
            try {
                val ctx = JSONObject(mRemix.groupValues[1])
                val loaderData = ctx.optJSONObject("state")?.optJSONObject("loaderData")
                var rawList: JSONArray? = null
                if (loaderData != null) {
                    val keys = loaderData.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val valObj = loaderData.optJSONObject(key)
                        val candidateArr = valObj?.optJSONArray("buySellArticles")
                        if (candidateArr != null) {
                            rawList = candidateArr
                            break
                        }
                    }
                }
                if (rawList != null) {
                    for (i in 0 until rawList.length()) {
                        val a = rawList.optJSONObject(i) ?: continue
                        val title = a.optString("title", "").trim()
                        val price = parseIntPrice(a.opt("price"))
                        if (title.isEmpty() || price <= 0) continue

                        val href = a.optString("href", "").trim()
                        val fullUrl = when {
                            href.startsWith("http") -> href
                            href.isNotBlank() -> "https://www.daangn.com$href"
                            else -> ""
                        }
                        val aid = a.optString("id", "").ifBlank { fullUrl.ifBlank { "$title:$price" } }
                        if (!seen.add(aid)) continue

                        val regionObj = a.opt("region")
                        val regionName = when (regionObj) {
                            is JSONObject -> regionObj.optString("name", "")
                            is String -> regionObj
                            else -> ""
                        }
                        val createdAt = a.optString("createdAt", "").take(10)
                        val boostedAt = a.optString("boostedAt", createdAt).ifBlank { createdAt }.take(10)

                        articles.add(
                            DaangnArticle(
                                id = aid,
                                title = title,
                                price = price,
                                status = a.optString("status", "Ongoing").ifBlank { "Ongoing" },
                                region = regionName,
                                content = a.optString("content", "").take(300),
                                createdAt = createdAt,
                                boostedAt = boostedAt,
                                url = fullUrl,
                                thumbnail = a.optString("thumbnail", ""),
                            )
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }

        if (articles.isNotEmpty()) return articles

        // Fallback: schema.org JSON-LD ItemList
        for (m in LD_JSON_RE.findAll(htmlText)) {
            try {
                val obj = JSONObject(m.groupValues[1])
                if (obj.optString("@type") != "ItemList") continue
                val els = obj.optJSONArray("itemListElement") ?: continue
                for (i in 0 until els.length()) {
                    val prod = els.optJSONObject(i)?.optJSONObject("item") ?: continue
                    val title = prod.optString("name", "").trim()
                    val price = parseIntPrice(prod.optJSONObject("offers")?.opt("price"))
                    val url = prod.optString("url", "")
                    if (title.isEmpty() || price <= 0) continue
                    val dedup = url.ifBlank { "$title:$price" }
                    if (!seen.add(dedup)) continue
                    articles.add(
                        DaangnArticle(
                            id = dedup,
                            title = title,
                            price = price,
                            content = prod.optString("description", "").take(200),
                            url = url,
                        )
                    )
                }
            } catch (_: Exception) {
            }
        }
        return articles
    }

    private fun extractBeddingSizes(text: String): Set<String> {
        var low = text.lowercase()
        val found = mutableSetOf<String>()
        if (SUPER_SINGLE_RE.containsMatchIn(low)) {
            found.add("super_single")
            low = SUPER_SINGLE_RE.replace(low, " ")
        }
        if (SINGLE_BED_RE.containsMatchIn(low)) found.add("single")
        if (QUEEN_BED_RE.containsMatchIn(low)) found.add("queen")
        if (KING_BED_RE.containsMatchIn(low)) found.add("king")
        return found
    }

    private fun extractApparelGroups(text: String): Set<String> {
        val low = text.lowercase()
        return APPAREL_TYPE_GROUPS.mapNotNull { (grp, kws) ->
            if (kws.any { it in low }) grp else null
        }.toSet()
    }

    private fun extractBoxBundleCount(text: String): Int {
        val nums = BOX_BUNDLE_RE.findAll(text.lowercase())
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it in 1..20 }
            .toList()
        return nums.maxOrNull() ?: 0
    }

    fun scoreDaangnArticle(
        costcoName: String,
        costcoBrand: String,
        costcoPrice: Int,
        article: DaangnArticle,
        requireUnopened: Boolean = true,
    ): Triple<Double, Boolean, String> {
        if (article.title.isBlank() || article.price <= 0) return Triple(0.0, false, "invalid")

        val combinedLower = "${article.title} ${article.content}".lowercase()
        val isUnopened = UNOPENED_HINTS.any { it in combinedLower }

        var sanitized = combinedLower
        for (safe in SAFE_NEGATION_PHRASES) {
            sanitized = sanitized.replace(safe, " ")
        }
        for (bad in USED_OR_OPENED_KEYWORDS) {
            if (bad in sanitized && bad !in costcoName.lowercase()) {
                return Triple(0.0, false, "excluded_used")
            }
        }
        if (requireUnopened && !isUnopened) {
            return Triple(0.0, false, "excluded_unverified_used")
        }

        // 1) 침구 사이즈 불일치 차단
        val sizesC = extractBeddingSizes(costcoName)
        val sizesD = extractBeddingSizes(article.title)
        if (sizesC.isNotEmpty() && sizesD.isNotEmpty() && (sizesC intersect sizesD).isEmpty()) {
            return Triple(0.0, isUnopened, "excluded_size_mismatch")
        }

        // 2) 의류 품목 불일치 차단
        val typesC = extractApparelGroups(costcoName)
        val typesD = extractApparelGroups(article.title)
        if (typesC.isNotEmpty() && typesD.isNotEmpty() && (typesC intersect typesD).isEmpty()) {
            return Triple(0.0, isUnopened, "excluded_type_mismatch")
        }

        // 3) 묶음 배수 / 낱개 판매 차단
        val sigC = NaverMatcher.extractQuantitySignature(costcoName)
        val sigD = NaverMatcher.extractQuantitySignature("${article.title} ${article.content.take(120)}")
        val boxC = extractBoxBundleCount(costcoName)
        val boxD = extractBoxBundleCount(article.title)
        if (boxD >= 2) {
            val boxRatio = NaverMatcher.compareRatio(max(1, boxC).toDouble(), boxD.toDouble())
            if (boxC == 0 || (boxRatio != null && boxRatio > 1.3)) {
                return Triple(0.0, isUnopened, "excluded_bundle_mismatch")
            }
        }

        val isMultipack = sigC.packMult >= 2 || (sigC.count != null && sigC.count >= 2)
        if (isMultipack && SINGLE_UNIT_HINTS.any { it in combinedLower }) {
            return Triple(0.0, isUnopened, "excluded_single_unit")
        }

        val normC = NaverMatcher.normalizeTitle(costcoName)
        val normD = NaverMatcher.normalizeTitle(article.title)
        val tokC = NaverMatcher.tokenize(normC)
        val tokD = NaverMatcher.tokenize(normD)
        if (tokC.isEmpty() || tokD.isEmpty()) return Triple(0.0, isUnopened, "no_tokens")

        val overlap = tokC intersect tokD
        val recall = overlap.size.toDouble() / max(1, tokC.size)
        val jaccard = overlap.size.toDouble() / max(1, (tokC union tokD).size)
        val seqRatio = NaverMatcher.sequenceSimilarityRatio(normC, normD)

        if (overlap.isEmpty() || (tokC.size >= 3 && recall < 0.30)) {
            return Triple(0.0, isUnopened, "low_overlap")
        }

        var score = (recall * 48.0) + (jaccard * 20.0) + (seqRatio * 15.0)
        val brandLower = costcoBrand.lowercase().trim()
        if (brandLower.isNotEmpty()) {
            score += if (brandLower in combinedLower) 14.0 else -28.0
        }

        var specMatched = false
        for ((va, vb) in listOf(
            sigC.volumeMl to sigD.volumeMl,
            sigC.weightG to sigD.weightG,
            sigC.count?.toDouble() to sigD.count?.toDouble(),
        )) {
            val ratio = NaverMatcher.compareRatio(va, vb)
            if (ratio != null) {
                specMatched = true
                when {
                    ratio <= 1.15 -> score += 16.0
                    ratio <= 1.35 -> score += 4.0
                    else -> return Triple(0.0, isUnopened, "excluded_qty_mismatch")
                }
            }
        }
        if (!specMatched && sigC.packMult != sigD.packMult) {
            val multRatio = NaverMatcher.compareRatio(sigC.packMult.toDouble(), sigD.packMult.toDouble())
            if (multRatio != null && multRatio > 1.3) {
                return Triple(0.0, isUnopened, "excluded_pack_mismatch")
            }
        }

        if (isUnopened) score += 8.0

        if (costcoPrice > 0) {
            val pRatio = article.price.toDouble() / costcoPrice.toDouble()
            if (pRatio < 0.35 || pRatio > 2.8) score -= 35.0
        }

        val clamped = (max(0.0, min(100.0, score)) * 10.0).roundToInt() / 10.0
        return Triple(clamped, isUnopened, "ok")
    }

    private fun isRelevantDaangnArticle(costcoName: String, costcoBrand: String, art: DaangnArticle): Boolean {
        if (art.title.isBlank()) return false
        val combined = "${art.title} ${art.content}".lowercase()
        val tokC = NaverMatcher.tokenize(NaverMatcher.normalizeTitle(costcoName))
        val tokD = NaverMatcher.tokenize(NaverMatcher.normalizeTitle(art.title))
        if (tokC.isEmpty() || tokD.isEmpty()) return false
        val overlap = tokC intersect tokD
        if (overlap.isEmpty()) return false
        if (tokC.size >= 3) {
            val recall = overlap.size.toDouble() / tokC.size
            val brandL = costcoBrand.lowercase().trim()
            return recall >= 0.25 || (brandL.isNotEmpty() && brandL in combined && overlap.isNotEmpty())
        }
        return true
    }

    private fun countRecentActiveArticles(articles: List<DaangnArticle>, days: Int = 14): Int {
        val cutoff = Instant.now().minus(days.toLong(), ChronoUnit.DAYS).toString().take(10)
        return articles.count { art ->
            val latest = maxOf(art.createdAt, art.boostedAt)
            latest.isNotEmpty() && latest >= cutoff
        }
    }

    fun matchDaangnMarketPrices(
        costcoName: String,
        costcoBrand: String,
        costcoPrice: Int,
        articles: List<DaangnArticle>,
        searchUrl: String = "",
        minConfidence: Double = 62.0,
        requireUnopened: Boolean = true,
    ): DaangnMatchResult {
        val relevant = articles.filter { isRelevantDaangnArticle(costcoName, costcoBrand, it) }
        val totalListings = relevant.size
        val recent14d = countRecentActiveArticles(relevant, days = 14)

        val scored = mutableListOf<DaangnListingItem>()
        var excludedUsed = 0
        for (art in articles) {
            val (conf, isUnopened, code) = scoreDaangnArticle(
                costcoName = costcoName,
                costcoBrand = costcoBrand,
                costcoPrice = costcoPrice,
                article = art,
                requireUnopened = requireUnopened,
            )
            if (code == "excluded_used" || code == "excluded_unverified_used") {
                excludedUsed++
                continue
            }
            if (conf >= minConfidence) {
                scored.add(
                    DaangnListingItem(
                        title = art.title,
                        price = art.price,
                        region = art.region,
                        status = art.status,
                        createdAt = art.createdAt,
                        url = art.url,
                        isUnopened = isUnopened,
                        confidence = conf,
                    )
                )
            }
        }

        if (scored.isEmpty()) {
            return DaangnMatchResult(
                found = false,
                daangnListingCount = 0,
                daangnExcludedUsedCount = excludedUsed,
                daangnTotalListings = totalListings,
                daangnRecent14dCount = recent14d,
                daangnMinPrice = 0,
                daangnMedianPrice = 0,
                daangnAvgPrice = 0,
                daangnTopListings = emptyList(),
                daangnSearchUrl = searchUrl,
            )
        }

        val maxConf = scored.maxOf { it.confidence }
        val tight = scored.filter { it.confidence >= max(minConfidence, maxConf - 22.0) }
            .ifEmpty { scored }
            .sortedWith(compareByDescending<DaangnListingItem> { it.confidence }.thenBy { it.price })

        val prices = tight.map { it.price }.sorted()
        val minP = prices.first()
        val medP = if (prices.size % 2 == 1) {
            prices[prices.size / 2]
        } else {
            ((prices[prices.size / 2 - 1] + prices[prices.size / 2]) / 2.0).roundToInt()
        }
        val avgP = (prices.sum().toDouble() / prices.size).roundToInt()

        return DaangnMatchResult(
            found = true,
            daangnListingCount = tight.size,
            daangnExcludedUsedCount = excludedUsed,
            daangnTotalListings = totalListings,
            daangnRecent14dCount = recent14d,
            daangnMinPrice = minP,
            daangnMedianPrice = medP,
            daangnAvgPrice = avgP,
            daangnTopListings = tight.take(3),
            daangnSearchUrl = searchUrl,
        )
    }

    fun buildDaangnSearchQuery(name: String, brand: String = ""): String {
        val base = NaverMatcher.buildNaverSearchQuery(name, brand)
        var cleaned = base.replace(Regex("""최소구매\d*"""), "")
        cleaned = MG_NOISE_RE.replace(cleaned, "")
        cleaned = cleaned.replace(Regex("""\s+"""), " ").trim()
        val tokens = cleaned.split(" ").filter { it.isNotBlank() }
        return if (tokens.size > 4) {
            val head = tokens.take(3)
            val qty = tokens.drop(3).filter { it.any(Char::isDigit) }.take(1)
            (head + qty).joinToString(" ")
        } else {
            tokens.joinToString(" ")
        }
    }

    fun buildDaangnSearchUrl(query: String): String =
        "$DAANGN_SEARCH_URL?q=${URLEncoder.encode(query, "UTF-8").replace("+", "%20")}"
}
