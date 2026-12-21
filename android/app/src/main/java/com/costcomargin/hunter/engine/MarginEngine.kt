package com.costcomargin.hunter.engine

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * C2C (당근 최저/하위25% 실거래가 중심) 마진 계산 및 판매글 생성 엔진 (backend/margin.py 1:1 이식).
 */
object MarginEngine {

    fun roundToMarketPrice(price: Double): Int {
        if (price <= 0.0) return 0
        return if (price >= 50000.0) {
            ((price / 500.0).roundToInt() * 500)
        } else {
            ((price / 100.0).roundToInt() * 100)
        }
    }

    fun calculateMargin(
        costcoOnlinePrice: Int,
        naverLowestPrice: Int,
        costcoOfflinePrice: Int? = null,
        matchConfidence: Double = 80.0,
        daangnMedianPrice: Int = 0,
        daangnMinPrice: Int = 0,
        daangnListingCount: Int = 0,
        settings: AppSettings = AppSettings(),
        resalePriceRatioOverride: Double? = null,
        shippingCostOverride: Int? = null,
        platformFeeRateOverride: Double? = null,
        pricingBasisOverride: String? = null,
    ): MarginResult {
        val effectiveCostcoPrice: Int
        val priceBasis: String
        if (costcoOfflinePrice != null && costcoOfflinePrice > 0) {
            effectiveCostcoPrice = costcoOfflinePrice
            priceBasis = "offline_verified"
        } else {
            effectiveCostcoPrice = max(0, costcoOnlinePrice)
            priceBasis = "online"
        }

        val resaleRatio = resalePriceRatioOverride ?: settings.resalePriceRatio
        val shippingCost = shippingCostOverride ?: settings.shippingCost
        val feeRate = platformFeeRateOverride ?: settings.platformFeeRate
        val pricingBasis = (pricingBasisOverride ?: settings.pricingBasis).ifBlank { "daangn_real" }
        val hasDaangn = daangnMedianPrice > 0 && daangnListingCount > 0

        if (effectiveCostcoPrice <= 0 || (naverLowestPrice <= 0 && !hasDaangn)) {
            return MarginResult(
                effectiveCostcoPrice = effectiveCostcoPrice,
                priceBasis = priceBasis,
                salePriceSource = "none",
                naverLowestPrice = naverLowestPrice,
                daangnMedianPrice = max(0, daangnMedianPrice),
                daangnMinPrice = max(0, daangnMinPrice),
                resalePriceRatio = resaleRatio,
                expectedSalePrice = 0,
                shippingCost = shippingCost,
                platformFee = 0,
                grossSpread = 0,
                grossMarginRate = 0.0,
                netProfit = 0,
                netMarginRate = 0.0,
                buyerSavings = 0,
                grade = "C",
                gradeLabel = "비교불가",
                dealScore = 0.0,
            )
        }

        var expectedSalePrice: Int
        val salePriceSource: String
        if (pricingBasis == "daangn_real" && hasDaangn) {
            val dMin = if (daangnMinPrice > 0) daangnMinPrice else daangnMedianPrice
            val dMed = if (daangnMedianPrice > 0) daangnMedianPrice else dMin
            var targetRaw = when {
                dMin <= effectiveCostcoPrice -> dMin
                daangnListingCount >= 4 && dMed > dMin -> (dMin * 0.75 + dMed * 0.25).roundToInt()
                else -> dMin
            }
            if (naverLowestPrice > 0) {
                targetRaw = min(targetRaw, naverLowestPrice)
            }
            expectedSalePrice = roundToMarketPrice(targetRaw.toDouble())
            if (dMin <= effectiveCostcoPrice) {
                expectedSalePrice = min(expectedSalePrice, dMin)
            }
            salePriceSource = "daangn_real"
        } else {
            expectedSalePrice = roundToMarketPrice(naverLowestPrice * resaleRatio)
            salePriceSource = "naver_ratio"
        }

        val platformFee = (expectedSalePrice * feeRate).roundToInt()
        val refMarket = if (naverLowestPrice > 0) naverLowestPrice else max(0, daangnMedianPrice)
        val grossSpread = refMarket - effectiveCostcoPrice
        val grossMarginRate = ((grossSpread.toDouble() / effectiveCostcoPrice) * 100.0 * 10.0).roundToInt() / 10.0
        val netProfit = expectedSalePrice - effectiveCostcoPrice - shippingCost - platformFee
        val netMarginRate = ((netProfit.toDouble() / effectiveCostcoPrice) * 100.0 * 10.0).roundToInt() / 10.0
        val buyerSavings = if (naverLowestPrice > 0) max(0, naverLowestPrice - expectedSalePrice) else 0
        val effConf = if (salePriceSource == "daangn_real") max(matchConfidence, 80.0) else matchConfidence

        val (grade, gradeLabel) = when {
            netProfit >= 15000 && netMarginRate >= 18.0 && effConf >= 65.0 -> "S" to "초고마진 꿀매"
            netProfit >= 8000 && netMarginRate >= 12.0 && effConf >= 55.0 -> "A" to "추천 마진"
            netProfit >= 4000 && netMarginRate >= 7.0 -> "B" to "관심 후보"
            else -> "C" to "마진 낮음"
        }

        val profitComp = min(45.0, max(0.0, (netProfit / 30000.0) * 45.0))
        val rateComp = min(35.0, max(0.0, (netMarginRate / 35.0) * 35.0))
        val confComp = min(20.0, max(0.0, (effConf / 100.0) * 20.0))
        val dealScore = ((profitComp + rateComp + confComp) * 10.0).roundToInt() / 10.0

        return MarginResult(
            effectiveCostcoPrice = effectiveCostcoPrice,
            priceBasis = priceBasis,
            salePriceSource = salePriceSource,
            naverLowestPrice = naverLowestPrice,
            daangnMedianPrice = max(0, daangnMedianPrice),
            daangnMinPrice = max(0, daangnMinPrice),
            resalePriceRatio = resaleRatio,
            expectedSalePrice = expectedSalePrice,
            shippingCost = shippingCost,
            platformFee = platformFee,
            grossSpread = grossSpread,
            grossMarginRate = grossMarginRate,
            netProfit = netProfit,
            netMarginRate = netMarginRate,
            buyerSavings = buyerSavings,
            grade = grade,
            gradeLabel = gradeLabel,
            dealScore = dealScore,
        )
    }

    fun generateKarrotPost(
        productName: String,
        expectedSalePrice: Int,
        naverLowestPrice: Int,
        location: String = "직거래 희망 (장소 협의 가능)",
        tradeMode: String = "direct",
    ): KarrotPost {
        val savings = max(0, naverLowestPrice - expectedSalePrice)
        val title = "[새상품] $productName (미개봉)"
        val priceLine = if (expectedSalePrice > 0) {
            "• 판매가: ${"%,d".format(expectedSalePrice)}원"
        } else {
            "• 판매가: 협의"
        }
        val compareLine = if (naverLowestPrice > expectedSalePrice && savings >= 1000) {
            "• 네이버 최저가(${"%,d".format(naverLowestPrice)}원)보다 ${"%,d".format(savings)}원 저렴하게 내놓습니다!\n"
        } else {
            ""
        }
        val deliveryLine = if (tradeMode == "direct") {
            "• 거래방식: $location\n• 비대면 문고리 거래도 가능합니다."
        } else {
            "• 거래방식: $location / 택배 발송 가능 (안전하게 포장해 보내드립니다)"
        }
        val body = buildString {
            append("코스트코에서 구매한 정품 미개봉 새상품입니다.\n")
            append("필요하신 분 저렴하게 가져가세요!\n\n")
            append(priceLine).append("\n")
            append(compareLine)
            append("• 상태: 완전 미개봉 새제품 (보관 상태 깨끗함)\n")
            append(deliveryLine).append("\n\n")
            append("편하게 채팅 주세요 :)")
        }
        return KarrotPost(title = title, body = body, fullText = "$title\n\n$body")
    }
}
