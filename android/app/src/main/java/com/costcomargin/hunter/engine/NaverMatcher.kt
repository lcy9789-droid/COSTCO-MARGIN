package com.costcomargin.hunter.engine

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 네이버 쇼핑 후보 매칭 및 규격/용량 비교 엔진 (backend/matcher.py 1:1 이식).
 */
data class QuantitySignature(
    val volumeMl: Double? = null,
    val weightG: Double? = null,
    val count: Int? = null,
    val boxCount: Int? = null,
    val packMult: Int = 1,
)

data class NaverCandidate(
    val title: String,
    val lprice: Int,
    val mallName: String = "네이버쇼핑",
    val link: String = "",
    val image: String = "",
    val productId: String = "",
    val productType: String = "2",
    val brand: String = "",
    val maker: String = "",
    val purchaseCount: Int = 0,
    val reviewCount: Int = 0,
    val keepCount: Int = 0,
    val reviewScore: Double = 0.0,
    val isOversea: Boolean = false,
)

data class NaverMatchOutput(
    val matched: Boolean,
    val naverLowestPrice: Int,
    val naverMedianPrice: Int,
    val matchConfidence: Double,
    val matchedTitle: String,
    val matchedMall: String,
    val matchedUrl: String,
    val matchedImage: String,
    val topMatches: List<NaverMatchItem>,
    val naverPurchaseCount: Int,
    val naverReviewCount: Int,
    val naverKeepCount: Int,
    val naverSellerCount: Int,
    val naverSource: String = "not_found",
    val searchQuery: String = "",
    val searchUrl: String = "",
)

object NaverMatcher {

    private val NOISE_WORDS = listOf(
        "코스트코", "costco", "코코", "구매대행", "정품", "공식", "무료배송",
        "당일발송", "빠른배송", "특가", "할인", "세일", "최저가", "신상", "인기",
        "국내배송", "국내정품", "대용량", "세트",
    )

    private val REJECT_NAVER_KEYWORDS = listOf(
        "중고", "리퍼", "전시품", "반품", "스크래치", "빈박스", "공병",
        "샘플", "증정품", "사은품", "소분", "낱개", "체험분", "1회분",
        "렌탈", "대여", "케이스만", "부품만", "리필용기",
    )

    private val HTML_TAG_RE = Regex("<[^>]+>")
    private val PUNCT_RE = Regex("""[\[\]\(\)\{\}/·,|_+~!?\"'`]""")
    private val WS_RE = Regex("""\s+""")
    private val BRACKET_RE = Regex("""\[[^\]]*\]""")
    private val PAREN_COSTCO_RE = Regex("""\([^)]*코스트코[^)]*\)""", RegexOption.IGNORE_CASE)
    private val COSTCO_WORD_RE = Regex("""코스트코|costco""", RegexOption.IGNORE_CASE)
    private val SEP_RE = Regex("""[/,+]""")
    private val MULT_1P1_RE = Regex("""\b1\s*\+\s*1\b""")
    private val MULT_X_RE = Regex("""[x×*]\s*(\d+)\s*(?:개|입|병|팩|통|박스|box|ct|포|정|캡슐)?\b""")
    private val BOX_RE = Regex("""(\d+)\s*(?:박스|box|통|세트)\b""")
    private val ML_RE = Regex("""(\d+(?:\.\d+)?)\s*ml\s*(?:[x×*]\s*(\d+))?""")
    private val LITER_RE = Regex("""(\d+(?:\.\d+)?)\s*(?:l|ℓ|리터)(?![a-z])\s*(?:[x×*]\s*(\d+))?""")
    private val KG_RE = Regex("""(\d+(?:\.\d+)?)\s*kg\s*(?:[x×*]\s*(\d+))?""")
    private val G_RE = Regex("""(\d+(?:\.\d+)?)\s*g(?![a-z])\s*(?:[x×*]\s*(\d+))?""")
    private val TOTAL_CNT_RE = Regex("""총\s*(\d+)\s*(?:정|캡슐|포|입|개|매|팩|병|캔|스틱|구|티백|ct|일분|일)""")
    private val CNT_RE = Regex("""(\d+)\s*(?:정|캡슐|포|개입|입|개|매|팩|병|캔|스틱|구|티백|ct|일분|일|t)\b\s*(?:[x×*]\s*(\d+))?""")
    private val MODEL_CODE_RE = Regex("""\b(?:[a-z]+\d+[a-z\d]*|\d+[a-z]+[a-z\d]*)\b""")
    private val UNIT_MODEL_SKIP_RE = Regex("""\d+(?:ml|g|kg|l|cm|mm|t|p|ea)""")

    fun stripHtml(text: String): String {
        return HTML_TAG_RE.replace(text, "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .trim()
    }

    fun normalizeTitle(text: String): String {
        var clean = stripHtml(text).lowercase()
        clean = PUNCT_RE.replace(clean, " ")
        for (noise in NOISE_WORDS) {
            clean = clean.replace(noise, " ")
        }
        return WS_RE.replace(clean, " ").trim()
    }

    fun buildNaverSearchQuery(name: String, brand: String = ""): String {
        var clean = stripHtml(name)
        clean = BRACKET_RE.replace(clean, " ")
        clean = PAREN_COSTCO_RE.replace(clean, " ")
        clean = COSTCO_WORD_RE.replace(clean, " ")
        clean = SEP_RE.replace(clean, " ")
        clean = WS_RE.replace(clean, " ").trim()
        if (brand.isNotBlank() && brand.lowercase() !in clean.lowercase()) {
            clean = "$brand $clean".trim()
        }
        val tokens = clean.split(" ").filter { it.isNotBlank() }
        return if (tokens.size > 7) {
            val head = tokens.take(5)
            val units = tokens.drop(5).filter { it.any(Char::isDigit) }.take(2)
            (head + units).joinToString(" ")
        } else {
            tokens.joinToString(" ")
        }
    }

    fun extractQuantitySignature(text: String): QuantitySignature {
        val lower = stripHtml(text).lowercase().replace(",", "")
        var packMult = 1
        if (MULT_1P1_RE.containsMatchIn(lower)) {
            packMult = 2
        } else {
            val mMult = MULT_X_RE.find(lower)
            val v = mMult?.groupValues?.get(1)?.toIntOrNull()
            if (v != null && v <= 20) {
                packMult = max(1, v)
            }
        }

        val boxCount = BOX_RE.find(lower)?.groupValues?.get(1)?.toIntOrNull()

        var volumeMl: Double? = null
        val mMl = ML_RE.find(lower)
        val mL = LITER_RE.find(lower)
        if (mMl != null) {
            val base = mMl.groupValues[1].toDouble()
            val mult = mMl.groupValues[2].toIntOrNull() ?: packMult
            volumeMl = ((base * mult) * 10.0).roundToInt() / 10.0
        } else if (mL != null) {
            val base = mL.groupValues[1].toDouble() * 1000.0
            val mult = mL.groupValues[2].toIntOrNull() ?: packMult
            volumeMl = ((base * mult) * 10.0).roundToInt() / 10.0
        }

        var weightG: Double? = null
        val mKg = KG_RE.find(lower)
        val mG = G_RE.find(lower)
        if (mKg != null) {
            val base = mKg.groupValues[1].toDouble() * 1000.0
            val mult = mKg.groupValues[2].toIntOrNull() ?: packMult
            weightG = ((base * mult) * 10.0).roundToInt() / 10.0
        } else if (mG != null) {
            val base = mG.groupValues[1].toDouble()
            val mult = mG.groupValues[2].toIntOrNull() ?: packMult
            weightG = ((base * mult) * 10.0).roundToInt() / 10.0
        }

        var count: Int? = null
        val mTotalCnt = TOTAL_CNT_RE.find(lower)
        if (mTotalCnt != null) {
            count = mTotalCnt.groupValues[1].toIntOrNull()
        } else {
            val mCnt = CNT_RE.find(lower)
            if (mCnt != null) {
                val baseCnt = mCnt.groupValues[1].toIntOrNull()
                if (baseCnt != null) {
                    var mult = mCnt.groupValues[2].toIntOrNull() ?: 1
                    if (mult == 1 && boxCount != null && boxCount > 1) {
                        mult = boxCount
                    }
                    count = baseCnt * mult
                }
            }
        }

        return QuantitySignature(
            volumeMl = volumeMl,
            weightG = weightG,
            count = count,
            boxCount = boxCount,
            packMult = packMult,
        )
    }

    fun compareRatio(a: Double?, b: Double?): Double? {
        if (a == null || b == null || a <= 0.0 || b <= 0.0) return null
        return max(a, b) / min(a, b)
    }

    fun tokenize(normText: String): Set<String> {
        return WS_RE.split(normText)
            .filter { it.length >= 2 || (it.length == 1 && it[0].isDigit()) }
            .toSet()
    }

    /** Ratcliff/Obershelp character similarity ratio (matches Python SequenceMatcher.ratio()). */
    fun sequenceSimilarityRatio(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0

        fun longestCommonCount(aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Int {
            if (aStart >= aEnd || bStart >= bEnd) return 0
            var bestLen = 0
            var bestA = 0
            var bestB = 0
            val m = aEnd - aStart
            val n = bEnd - bStart
            val dp = IntArray(n + 1)
            for (i in 1..m) {
                var prev = 0
                for (j in 1..n) {
                    val temp = dp[j]
                    if (a[aStart + i - 1] == b[bStart + j - 1]) {
                        dp[j] = prev + 1
                        if (dp[j] > bestLen) {
                            bestLen = dp[j]
                            bestA = aStart + i - bestLen
                            bestB = bStart + j - bestLen
                        }
                    } else {
                        dp[j] = 0
                    }
                    prev = temp
                }
            }
            if (bestLen == 0) return 0
            return bestLen +
                longestCommonCount(aStart, bestA, bStart, bestB) +
                longestCommonCount(bestA + bestLen, aEnd, bestB + bestLen, bEnd)
        }

        val matches = longestCommonCount(0, a.length, 0, b.length)
        return (2.0 * matches) / (a.length + b.length).toDouble()
    }

    fun scoreCandidate(
        costcoName: String,
        costcoBrand: String,
        costcoPrice: Int,
        item: NaverCandidate,
    ): Pair<Double, List<String>> {
        val rawTitle = stripHtml(item.title)
        val lowerTitle = rawTitle.lowercase()
        val reasons = mutableListOf<String>()

        if (item.lprice <= 0) return 0.0 to listOf("가격 정보 없음")

        for (bad in REJECT_NAVER_KEYWORDS) {
            if (bad in lowerTitle && bad !in costcoName.lowercase()) {
                return 0.0 to listOf("부적합 키워드 제외($bad)")
            }
        }

        val normC = normalizeTitle(costcoName)
        val normN = normalizeTitle(rawTitle)
        val tokC = tokenize(normC)
        val tokN = tokenize(normN)
        if (tokC.isEmpty() || tokN.isEmpty()) return 0.0 to listOf("상품명 부족")

        val overlap = tokC intersect tokN
        val recall = overlap.size.toDouble() / max(1, tokC.size)
        val jaccard = overlap.size.toDouble() / max(1, (tokC union tokN).size)
        val seqRatio = sequenceSimilarityRatio(normC, normN)

        var score = (recall * 45.0) + (jaccard * 20.0) + (seqRatio * 15.0)

        val naverBrand = item.brand.ifBlank { item.maker }.lowercase()
        val brandLower = costcoBrand.lowercase().trim()
        if (brandLower.isNotEmpty()) {
            if (brandLower in lowerTitle || (naverBrand.isNotEmpty() && brandLower in naverBrand)) {
                score += 12.0
                reasons.add("브랜드 일치")
            } else {
                score -= 8.0
            }
        }

        val modelCodes = MODEL_CODE_RE.findAll(normC)
            .map { it.value }
            .filterNot { UNIT_MODEL_SKIP_RE.matches(it) }
            .toList()
        if (modelCodes.isNotEmpty()) {
            val matchedCodes = modelCodes.filter { it in normN }
            if (matchedCodes.isNotEmpty()) {
                score += 12.0
                reasons.add("모델코드 일치(${matchedCodes.take(2).joinToString(",")})")
            } else {
                score -= 10.0
            }
        }

        val sigC = extractQuantitySignature(costcoName)
        val sigN = extractQuantitySignature(rawTitle)
        var specChecked = false
        for ((label, va, vb) in listOf(
            Triple("용량", sigC.volumeMl, sigN.volumeMl),
            Triple("중량", sigC.weightG, sigN.weightG),
            Triple("수량", sigC.count?.toDouble(), sigN.count?.toDouble()),
        )) {
            val ratio = compareRatio(va, vb)
            if (ratio != null) {
                specChecked = true
                when {
                    ratio <= 1.12 -> {
                        score += 14.0
                        reasons.add("$label 일치")
                    }
                    ratio <= 1.35 -> {
                        score += 4.0
                        reasons.add("$label 유사")
                    }
                    else -> {
                        score -= 35.0
                        reasons.add("$label 불일치(${va?.toInt()} vs ${vb?.toInt()})")
                    }
                }
            }
        }

        if (!specChecked && sigC.packMult != sigN.packMult) {
            val ratio = compareRatio(sigC.packMult.toDouble(), sigN.packMult.toDouble())
            if (ratio != null && ratio > 1.3) {
                score -= 22.0
                reasons.add("묶음수 불일치(${sigC.packMult} vs ${sigN.packMult})")
            }
        }

        if (costcoPrice > 0) {
            val priceRatio = item.lprice.toDouble() / costcoPrice.toDouble()
            if (priceRatio < 0.38) {
                score -= 40.0
                reasons.add("이상 저가(미끼/부품 의심)")
            } else if (priceRatio > 3.2) {
                score -= 28.0
                reasons.add("이상 고가(묶음/오매칭 의심)")
            }
        }

        if (item.productType == "1") score += 3.0

        val clamped = (max(0.0, min(100.0, score)) * 10.0).roundToInt() / 10.0
        return clamped to reasons
    }

    fun matchBestNaverPrices(
        costcoName: String,
        costcoBrand: String,
        costcoPrice: Int,
        candidates: List<NaverCandidate>,
        minConfidence: Double = 48.0,
    ): NaverMatchOutput {
        val scored = mutableListOf<NaverMatchItem>()
        for (item in candidates) {
            val (conf, reasons) = scoreCandidate(costcoName, costcoBrand, costcoPrice, item)
            if (conf <= 0.0 || item.lprice <= 0) continue
            scored.add(
                NaverMatchItem(
                    title = stripHtml(item.title),
                    lprice = item.lprice,
                    mallName = item.mallName.ifBlank { "네이버쇼핑" },
                    link = item.link,
                    image = item.image,
                    productId = item.productId,
                    brand = item.brand,
                    purchaseCount = item.purchaseCount,
                    reviewCount = item.reviewCount,
                    keepCount = item.keepCount,
                    confidence = conf,
                    reasons = reasons,
                )
            )
        }

        if (scored.isEmpty()) {
            return NaverMatchOutput(
                matched = false,
                naverLowestPrice = 0,
                naverMedianPrice = 0,
                matchConfidence = 0.0,
                matchedTitle = "",
                matchedMall = "",
                matchedUrl = "",
                matchedImage = "",
                topMatches = emptyList(),
                naverPurchaseCount = 0,
                naverReviewCount = 0,
                naverKeepCount = 0,
                naverSellerCount = 0,
            )
        }

        val qualified = scored.filter { it.confidence >= minConfidence }
            .ifEmpty { scored.sortedWith(compareByDescending<NaverMatchItem> { it.confidence }.thenBy { it.lprice }).take(3) }

        val maxConf = qualified.maxOf { it.confidence }
        val tightPool = qualified.filter { it.confidence >= max(minConfidence, maxConf - 18.0) }
            .ifEmpty { qualified }
            .sortedWith(compareBy<NaverMatchItem> { it.lprice }.thenByDescending { it.confidence })

        val best = tightPool.first()
        val sortedPrices = tightPool.map { it.lprice }.sorted()
        val medianPrice = if (sortedPrices.size % 2 == 1) {
            sortedPrices[sortedPrices.size / 2]
        } else {
            (sortedPrices[sortedPrices.size / 2 - 1] + sortedPrices[sortedPrices.size / 2]) / 2
        }

        return NaverMatchOutput(
            matched = true,
            naverLowestPrice = best.lprice,
            naverMedianPrice = medianPrice,
            matchConfidence = best.confidence,
            matchedTitle = best.title,
            matchedMall = best.mallName,
            matchedUrl = best.link,
            matchedImage = best.image,
            topMatches = tightPool.take(3),
            naverPurchaseCount = tightPool.sumOf { it.purchaseCount },
            naverReviewCount = tightPool.sumOf { it.reviewCount },
            naverKeepCount = tightPool.sumOf { it.keepCount },
            naverSellerCount = tightPool.size,
        )
    }
}
