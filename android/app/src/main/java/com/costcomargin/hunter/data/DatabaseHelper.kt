package com.costcomargin.hunter.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.costcomargin.hunter.engine.AppSettings
import com.costcomargin.hunter.engine.CategoryCount
import com.costcomargin.hunter.engine.DaangnListingItem
import com.costcomargin.hunter.engine.LedgerEntry
import com.costcomargin.hunter.engine.LedgerSummary
import com.costcomargin.hunter.engine.NaverMatchItem
import com.costcomargin.hunter.engine.Product
import com.costcomargin.hunter.engine.SummaryStats
import com.costcomargin.hunter.engine.SyncLogEntry
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

fun utcNowIso(): String =
    ZonedDateTime.now().truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

/**
 * 로컬 Android SQLite 영구 저장소 (backend/db.py 1:1 이식).
 */
class DatabaseHelper(context: Context) : SQLiteOpenHelper(context, "costco_margin_v1.db", null, 1) {

    private val dbLock = Any()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS products (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                costco_code TEXT UNIQUE,
                name TEXT NOT NULL,
                brand TEXT DEFAULT '',
                category TEXT DEFAULT '기타',
                subcategory TEXT DEFAULT '',
                storage_type TEXT DEFAULT 'ambient',
                source_type TEXT DEFAULT 'sample',
                costco_price INTEGER NOT NULL,
                costco_regular_price INTEGER DEFAULT 0,
                costco_discount INTEGER DEFAULT 0,
                costco_offline_price INTEGER,
                offline_price_source TEXT DEFAULT '',
                offline_price_date TEXT DEFAULT '',
                offline_price_tag_url TEXT DEFAULT '',
                offline_source_url TEXT DEFAULT '',
                costco_url TEXT DEFAULT '',
                image_url TEXT DEFAULT '',
                weight_kg REAL,
                dimension_sum_cm REAL,
                description TEXT DEFAULT '',
                is_on_sale INTEGER DEFAULT 0,
                filter_status TEXT DEFAULT 'allowed',
                filter_category TEXT DEFAULT 'OK',
                exclude_reason TEXT DEFAULT '',
                manual_override TEXT,
                naver_lowest_price INTEGER DEFAULT 0,
                naver_median_price INTEGER DEFAULT 0,
                naver_match_confidence REAL DEFAULT 0.0,
                naver_matched_title TEXT DEFAULT '',
                naver_matched_mall TEXT DEFAULT '',
                naver_matched_url TEXT DEFAULT '',
                naver_matched_image TEXT DEFAULT '',
                naver_top_matches_json TEXT DEFAULT '[]',
                naver_source TEXT DEFAULT 'none',
                daangn_listing_count INTEGER DEFAULT 0,
                daangn_excluded_used_count INTEGER DEFAULT 0,
                daangn_min_price INTEGER DEFAULT 0,
                daangn_median_price INTEGER DEFAULT 0,
                daangn_avg_price INTEGER DEFAULT 0,
                daangn_top_listings_json TEXT DEFAULT '[]',
                daangn_search_url TEXT DEFAULT '',
                sale_price_source TEXT DEFAULT 'none',
                legal_warning_level TEXT DEFAULT 'NONE',
                legal_warning_badge TEXT DEFAULT '',
                legal_warning_law TEXT DEFAULT '',
                legal_warning_message TEXT DEFAULT '',
                naver_purchase_count INTEGER DEFAULT 0,
                naver_review_count INTEGER DEFAULT 0,
                naver_keep_count INTEGER DEFAULT 0,
                naver_demand_score INTEGER DEFAULT 0,
                daangn_total_listings INTEGER DEFAULT 0,
                daangn_recent_14d_count INTEGER DEFAULT 0,
                daangn_demand_score INTEGER DEFAULT 0,
                liquidity_score INTEGER DEFAULT 0,
                liquidity_label TEXT DEFAULT '',
                expected_sale_price INTEGER DEFAULT 0,
                net_profit INTEGER DEFAULT 0,
                net_margin_rate REAL DEFAULT 0.0,
                gross_spread INTEGER DEFAULT 0,
                grade TEXT DEFAULT 'C',
                deal_score REAL DEFAULT 0.0,
                is_watched INTEGER DEFAULT 0,
                user_note TEXT DEFAULT '',
                last_synced_at TEXT,
                created_at TEXT,
                updated_at TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS trade_ledger (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                product_id INTEGER,
                product_name TEXT NOT NULL,
                buy_price INTEGER NOT NULL,
                target_sell_price INTEGER DEFAULT 0,
                actual_sell_price INTEGER,
                shipping_cost INTEGER DEFAULT 0,
                fee_cost INTEGER DEFAULT 0,
                quantity INTEGER DEFAULT 1,
                status TEXT DEFAULT 'stocked',
                channel TEXT DEFAULT '당근 직거래',
                memo TEXT DEFAULT '',
                bought_at TEXT,
                sold_at TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sync_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source TEXT,
                status TEXT,
                total_fetched INTEGER DEFAULT 0,
                allowed_count INTEGER DEFAULT 0,
                excluded_count INTEGER DEFAULT 0,
                matched_count INTEGER DEFAULT 0,
                message TEXT,
                started_at TEXT,
                finished_at TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL,
                updated_at TEXT
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 initial schema
    }

    fun getSettings(): AppSettings = synchronized(dbLock) {
        val def = AppSettings()
        val map = mutableMapOf<String, String>()
        readableDatabase.rawQuery("SELECT key, value FROM settings", null).use { c ->
            while (c.moveToNext()) {
                map[c.getString(0)] = c.getString(1)
            }
        }
        fun str(k: String, fb: String): String = map[k]?.let { JSONObject("{\"v\":$it}").optString("v", fb) } ?: fb
        fun bool(k: String, fb: Boolean): Boolean = map[k]?.toBooleanStrictOrNull() ?: fb
        fun dbl(k: String, fb: Double): Double = map[k]?.toDoubleOrNull() ?: fb
        fun intVal(k: String, fb: Int): Int = map[k]?.toDoubleOrNull()?.toInt() ?: fb

        return AppSettings(
            tradeMode = str("trade_mode", def.tradeMode),
            pricingBasis = str("pricing_basis", def.pricingBasis),
            sizeFilterMode = str("size_filter_mode", def.sizeFilterMode),
            resalePriceRatio = dbl("resale_price_ratio", def.resalePriceRatio),
            shippingCost = intVal("shipping_cost", def.shippingCost),
            platformFeeRate = dbl("platform_fee_rate", def.platformFeeRate),
            maxWeightKgDirect = dbl("max_weight_kg_direct", def.maxWeightKgDirect),
            maxWeightKgParcel = dbl("max_weight_kg_parcel", def.maxWeightKgParcel),
            maxDimensionSumCmDirect = dbl("max_dimension_sum_cm_direct", def.maxDimensionSumCmDirect),
            maxDimensionSumCmParcel = dbl("max_dimension_sum_cm_parcel", def.maxDimensionSumCmParcel),
            maxLiquidLitersDirect = dbl("max_liquid_liters_direct", def.maxLiquidLitersDirect),
            maxLiquidLitersParcel = dbl("max_liquid_liters_parcel", def.maxLiquidLitersParcel),
            excludeOverseaNaver = bool("exclude_oversea_naver", def.excludeOverseaNaver),
            enableDaangnFetch = bool("enable_daangn_fetch", def.enableDaangnFetch),
            onlyVerifiedStore = bool("only_verified_store", def.onlyVerifiedStore),
            onlyDaangnVerified = bool("only_daangn_verified", def.onlyDaangnVerified),
            hideProhibitedLegal = bool("hide_prohibited_legal", def.hideProhibitedLegal),
            excludeHealthSupplements = bool("exclude_health_supplements", def.excludeHealthSupplements),
            minLiquidityScore = intVal("min_liquidity_score", def.minLiquidityScore),
            customExcludeKeywords = str("custom_exclude_keywords", def.customExcludeKeywords),
            karrotLocation = str("karrot_location", def.karrotLocation),
            autoUpdateEnabled = bool("auto_update_enabled", def.autoUpdateEnabled),
            autoUpdateIntervalMin = intVal("auto_update_interval_min", def.autoUpdateIntervalMin),
            costcoFetchCount = intVal("costco_fetch_count", def.costcoFetchCount),
            serverUrl = str("server_url", def.serverUrl),
        )
    }

    fun saveSettings(s: AppSettings): AppSettings = synchronized(dbLock) {
        val now = utcNowIso()
        val entries = mapOf(
            "trade_mode" to JSONObject.quote(s.tradeMode),
            "pricing_basis" to JSONObject.quote(s.pricingBasis),
            "size_filter_mode" to JSONObject.quote(s.sizeFilterMode),
            "resale_price_ratio" to s.resalePriceRatio.toString(),
            "shipping_cost" to s.shippingCost.toString(),
            "platform_fee_rate" to s.platformFeeRate.toString(),
            "max_weight_kg_direct" to s.maxWeightKgDirect.toString(),
            "max_weight_kg_parcel" to s.maxWeightKgParcel.toString(),
            "max_dimension_sum_cm_direct" to s.maxDimensionSumCmDirect.toString(),
            "max_dimension_sum_cm_parcel" to s.maxDimensionSumCmParcel.toString(),
            "max_liquid_liters_direct" to s.maxLiquidLitersDirect.toString(),
            "max_liquid_liters_parcel" to s.maxLiquidLitersParcel.toString(),
            "exclude_oversea_naver" to s.excludeOverseaNaver.toString(),
            "enable_daangn_fetch" to s.enableDaangnFetch.toString(),
            "only_verified_store" to s.onlyVerifiedStore.toString(),
            "only_daangn_verified" to s.onlyDaangnVerified.toString(),
            "hide_prohibited_legal" to s.hideProhibitedLegal.toString(),
            "exclude_health_supplements" to s.excludeHealthSupplements.toString(),
            "min_liquidity_score" to s.minLiquidityScore.toString(),
            "custom_exclude_keywords" to JSONObject.quote(s.customExcludeKeywords),
            "karrot_location" to JSONObject.quote(s.karrotLocation),
            "auto_update_enabled" to s.autoUpdateEnabled.toString(),
            "auto_update_interval_min" to s.autoUpdateIntervalMin.toString(),
            "costco_fetch_count" to s.costcoFetchCount.toString(),
            "server_url" to JSONObject.quote(s.serverUrl),
        )
        writableDatabase.beginTransaction()
        try {
            for ((k, v) in entries) {
                writableDatabase.execSQL(
                    "INSERT INTO settings (key, value, updated_at) VALUES (?, ?, ?) " +
                        "ON CONFLICT(key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at",
                    arrayOf(k, v, now),
                )
            }
            writableDatabase.setTransactionSuccessful()
        } finally {
            writableDatabase.endTransaction()
        }
        return getSettings()
    }

    fun countProducts(): Int = synchronized(dbLock) {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM products", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun countDaangnVerified(): Int = synchronized(dbLock) {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM products WHERE filter_status='allowed' AND COALESCE(daangn_listing_count, 0) > 0 AND COALESCE(daangn_min_price, 0) > 0",
            null,
        ).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun upsertProduct(p: Product): Long = synchronized(dbLock) {
        val now = utcNowIso()
        val topNaverJson = JSONArray(p.naverTopMatches.map { it.toJson() }).toString()
        val topDaangnJson = JSONArray(p.daangnTopListings.map { it.toJson() }).toString()

        var existingId: Long? = null
        var existingOfflinePrice: Int? = null
        var existingOfflineSrc = ""
        var existingManualOverride: String? = null
        var existingWatched = if (p.isWatched) 1 else 0
        var existingNote = p.userNote

        if (p.costcoCode.isNotBlank()) {
            readableDatabase.rawQuery(
                "SELECT id, costco_offline_price, offline_price_source, is_watched, user_note, manual_override FROM products WHERE costco_code = ?",
                arrayOf(p.costcoCode),
            ).use { c ->
                if (c.moveToFirst()) {
                    existingId = c.getLong(0)
                    existingOfflinePrice = if (c.isNull(1)) null else c.getInt(1)
                    existingOfflineSrc = c.getString(2) ?: ""
                    existingWatched = c.getInt(3)
                    existingNote = c.getString(4) ?: ""
                    existingManualOverride = if (c.isNull(5)) null else c.getString(5)
                }
            }
        }

        val finalOfflinePrice: Int?
        val finalOfflineSrc: String
        if (existingId != null) {
            if (existingOfflineSrc == "manual" && p.offlinePriceSource != "manual") {
                finalOfflinePrice = existingOfflinePrice
                finalOfflineSrc = "manual"
            } else if (p.costcoOfflinePrice != null && p.costcoOfflinePrice > 0) {
                finalOfflinePrice = p.costcoOfflinePrice
                finalOfflineSrc = p.offlinePriceSource.ifBlank { existingOfflineSrc.ifBlank { "weeklycoco_store" } }
            } else {
                finalOfflinePrice = existingOfflinePrice
                finalOfflineSrc = existingOfflineSrc
            }
        } else {
            finalOfflinePrice = p.costcoOfflinePrice
            finalOfflineSrc = p.offlinePriceSource
        }

        val finalStatus = if (existingManualOverride == "allowed" || existingManualOverride == "excluded") {
            existingManualOverride!!
        } else {
            p.filterStatus
        }

        val cv = ContentValues().apply {
            if (p.costcoCode.isNotBlank()) put("costco_code", p.costcoCode)
            put("name", p.name)
            put("brand", p.brand)
            put("category", p.category.ifBlank { "기타" })
            put("subcategory", p.subcategory)
            put("storage_type", p.storageType)
            put("source_type", p.sourceType)
            put("costco_price", p.costcoPrice)
            put("costco_regular_price", p.costcoRegularPrice)
            put("costco_discount", p.costcoDiscount)
            if (finalOfflinePrice != null) put("costco_offline_price", finalOfflinePrice) else putNull("costco_offline_price")
            put("offline_price_source", finalOfflineSrc)
            put("offline_price_date", p.offlinePriceDate)
            put("offline_price_tag_url", p.offlinePriceTagUrl)
            put("offline_source_url", p.offlineSourceUrl)
            put("costco_url", p.costcoUrl)
            put("image_url", p.imageUrl)
            if (p.weightKg != null) put("weight_kg", p.weightKg) else putNull("weight_kg")
            if (p.dimensionSumCm != null) put("dimension_sum_cm", p.dimensionSumCm) else putNull("dimension_sum_cm")
            put("description", p.description)
            put("is_on_sale", if (p.isOnSale) 1 else 0)
            put("filter_status", finalStatus)
            put("filter_category", p.filterCategory)
            put("exclude_reason", p.excludeReason)
            put("naver_lowest_price", p.naverLowestPrice)
            put("naver_median_price", p.naverMedianPrice)
            put("naver_match_confidence", p.naverMatchConfidence)
            put("naver_matched_title", p.naverMatchedTitle)
            put("naver_matched_mall", p.naverMatchedMall)
            put("naver_matched_url", p.naverMatchedUrl)
            put("naver_matched_image", p.naverMatchedImage)
            put("naver_top_matches_json", topNaverJson)
            put("naver_source", p.naverSource)
            put("daangn_listing_count", p.daangnListingCount)
            put("daangn_excluded_used_count", p.daangnExcludedUsedCount)
            put("daangn_min_price", p.daangnMinPrice)
            put("daangn_median_price", p.daangnMedianPrice)
            put("daangn_avg_price", p.daangnAvgPrice)
            put("daangn_top_listings_json", topDaangnJson)
            put("daangn_search_url", p.daangnSearchUrl)
            put("sale_price_source", p.salePriceSource)
            put("legal_warning_level", p.legalWarningLevel)
            put("legal_warning_badge", p.legalWarningBadge)
            put("legal_warning_law", p.legalWarningLaw)
            put("legal_warning_message", p.legalWarningMessage)
            put("naver_purchase_count", p.naverPurchaseCount)
            put("naver_review_count", p.naverReviewCount)
            put("naver_keep_count", p.naverKeepCount)
            put("naver_demand_score", p.naverDemandScore)
            put("daangn_total_listings", p.daangnTotalListings)
            put("daangn_recent_14d_count", p.daangnRecent14dCount)
            put("daangn_demand_score", p.daangnDemandScore)
            put("liquidity_score", p.liquidityScore)
            put("liquidity_label", p.liquidityLabel)
            put("expected_sale_price", p.expectedSalePrice)
            put("net_profit", p.netProfit)
            put("net_margin_rate", p.netMarginRate)
            put("gross_spread", p.grossSpread)
            put("grade", p.grade)
            put("deal_score", p.dealScore)
            put("is_watched", existingWatched)
            put("user_note", existingNote)
            put("last_synced_at", p.lastSyncedAt.ifBlank { now })
            put("updated_at", now)
        }

        val pid: Long
        if (existingId != null) {
            pid = existingId!!
            writableDatabase.update("products", cv, "id=?", arrayOf(pid.toString()))
        } else {
            cv.put("created_at", now)
            pid = writableDatabase.insert("products", null, cv)
        }
        return pid
    }

    fun clearUnwatchedNonManual(): Int = synchronized(dbLock) {
        writableDatabase.delete("products", "is_watched=0 AND offline_price_source!='manual'", null)
    }

    fun getProduct(id: Long): Product? = synchronized(dbLock) {
        readableDatabase.rawQuery("SELECT * FROM products WHERE id=?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) cursorToProduct(c) else null
        }
    }

    fun updateProduct(p: Product) = synchronized(dbLock) {
        val now = utcNowIso()
        val cv = ContentValues().apply {
            if (p.costcoOfflinePrice != null) put("costco_offline_price", p.costcoOfflinePrice) else putNull("costco_offline_price")
            put("offline_price_source", p.offlinePriceSource)
            put("is_watched", if (p.isWatched) 1 else 0)
            put("user_note", p.userNote)
            if (p.manualOverride != null) put("manual_override", p.manualOverride) else putNull("manual_override")
            put("filter_status", p.filterStatus)
            put("filter_category", p.filterCategory)
            put("exclude_reason", p.excludeReason)
            put("naver_lowest_price", p.naverLowestPrice)
            put("sale_price_source", p.salePriceSource)
            put("legal_warning_level", p.legalWarningLevel)
            put("legal_warning_badge", p.legalWarningBadge)
            put("legal_warning_law", p.legalWarningLaw)
            put("legal_warning_message", p.legalWarningMessage)
            put("expected_sale_price", p.expectedSalePrice)
            put("net_profit", p.netProfit)
            put("net_margin_rate", p.netMarginRate)
            put("gross_spread", p.grossSpread)
            put("grade", p.grade)
            put("deal_score", p.dealScore)
            put("updated_at", now)
        }
        writableDatabase.update("products", cv, "id=?", arrayOf(p.id.toString()))
    }

    fun listProducts(
        filterStatus: String = "allowed",
        category: String = "",
        query: String = "",
        onlyOnSale: Boolean = false,
        onlyWatched: Boolean = false,
        minProfit: Int? = null,
        minLiquidity: Int? = null,
        onlyVerifiedStore: Boolean = false,
        onlyDaangnVerified: Boolean = false,
        hideProhibited: Boolean = false,
        excludeHff: Boolean = false,
        sort: String = "daangn_margin_desc",
        limit: Int = 200,
    ): List<Product> = synchronized(dbLock) {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (filterStatus in setOf("allowed", "excluded")) {
            clauses.add("filter_status = ?")
            args.add(filterStatus)
        }
        if (onlyVerifiedStore && filterStatus != "excluded") {
            clauses.add("costco_offline_price IS NOT NULL AND costco_offline_price > 0")
        }
        if (onlyDaangnVerified && filterStatus != "excluded") {
            clauses.add("COALESCE(daangn_listing_count, 0) > 0 AND COALESCE(daangn_min_price, 0) > 0")
        }
        if (hideProhibited) {
            clauses.add("COALESCE(legal_warning_level, 'NONE') != 'PROHIBITED'")
        }
        if (excludeHff) {
            clauses.add("category != '건강기능식품' AND COALESCE(legal_warning_law, '') NOT LIKE '%건강기능식품%'")
        }
        if (category.isNotBlank() && category != "전체") {
            clauses.add("category = ?")
            args.add(category)
        }
        if (query.isNotBlank()) {
            val like = "%${query.trim()}%"
            clauses.add("(name LIKE ? OR brand LIKE ? OR category LIKE ? OR naver_matched_title LIKE ?)")
            args.addAll(listOf(like, like, like, like))
        }
        if (onlyOnSale) clauses.add("is_on_sale = 1")
        if (onlyWatched) clauses.add("is_watched = 1")
        if (minProfit != null) {
            clauses.add("net_profit >= ?")
            args.add(minProfit.toString())
        }
        if (minLiquidity != null && minLiquidity > 0) {
            clauses.add("COALESCE(liquidity_score, 0) >= ?")
            args.add(minLiquidity.toString())
        }

        val whereSql = if (clauses.isNotEmpty()) "WHERE ${clauses.joinToString(" AND ")}" else ""
        val daangnMarginExpr =
            "(COALESCE(daangn_demand_score, 0) * (0.55 + 0.45 * (" +
                "CASE WHEN net_margin_rate <= 0 THEN 0.0 " +
                "WHEN net_margin_rate >= 25.0 THEN 1.0 " +
                "ELSE net_margin_rate / 25.0 END))) DESC, " +
                "COALESCE(daangn_demand_score, 0) DESC, net_margin_rate DESC, net_profit DESC"

        val orderSql = when (sort) {
            "daangn_margin_desc" -> daangnMarginExpr
            "daangn_desc" -> "COALESCE(daangn_demand_score, 0) DESC, net_margin_rate DESC, net_profit DESC"
            "liquidity_desc" -> "liquidity_score DESC, net_profit DESC"
            "profit_desc" -> "net_profit DESC, deal_score DESC"
            "margin_desc" -> "net_margin_rate DESC, net_profit DESC"
            "score_desc" -> "deal_score DESC, net_profit DESC"
            "spread_desc" -> "gross_spread DESC, net_profit DESC"
            "price_asc" -> "COALESCE(NULLIF(costco_offline_price, 0), costco_price) ASC"
            else -> daangnMarginExpr
        }

        val sql = "SELECT * FROM products $whereSql ORDER BY $orderSql LIMIT ?"
        args.add(limit.toString())

        val result = mutableListOf<Product>()
        readableDatabase.rawQuery(sql, args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                result.add(cursorToProduct(c))
            }
        }
        return result
    }

    fun getSummaryStats(
        onlyVerifiedStore: Boolean = true,
        onlyDaangnVerified: Boolean = true,
    ): SummaryStats = synchronized(dbLock) {
        val db = readableDatabase
        fun queryInt(sql: String): Int = db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

        val sb = StringBuilder()
        if (onlyVerifiedStore) sb.append(" AND costco_offline_price IS NOT NULL AND costco_offline_price > 0")
        if (onlyDaangnVerified) sb.append(" AND COALESCE(daangn_listing_count, 0) > 0 AND COALESCE(daangn_min_price, 0) > 0")
        val extra = sb.toString()

        val total = queryInt("SELECT COUNT(*) FROM products")
        val allowed = queryInt("SELECT COUNT(*) FROM products WHERE filter_status='allowed'$extra")
        val profitable = queryInt("SELECT COUNT(*) FROM products WHERE filter_status='allowed' AND net_profit > 0$extra")
        val exPerish = queryInt("SELECT COUNT(*) FROM products WHERE filter_status='excluded' AND filter_category='PERISHABLE'")
        val exBulky = queryInt("SELECT COUNT(*) FROM products WHERE filter_status='excluded' AND filter_category='BULKY'")
        val exOther = queryInt("SELECT COUNT(*) FROM products WHERE filter_status='excluded' AND filter_category NOT IN ('PERISHABLE','BULKY')")
        val sCnt = queryInt("SELECT COUNT(*) FROM products WHERE filter_status='allowed' AND grade='S'$extra")
        val aCnt = queryInt("SELECT COUNT(*) FROM products WHERE filter_status='allowed' AND grade='A'$extra")
        val watched = queryInt("SELECT COUNT(*) FROM products WHERE is_watched=1")
        val topProfit = queryInt("SELECT COALESCE(MAX(net_profit), 0) FROM products WHERE filter_status='allowed'$extra")

        val cats = mutableListOf<CategoryCount>()
        db.rawQuery(
            "SELECT category, COUNT(*) AS cnt FROM products WHERE filter_status='allowed' AND net_profit > 0$extra GROUP BY category ORDER BY cnt DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                cats.add(CategoryCount(c.getString(0) ?: "기타", c.getInt(1)))
            }
        }
        val lastLog = listSyncLogs(1).firstOrNull()
        return SummaryStats(
            totalProducts = total,
            allowedCount = allowed,
            profitableCount = profitable,
            excludedCount = exPerish + exBulky + exOther,
            excludedPerishable = exPerish,
            excludedBulky = exBulky,
            excludedOther = exOther,
            sGradeCount = sCnt,
            aGradeCount = aCnt,
            watchedCount = watched,
            topProfit = topProfit,
            categories = cats,
            lastSync = lastLog,
        )
    }

    // ---------- Ledger ----------
    fun listLedger(): Pair<LedgerSummary, List<LedgerEntry>> = synchronized(dbLock) {
        val items = mutableListOf<LedgerEntry>()
        var totalInvested = 0
        var realized = 0
        var expected = 0
        var soldCnt = 0
        var stockCnt = 0

        readableDatabase.rawQuery("SELECT * FROM trade_ledger ORDER BY id DESC", null).use { c ->
            while (c.moveToNext()) {
                val qty = maxOf(1, c.getInt(c.getColumnIndexOrThrow("quantity")))
                val buyP = c.getInt(c.getColumnIndexOrThrow("buy_price"))
                val targetP = c.getInt(c.getColumnIndexOrThrow("target_sell_price"))
                val actCol = c.getColumnIndexOrThrow("actual_sell_price")
                val actualP = if (c.isNull(actCol)) null else c.getInt(actCol)
                val ship = c.getInt(c.getColumnIndexOrThrow("shipping_cost"))
                val fee = c.getInt(c.getColumnIndexOrThrow("fee_cost"))
                val status = c.getString(c.getColumnIndexOrThrow("status")) ?: "stocked"

                val totalBuy = buyP * qty
                val totalCost = (ship + fee) * qty
                val profit = if (status == "sold" && actualP != null) {
                    val p = (actualP * qty) - totalBuy - totalCost
                    realized += p
                    soldCnt += qty
                    p
                } else {
                    totalInvested += totalBuy
                    stockCnt += qty
                    if (targetP > 0) {
                        val p = (targetP * qty) - totalBuy - totalCost
                        expected += p
                        p
                    } else 0
                }

                val pidCol = c.getColumnIndexOrThrow("product_id")
                val soldAtCol = c.getColumnIndexOrThrow("sold_at")
                items.add(
                    LedgerEntry(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        productId = if (c.isNull(pidCol)) null else c.getLong(pidCol),
                        productName = c.getString(c.getColumnIndexOrThrow("product_name")),
                        buyPrice = buyP,
                        targetSellPrice = targetP,
                        actualSellPrice = actualP,
                        shippingCost = ship,
                        feeCost = fee,
                        quantity = qty,
                        status = status,
                        channel = c.getString(c.getColumnIndexOrThrow("channel")) ?: "당근 직거래",
                        memo = c.getString(c.getColumnIndexOrThrow("memo")) ?: "",
                        boughtAt = c.getString(c.getColumnIndexOrThrow("bought_at")) ?: "",
                        soldAt = if (c.isNull(soldAtCol)) null else c.getString(soldAtCol),
                        profit = profit,
                    )
                )
            }
        }
        return LedgerSummary(stockCnt, soldCnt, totalInvested, realized, expected) to items
    }

    fun addLedger(entry: LedgerEntry): Long = synchronized(dbLock) {
        val now = utcNowIso()
        val cv = ContentValues().apply {
            if (entry.productId != null) put("product_id", entry.productId) else putNull("product_id")
            put("product_name", entry.productName)
            put("buy_price", entry.buyPrice)
            put("target_sell_price", entry.targetSellPrice)
            if (entry.actualSellPrice != null) put("actual_sell_price", entry.actualSellPrice) else putNull("actual_sell_price")
            put("shipping_cost", entry.shippingCost)
            put("fee_cost", entry.feeCost)
            put("quantity", maxOf(1, entry.quantity))
            put("status", entry.status)
            put("channel", entry.channel)
            put("memo", entry.memo)
            put("bought_at", entry.boughtAt.ifBlank { now })
            if (entry.soldAt != null) put("sold_at", entry.soldAt) else putNull("sold_at")
        }
        writableDatabase.insert("trade_ledger", null, cv)
    }

    fun markLedgerSold(id: Long, actualPrice: Int) = synchronized(dbLock) {
        val cv = ContentValues().apply {
            put("status", "sold")
            put("actual_sell_price", actualPrice)
            put("sold_at", utcNowIso())
        }
        writableDatabase.update("trade_ledger", cv, "id=?", arrayOf(id.toString()))
    }

    fun deleteLedger(id: Long) = synchronized(dbLock) {
        writableDatabase.delete("trade_ledger", "id=?", arrayOf(id.toString()))
    }

    // ---------- Sync Logs ----------
    fun addSyncLog(log: SyncLogEntry) = synchronized(dbLock) {
        val cv = ContentValues().apply {
            put("source", log.source)
            put("status", log.status)
            put("total_fetched", log.totalFetched)
            put("allowed_count", log.allowedCount)
            put("excluded_count", log.excludedCount)
            put("matched_count", log.matchedCount)
            put("message", log.message)
            put("started_at", log.startedAt)
            put("finished_at", log.finishedAt)
        }
        writableDatabase.insert("sync_logs", null, cv)
    }

    fun listSyncLogs(limit: Int = 15): List<SyncLogEntry> = synchronized(dbLock) {
        val res = mutableListOf<SyncLogEntry>()
        readableDatabase.rawQuery("SELECT * FROM sync_logs ORDER BY id DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) {
                res.add(
                    SyncLogEntry(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        source = c.getString(c.getColumnIndexOrThrow("source")) ?: "",
                        status = c.getString(c.getColumnIndexOrThrow("status")) ?: "",
                        totalFetched = c.getInt(c.getColumnIndexOrThrow("total_fetched")),
                        allowedCount = c.getInt(c.getColumnIndexOrThrow("allowed_count")),
                        excludedCount = c.getInt(c.getColumnIndexOrThrow("excluded_count")),
                        matchedCount = c.getInt(c.getColumnIndexOrThrow("matched_count")),
                        message = c.getString(c.getColumnIndexOrThrow("message")) ?: "",
                        startedAt = c.getString(c.getColumnIndexOrThrow("started_at")) ?: "",
                        finishedAt = c.getString(c.getColumnIndexOrThrow("finished_at")) ?: "",
                    )
                )
            }
        }
        res
    }

    private fun cursorToProduct(c: Cursor): Product {
        fun s(col: String): String = c.getString(c.getColumnIndexOrThrow(col)) ?: ""
        fun i(col: String): Int = c.getInt(c.getColumnIndexOrThrow(col))
        fun iNull(col: String): Int? = c.getColumnIndexOrThrow(col).let { idx -> if (c.isNull(idx)) null else c.getInt(idx) }
        fun d(col: String): Double = c.getDouble(c.getColumnIndexOrThrow(col))
        fun dNull(col: String): Double? = c.getColumnIndexOrThrow(col).let { idx -> if (c.isNull(idx)) null else c.getDouble(idx) }
        fun sNull(col: String): String? = c.getColumnIndexOrThrow(col).let { idx -> if (c.isNull(idx)) null else c.getString(idx) }

        val topMatches = try {
            val arr = JSONArray(s("naver_top_matches_json").ifBlank { "[]" })
            List(arr.length()) { idx -> NaverMatchItem.fromJson(arr.getJSONObject(idx)) }
        } catch (_: Exception) {
            emptyList()
        }
        val topDaangn = try {
            val arr = JSONArray(s("daangn_top_listings_json").ifBlank { "[]" })
            List(arr.length()) { idx -> DaangnListingItem.fromJson(arr.getJSONObject(idx)) }
        } catch (_: Exception) {
            emptyList()
        }

        return Product(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            costcoCode = s("costco_code"),
            name = s("name"),
            brand = s("brand"),
            category = s("category").ifBlank { "기타" },
            subcategory = s("subcategory"),
            storageType = s("storage_type"),
            sourceType = s("source_type"),
            costcoPrice = i("costco_price"),
            costcoRegularPrice = i("costco_regular_price"),
            costcoDiscount = i("costco_discount"),
            costcoOfflinePrice = iNull("costco_offline_price"),
            offlinePriceSource = s("offline_price_source"),
            offlinePriceDate = s("offline_price_date"),
            offlinePriceTagUrl = s("offline_price_tag_url"),
            offlineSourceUrl = s("offline_source_url"),
            costcoUrl = s("costco_url"),
            imageUrl = s("image_url"),
            weightKg = dNull("weight_kg"),
            dimensionSumCm = dNull("dimension_sum_cm"),
            description = s("description"),
            isOnSale = i("is_on_sale") != 0,
            filterStatus = s("filter_status"),
            filterCategory = s("filter_category"),
            excludeReason = s("exclude_reason"),
            manualOverride = sNull("manual_override"),
            naverLowestPrice = i("naver_lowest_price"),
            naverMedianPrice = i("naver_median_price"),
            naverMatchConfidence = d("naver_match_confidence"),
            naverMatchedTitle = s("naver_matched_title"),
            naverMatchedMall = s("naver_matched_mall"),
            naverMatchedUrl = s("naver_matched_url"),
            naverMatchedImage = s("naver_matched_image"),
            naverTopMatches = topMatches,
            naverSource = s("naver_source"),
            daangnListingCount = i("daangn_listing_count"),
            daangnExcludedUsedCount = i("daangn_excluded_used_count"),
            daangnMinPrice = i("daangn_min_price"),
            daangnMedianPrice = i("daangn_median_price"),
            daangnAvgPrice = i("daangn_avg_price"),
            daangnTopListings = topDaangn,
            daangnSearchUrl = s("daangn_search_url"),
            salePriceSource = s("sale_price_source"),
            legalWarningLevel = s("legal_warning_level").ifBlank { "NONE" },
            legalWarningBadge = s("legal_warning_badge"),
            legalWarningLaw = s("legal_warning_law"),
            legalWarningMessage = s("legal_warning_message"),
            naverPurchaseCount = i("naver_purchase_count"),
            naverReviewCount = i("naver_review_count"),
            naverKeepCount = i("naver_keep_count"),
            naverDemandScore = i("naver_demand_score"),
            daangnTotalListings = i("daangn_total_listings"),
            daangnRecent14dCount = i("daangn_recent_14d_count"),
            daangnDemandScore = i("daangn_demand_score"),
            liquidityScore = i("liquidity_score"),
            liquidityLabel = s("liquidity_label").ifBlank { "거래량 미집계" },
            expectedSalePrice = i("expected_sale_price"),
            netProfit = i("net_profit"),
            netMarginRate = d("net_margin_rate"),
            grossSpread = i("gross_spread"),
            grade = s("grade").ifBlank { "C" },
            dealScore = d("deal_score"),
            isWatched = i("is_watched") != 0,
            userNote = s("user_note"),
            lastSyncedAt = s("last_synced_at"),
            createdAt = s("created_at"),
            updatedAt = s("updated_at"),
        )
    }
}
