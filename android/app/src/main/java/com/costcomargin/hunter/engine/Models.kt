package com.costcomargin.hunter.engine

import org.json.JSONArray
import org.json.JSONObject

data class PhysicalSpecs(
    val weightKg: Double? = null,
    val liquidLiters: Double? = null,
    val dimensionSumCm: Double? = null,
    val screenInches: Double? = null,
    val rollCount: Int? = null,
)

data class FilterDecision(
    val allowed: Boolean,
    val status: String, // "allowed" | "excluded"
    val categoryCode: String, // "OK" | "PERISHABLE" | "BULKY" | "CUSTOM"
    val reason: String,
    val specs: PhysicalSpecs,
)

data class ComplianceCheck(
    val level: String, // "NONE" | "CAUTION" | "PROHIBITED"
    val badge: String,
    val law: String,
    val message: String,
)

data class NaverMatchItem(
    val title: String,
    val lprice: Int,
    val mallName: String,
    val link: String,
    val image: String = "",
    val productId: String = "",
    val brand: String = "",
    val purchaseCount: Int = 0,
    val reviewCount: Int = 0,
    val keepCount: Int = 0,
    val confidence: Double = 0.0,
    val reasons: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("lprice", lprice)
        put("mall_name", mallName)
        put("link", link)
        put("image", image)
        put("product_id", productId)
        put("brand", brand)
        put("purchase_count", purchaseCount)
        put("review_count", reviewCount)
        put("keep_count", keepCount)
        put("confidence", confidence)
        put("reasons", JSONArray(reasons))
    }

    companion object {
        fun fromJson(obj: JSONObject): NaverMatchItem {
            val rArr = obj.optJSONArray("reasons")
            val rList = buildList {
                if (rArr != null) {
                    for (i in 0 until rArr.length()) {
                        add(rArr.optString(i, ""))
                    }
                }
            }
            return NaverMatchItem(
                title = obj.optString("title", ""),
                lprice = obj.optInt("lprice", 0),
                mallName = obj.optString("mall_name", obj.optString("mallName", "네이버쇼핑")),
                link = obj.optString("link", ""),
                image = obj.optString("image", ""),
                productId = obj.optString("product_id", obj.optString("productId", "")),
                brand = obj.optString("brand", ""),
                purchaseCount = obj.optInt("purchase_count", 0),
                reviewCount = obj.optInt("review_count", 0),
                keepCount = obj.optInt("keep_count", 0),
                confidence = obj.optDouble("confidence", 0.0),
                reasons = rList,
            )
        }
    }
}

data class DaangnListingItem(
    val title: String,
    val price: Int,
    val region: String = "",
    val status: String = "Ongoing",
    val createdAt: String = "",
    val url: String = "",
    val isUnopened: Boolean = true,
    val confidence: Double = 0.0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("price", price)
        put("region", region)
        put("status", status)
        put("created_at", createdAt)
        put("url", url)
        put("is_unopened", isUnopened)
        put("confidence", confidence)
    }

    companion object {
        fun fromJson(obj: JSONObject): DaangnListingItem = DaangnListingItem(
            title = obj.optString("title", ""),
            price = obj.optInt("price", 0),
            region = obj.optString("region", ""),
            status = obj.optString("status", "Ongoing"),
            createdAt = obj.optString("created_at", ""),
            url = obj.optString("url", ""),
            isUnopened = obj.optBoolean("is_unopened", true),
            confidence = obj.optDouble("confidence", 0.0),
        )
    }
}

data class LiquidityMetrics(
    val naverPurchaseCount: Int = 0,
    val naverReviewCount: Int = 0,
    val naverKeepCount: Int = 0,
    val naverDemandScore: Int = 0,
    val daangnTotalListings: Int = 0,
    val daangnRecent14dCount: Int = 0,
    val daangnDemandScore: Int = 0,
    val liquidityScore: Int = 0,
    val liquidityLabel: String = "거래량 미집계",
)

data class MarginResult(
    val effectiveCostcoPrice: Int,
    val priceBasis: String,
    val salePriceSource: String,
    val naverLowestPrice: Int,
    val daangnMedianPrice: Int,
    val daangnMinPrice: Int,
    val resalePriceRatio: Double,
    val expectedSalePrice: Int,
    val shippingCost: Int,
    val platformFee: Int,
    val grossSpread: Int,
    val grossMarginRate: Double,
    val netProfit: Int,
    val netMarginRate: Double,
    val buyerSavings: Int,
    val grade: String,
    val gradeLabel: String,
    val dealScore: Double,
)

data class KarrotPost(
    val title: String,
    val body: String,
    val fullText: String,
)

data class AppSettings(
    val tradeMode: String = "direct", // "direct" | "parcel"
    val pricingBasis: String = "daangn_real", // "daangn_real" | "naver_ratio"
    val sizeFilterMode: String = "direct", // "direct" | "parcel"
    val resalePriceRatio: Double = 0.90,
    val shippingCost: Int = 0,
    val platformFeeRate: Double = 0.0,
    val maxWeightKgDirect: Double = 8.0,
    val maxWeightKgParcel: Double = 5.0,
    val maxDimensionSumCmDirect: Double = 120.0,
    val maxDimensionSumCmParcel: Double = 100.0,
    val maxLiquidLitersDirect: Double = 4.5,
    val maxLiquidLitersParcel: Double = 3.0,
    val excludeOverseaNaver: Boolean = true,
    val enableDaangnFetch: Boolean = true,
    val onlyVerifiedStore: Boolean = true,
    val onlyDaangnVerified: Boolean = true,
    val hideProhibitedLegal: Boolean = false,
    val excludeHealthSupplements: Boolean = false,
    val minLiquidityScore: Int = 40,
    val customExcludeKeywords: String = "",
    val karrotLocation: String = "직거래 희망 (장소 협의 가능)",
    val autoUpdateEnabled: Boolean = true,
    val autoUpdateIntervalMin: Int = 60,
    val costcoFetchCount: Int = 260,
    val naverClientId: String = "",
    val naverClientSecret: String = "",
    val naverFetchMode: String = "web_direct",
    val serverUrl: String = "",
)

data class RawCostcoItem(
    val costcoCode: String,
    val name: String,
    val brand: String = "",
    val category: String = "기타",
    val subcategory: String = "",
    val storageType: String = "ambient",
    val sourceType: String = "costco_online_live",
    val costcoPrice: Int,
    val costcoRegularPrice: Int = costcoPrice,
    val costcoDiscount: Int = 0,
    val costcoOfflinePrice: Int? = null,
    val offlinePriceSource: String = "",
    val offlinePriceDate: String = "",
    val offlinePriceTagUrl: String = "",
    val offlineSourceUrl: String = "",
    val costcoUrl: String = "",
    val imageUrl: String = "",
    val weightKg: Double? = null,
    val dimensionSumCm: Double? = null,
    val description: String = "",
    val isOnSale: Boolean = false,
    val isTire: Boolean = false,
)

data class Product(
    val id: Long = 0L,
    val costcoCode: String = "",
    val name: String,
    val brand: String = "",
    val category: String = "기타",
    val subcategory: String = "",
    val storageType: String = "ambient",
    val sourceType: String = "sample",
    val costcoPrice: Int,
    val costcoRegularPrice: Int = 0,
    val costcoDiscount: Int = 0,
    val costcoOfflinePrice: Int? = null,
    val offlinePriceSource: String = "",
    val offlinePriceDate: String = "",
    val offlinePriceTagUrl: String = "",
    val offlineSourceUrl: String = "",
    val costcoUrl: String = "",
    val imageUrl: String = "",
    val weightKg: Double? = null,
    val dimensionSumCm: Double? = null,
    val description: String = "",
    val isOnSale: Boolean = false,
    val filterStatus: String = "allowed",
    val filterCategory: String = "OK",
    val excludeReason: String = "",
    val manualOverride: String? = null,
    val naverLowestPrice: Int = 0,
    val naverMedianPrice: Int = 0,
    val naverMatchConfidence: Double = 0.0,
    val naverMatchedTitle: String = "",
    val naverMatchedMall: String = "",
    val naverMatchedUrl: String = "",
    val naverMatchedImage: String = "",
    val naverTopMatches: List<NaverMatchItem> = emptyList(),
    val naverSource: String = "none",
    val daangnListingCount: Int = 0,
    val daangnExcludedUsedCount: Int = 0,
    val daangnMinPrice: Int = 0,
    val daangnMedianPrice: Int = 0,
    val daangnAvgPrice: Int = 0,
    val daangnTopListings: List<DaangnListingItem> = emptyList(),
    val daangnSearchUrl: String = "",
    val salePriceSource: String = "none",
    val legalWarningLevel: String = "NONE",
    val legalWarningBadge: String = "",
    val legalWarningLaw: String = "",
    val legalWarningMessage: String = "",
    val naverPurchaseCount: Int = 0,
    val naverReviewCount: Int = 0,
    val naverKeepCount: Int = 0,
    val naverDemandScore: Int = 0,
    val daangnTotalListings: Int = 0,
    val daangnRecent14dCount: Int = 0,
    val daangnDemandScore: Int = 0,
    val liquidityScore: Int = 0,
    val liquidityLabel: String = "거래량 미집계",
    val expectedSalePrice: Int = 0,
    val netProfit: Int = 0,
    val netMarginRate: Double = 0.0,
    val grossSpread: Int = 0,
    val grade: String = "C",
    val dealScore: Double = 0.0,
    val isWatched: Boolean = false,
    val userNote: String = "",
    val lastSyncedAt: String = "",
    val createdAt: String = "",
    val updatedAt: String = "",
) {
    val effectiveCostcoPrice: Int
        get() = if (costcoOfflinePrice != null && costcoOfflinePrice > 0) costcoOfflinePrice else costcoPrice

    val hasVerifiedStorePrice: Boolean
        get() = costcoOfflinePrice != null && costcoOfflinePrice > 0
}

data class LedgerEntry(
    val id: Long = 0L,
    val productId: Long? = null,
    val productName: String,
    val buyPrice: Int,
    val targetSellPrice: Int = 0,
    val actualSellPrice: Int? = null,
    val shippingCost: Int = 0,
    val feeCost: Int = 0,
    val quantity: Int = 1,
    val status: String = "stocked", // "stocked" | "sold"
    val channel: String = "당근 직거래",
    val memo: String = "",
    val boughtAt: String = "",
    val soldAt: String? = null,
    val profit: Int = 0,
)

data class LedgerSummary(
    val stockedCount: Int = 0,
    val soldCount: Int = 0,
    val inventoryInvested: Int = 0,
    val realizedProfit: Int = 0,
    val expectedInventoryProfit: Int = 0,
)

data class SyncLogEntry(
    val id: Long = 0L,
    val source: String,
    val status: String,
    val totalFetched: Int,
    val allowedCount: Int,
    val excludedCount: Int,
    val matchedCount: Int,
    val message: String,
    val startedAt: String,
    val finishedAt: String,
)

data class CategoryCount(
    val name: String,
    val count: Int,
)

data class SummaryStats(
    val totalProducts: Int = 0,
    val allowedCount: Int = 0,
    val profitableCount: Int = 0,
    val excludedCount: Int = 0,
    val excludedPerishable: Int = 0,
    val excludedBulky: Int = 0,
    val excludedOther: Int = 0,
    val sGradeCount: Int = 0,
    val aGradeCount: Int = 0,
    val watchedCount: Int = 0,
    val topProfit: Int = 0,
    val categories: List<CategoryCount> = emptyList(),
    val lastSync: SyncLogEntry? = null,
)

data class SyncProgress(
    val running: Boolean = false,
    val stage: String = "idle",
    val current: Int = 0,
    val total: Int = 0,
    val allowedSoFar: Int = 0,
    val excludedSoFar: Int = 0,
    val matchedSoFar: Int = 0,
    val currentItemName: String = "",
    val message: String = "",
)

data class QuickCheckResult(
    val name: String,
    val brand: String,
    val category: String,
    val filter: FilterDecision,
    val legal: ComplianceCheck,
    val naverLowestPrice: Int,
    val naverMedianPrice: Int,
    val naverConfidence: Double,
    val naverSearchUrl: String,
    val naverTopMatches: List<NaverMatchItem>,
    val daangnListingCount: Int,
    val daangnExcludedUsedCount: Int,
    val daangnMinPrice: Int,
    val daangnMedianPrice: Int,
    val daangnTopListings: List<DaangnListingItem>,
    val daangnSearchUrl: String,
    val liquidity: LiquidityMetrics,
    val margin: MarginResult,
    val savedProductId: Long? = null,
)

data class BulkImportItemResult(
    val id: Long,
    val name: String,
    val filterStatus: String,
    val excludeReason: String,
    val netProfit: Int,
    val grade: String,
)
