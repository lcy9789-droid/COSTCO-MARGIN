package com.costcomargin.hunter.engine

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 네이버 거래량(구매·리뷰·찜) 및 당근 거래량(전체·최근14일·새상품) 0~100 수치화 엔진 (backend/demand.py 1:1 이식).
 */
object DemandEngine {

    fun computeNaverDemandScore(
        purchaseCount: Int = 0,
        reviewCount: Int = 0,
        keepCount: Int = 0,
        sellerCount: Int = 0,
    ): Int {
        val p = max(0, purchaseCount)
        val r = max(0, reviewCount)
        val k = max(0, keepCount)
        val s = max(0, sellerCount)
        if (p == 0 && r == 0 && k == 0) {
            return if (s > 0) min(20, s * 4) else 0
        }
        val weighted = (p * 2.2) + (r * 1.0) + (k * 0.5) + (s * 12.0)
        val score = log10(1.0 + weighted) * 23.0
        return max(1.0, min(100.0, score)).roundToInt()
    }

    fun computeDaangnDemandScore(
        totalListings: Int = 0,
        recent14dCount: Int = 0,
        newListingCount: Int = 0,
    ): Int {
        val tot = max(0, totalListings)
        val rec14 = max(0, recent14dCount)
        val newCnt = max(0, newListingCount)
        if (tot == 0 && rec14 == 0 && newCnt == 0) return 0

        if (newCnt == 0) {
            val recentPart = min(20.0, (rec14 / 12.0) * 20.0)
            val totalPart = min(15.0, (tot / 25.0) * 15.0)
            return max(5.0, min(35.0, recentPart + totalPart)).roundToInt()
        }

        val recentPart = min(40.0, (rec14 / 10.0) * 40.0)
        val totalPart = min(25.0, (tot / 20.0) * 25.0)
        val newPart = min(35.0, (newCnt / 5.0) * 35.0)
        return max(20.0, min(100.0, recentPart + totalPart + newPart)).roundToInt()
    }

    fun computeLiquidityMetrics(
        naverPurchaseCount: Int = 0,
        naverReviewCount: Int = 0,
        naverKeepCount: Int = 0,
        naverSellerCount: Int = 0,
        daangnTotalListings: Int = 0,
        daangnRecent14dCount: Int = 0,
        daangnNewListingCount: Int = 0,
    ): LiquidityMetrics {
        val naverScore = computeNaverDemandScore(
            purchaseCount = naverPurchaseCount,
            reviewCount = naverReviewCount,
            keepCount = naverKeepCount,
            sellerCount = naverSellerCount,
        )
        val daangnScore = computeDaangnDemandScore(
            totalListings = daangnTotalListings,
            recent14dCount = daangnRecent14dCount,
            newListingCount = daangnNewListingCount,
        )

        val liquidity = when {
            naverScore > 0 && daangnScore > 0 -> (naverScore * 0.55 + daangnScore * 0.45).roundToInt()
            naverScore > 0 -> (naverScore * 0.70).roundToInt()
            daangnScore > 0 -> (daangnScore * 0.70).roundToInt()
            else -> 0
        }

        val label = when {
            liquidity >= 80 -> "⚡ 초고속 회전"
            liquidity >= 60 -> "🔥 빠른 회전"
            liquidity >= 35 -> "👍 보통 회전"
            liquidity > 0 -> "🐢 느린 회전"
            else -> "거래량 미집계"
        }

        return LiquidityMetrics(
            naverPurchaseCount = max(0, naverPurchaseCount),
            naverReviewCount = max(0, naverReviewCount),
            naverKeepCount = max(0, naverKeepCount),
            naverDemandScore = naverScore,
            daangnTotalListings = max(0, daangnTotalListings),
            daangnRecent14dCount = max(0, daangnRecent14dCount),
            daangnDemandScore = daangnScore,
            liquidityScore = liquidity,
            liquidityLabel = label,
        )
    }
}
