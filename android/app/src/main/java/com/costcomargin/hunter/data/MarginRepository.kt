package com.costcomargin.hunter.data

import android.content.Context
import com.costcomargin.hunter.engine.AppSettings
import com.costcomargin.hunter.engine.BulkImportItemResult
import com.costcomargin.hunter.engine.ComplianceEngine
import com.costcomargin.hunter.engine.CostcoParser
import com.costcomargin.hunter.engine.DaangnHtmlParser
import com.costcomargin.hunter.engine.DaangnListingItem
import com.costcomargin.hunter.engine.DemandEngine
import com.costcomargin.hunter.engine.EligibilityFilter
import com.costcomargin.hunter.engine.LedgerEntry
import com.costcomargin.hunter.engine.LedgerSummary
import com.costcomargin.hunter.engine.MarginEngine
import com.costcomargin.hunter.engine.NaverMatchItem
import com.costcomargin.hunter.engine.NaverMatcher
import com.costcomargin.hunter.engine.Product
import com.costcomargin.hunter.engine.QuickCheckResult
import com.costcomargin.hunter.engine.RawCostcoItem
import com.costcomargin.hunter.engine.SummaryStats
import com.costcomargin.hunter.engine.SyncLogEntry
import com.costcomargin.hunter.engine.SyncProgress
import com.costcomargin.hunter.engine.WeeklyCocoParser
import com.costcomargin.hunter.network.CostcoLiveClient
import com.costcomargin.hunter.network.DaangnLiveClient
import com.costcomargin.hunter.network.HttpClients
import com.costcomargin.hunter.network.NaverLiveClient
import com.costcomargin.hunter.network.WeeklyCocoClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Duration
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream

/**
 * 안드로이드 앱 핵심 Repository:
 * - 오프라인 첫 진입 시 compressed seed_snapshot.json.gz 즉시 로드
 * - 폰 자체 병렬 코루틴으로 코스트코 · 주간코코 · 네이버 · 당근 실시간 직접 스크래핑
 * - SQLite 로컬 영구 저장 및 재계산 / 현장 계산기 / 일괄 등록 / 장부
 */
class MarginRepository(private val context: Context) {

    val db = DatabaseHelper(context.applicationContext)
    private val costcoClient = CostcoLiveClient()
    private val weeklyCocoClient = WeeklyCocoClient()
    private val daangnClient = DaangnLiveClient()

    private val _syncProgress = MutableStateFlow(SyncProgress())
    val syncProgress: StateFlow<SyncProgress> = _syncProgress.asStateFlow()

    companion object {
        private const val GITHUB_SNAPSHOT_URL =
            "https://lcy9789-droid.github.io/COSTCO-MARGIN/data/snapshot.json"
        private const val GITHUB_RAW_SNAPSHOT_URL =
            "https://raw.githubusercontent.com/lcy9789-droid/COSTCO-MARGIN/main/docs/data/snapshot.json"
        private const val AUTO_SYNC_MAX_AGE_MIN = 20L
    }

    suspend fun ensureSeeded(): Unit = withContext(Dispatchers.IO) {
        val hasAny = db.countProducts() > 0
        val hasDaangn = db.countDaangnVerified() > 0
        val alreadyV2Seeded = db.listSyncLogs(1).any { it.source == "seed_bundled_snapshot_v2" }
        if (hasAny && (hasDaangn || alreadyV2Seeded)) return@withContext
        try {
            context.assets.open("seed_snapshot.json.gz").use { raw ->
                GZIPInputStream(raw).bufferedReader(Charsets.UTF_8).use { br ->
                    val jsonStr = br.readText()
                    importSnapshotJson(jsonStr, clearOld = !hasAny, logSource = "seed_bundled_snapshot_v2")
                }
            }
        } catch (_: Exception) {
        }
    }

    fun shouldAutoSyncFromServer(): Boolean {
        if (db.countProducts() == 0 || db.countDaangnVerified() == 0) return true
        val latest = db.listSyncLogs(1).firstOrNull() ?: return true
        if (latest.source.startsWith("seed_")) return true
        val ts = latest.finishedAt.trim()
        if (ts.isEmpty()) return true
        val parsed = runCatching { OffsetDateTime.parse(ts) }.getOrNull() ?: return true
        val elapsedMin = Duration.between(parsed.toInstant(), OffsetDateTime.now().toInstant()).toMinutes()
        return elapsedMin >= AUTO_SYNC_MAX_AGE_MIN || elapsedMin < 0
    }

    private fun importSnapshotJson(jsonStr: String, clearOld: Boolean, logSource: String): Int {
        val obj = JSONObject(jsonStr)
        val arr = obj.optJSONArray("products") ?: return 0
        if (arr.length() == 0) return 0
        val settings = db.getSettings()
        val parsedProducts = ArrayList<Product>(arr.length())
        var profCount = 0
        var allowedCount = 0
        var excludedCount = 0

        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val p = productFromSnapshotJson(item, settings)
            parsedProducts.add(p)
            if (p.filterStatus == "allowed") {
                allowedCount++
                if (p.netProfit > 0) profCount++
            } else {
                excludedCount++
            }
        }
        if (parsedProducts.isEmpty()) return 0

        if (clearOld) {
            db.clearUnwatchedNonManual()
        }
        for (p in parsedProducts) {
            db.upsertProduct(p)
        }

        val logArr = obj.optJSONArray("sync_logs")
        val firstLog = logArr?.optJSONObject(0)
        val genAt = obj.optString("generated_at", "").take(16).replace("T", " ")
        db.addSyncLog(
            SyncLogEntry(
                source = logSource,
                status = "success",
                totalFetched = parsedProducts.size,
                allowedCount = allowedCount,
                excludedCount = excludedCount,
                matchedCount = profCount,
                message = firstLog?.optString("message", "")?.ifBlank {
                    "서버 스냅샷 동기화 완료 (${parsedProducts.size}건 · 통과 ${allowedCount}건)"
                } ?: "서버 스냅샷 동기화 완료 (${parsedProducts.size}건 · 통과 ${allowedCount}건${if (genAt.isNotBlank()) " · $genAt" else ""})",
                startedAt = utcNowIso(),
                finishedAt = utcNowIso(),
            )
        )
        return parsedProducts.size
    }

    private fun productFromSnapshotJson(o: JSONObject, settings: AppSettings): Product {
        val navTopArr = o.optJSONArray("naver_top_matches") ?: JSONArray()
        val navTop = List(navTopArr.length()) { NaverMatchItem.fromJson(navTopArr.getJSONObject(it)) }
        val dTopArr = o.optJSONArray("daangn_top_listings") ?: JSONArray()
        val dTop = List(dTopArr.length()) { DaangnListingItem.fromJson(dTopArr.getJSONObject(it)) }

        val costcoPrice = o.optInt("costco_price", 0)
        val offlinePrice = if (o.isNull("costco_offline_price")) null else o.optInt("costco_offline_price", 0).takeIf { it > 0 }
        val navLow = o.optInt("naver_lowest_price", 0)
        val navConf = o.optDouble("naver_match_confidence", 0.0)
        val dMed = o.optInt("daangn_median_price", 0)
        val dMin = o.optInt("daangn_min_price", 0)
        val dCnt = o.optInt("daangn_listing_count", 0)

        val margin = MarginEngine.calculateMargin(
            costcoOnlinePrice = costcoPrice,
            naverLowestPrice = navLow,
            costcoOfflinePrice = offlinePrice,
            matchConfidence = navConf,
            daangnMedianPrice = dMed,
            daangnMinPrice = dMin,
            daangnListingCount = dCnt,
            settings = settings,
        )

        return Product(
            costcoCode = o.optString("costco_code", ""),
            name = o.optString("name", ""),
            brand = o.optString("brand", ""),
            category = o.optString("category", "기타"),
            subcategory = o.optString("subcategory", ""),
            storageType = o.optString("storage_type", "ambient"),
            sourceType = o.optString("source_type", "costco_online_live"),
            costcoPrice = costcoPrice,
            costcoRegularPrice = o.optInt("costco_regular_price", costcoPrice),
            costcoDiscount = o.optInt("costco_discount", 0),
            costcoOfflinePrice = offlinePrice,
            offlinePriceSource = o.optString("offline_price_source", ""),
            offlinePriceDate = o.optString("offline_price_date", ""),
            offlinePriceTagUrl = o.optString("offline_price_tag_url", ""),
            offlineSourceUrl = o.optString("offline_source_url", ""),
            costcoUrl = o.optString("costco_url", ""),
            imageUrl = o.optString("image_url", ""),
            weightKg = if (o.isNull("weight_kg")) null else o.optDouble("weight_kg"),
            dimensionSumCm = if (o.isNull("dimension_sum_cm")) null else o.optDouble("dimension_sum_cm"),
            description = o.optString("description", ""),
            isOnSale = o.optBoolean("is_on_sale", false),
            filterStatus = o.optString("filter_status", "allowed"),
            filterCategory = o.optString("filter_category", "OK"),
            excludeReason = o.optString("exclude_reason", ""),
            naverLowestPrice = navLow,
            naverMedianPrice = o.optInt("naver_median_price", 0),
            naverMatchConfidence = navConf,
            naverMatchedTitle = o.optString("naver_matched_title", ""),
            naverMatchedMall = o.optString("naver_matched_mall", ""),
            naverMatchedUrl = o.optString("naver_matched_url", ""),
            naverMatchedImage = o.optString("naver_matched_image", ""),
            naverTopMatches = navTop,
            naverSource = o.optString("naver_source", "naver_web_live"),
            daangnListingCount = dCnt,
            daangnExcludedUsedCount = o.optInt("daangn_excluded_used_count", 0),
            daangnMinPrice = dMin,
            daangnMedianPrice = dMed,
            daangnAvgPrice = o.optInt("daangn_avg_price", 0),
            daangnTopListings = dTop,
            daangnSearchUrl = o.optString("daangn_search_url", ""),
            salePriceSource = margin.salePriceSource,
            legalWarningLevel = o.optString("legal_warning_level", "NONE"),
            legalWarningBadge = o.optString("legal_warning_badge", ""),
            legalWarningLaw = o.optString("legal_warning_law", ""),
            legalWarningMessage = o.optString("legal_warning_message", ""),
            naverPurchaseCount = o.optInt("naver_purchase_count", 0),
            naverReviewCount = o.optInt("naver_review_count", 0),
            naverKeepCount = o.optInt("naver_keep_count", 0),
            naverDemandScore = o.optInt("naver_demand_score", 0),
            daangnTotalListings = o.optInt("daangn_total_listings", 0),
            daangnRecent14dCount = o.optInt("daangn_recent_14d_count", 0),
            daangnDemandScore = o.optInt("daangn_demand_score", 0),
            liquidityScore = o.optInt("liquidity_score", 0),
            liquidityLabel = o.optString("liquidity_label", "거래량 미집계"),
            expectedSalePrice = margin.expectedSalePrice,
            netProfit = margin.netProfit,
            netMarginRate = margin.netMarginRate,
            grossSpread = margin.grossSpread,
            grade = margin.grade,
            dealScore = margin.dealScore,
            lastSyncedAt = utcNowIso(),
        )
    }

    /**
     * 폰에서 직접 코스트코 · 주간코코 · 네이버 · 당근을 병렬 스크래핑하여 DB 갱신!
     */
    suspend fun runDirectLiveSync(refreshPricesOnly: Boolean = false): String = withContext(Dispatchers.IO) {
        if (_syncProgress.value.running) return@withContext "이미 실시간 수집이 진행 중입니다."
        val startedAt = utcNowIso()
        val settings = db.getSettings()
        val naverClient = NaverLiveClient(excludeOversea = settings.excludeOverseaNaver)

        _syncProgress.value = SyncProgress(
            running = true,
            stage = "fetching_costco",
            message = if (refreshPricesOnly) "기존 상품 네이버·당근 시세 직접 재파싱 준비 중..."
            else "코스트코 · 주간코코 실제 매장 가격표 직접 수집 중...",
        )

        try {
            val rawItems: List<RawCostcoItem>
            val sourceNotes = mutableListOf<String>()
            var sourceLabel = "android_direct_live"

            if (refreshPricesOnly) {
                val existing = db.listProducts(filterStatus = "allowed", onlyVerifiedStore = true, limit = 180)
                rawItems = existing.map { p ->
                    RawCostcoItem(
                        costcoCode = p.costcoCode,
                        name = p.name,
                        brand = p.brand,
                        category = p.category,
                        subcategory = p.subcategory,
                        storageType = p.storageType,
                        sourceType = p.sourceType,
                        costcoPrice = p.costcoPrice,
                        costcoRegularPrice = p.costcoRegularPrice,
                        costcoDiscount = p.costcoDiscount,
                        costcoOfflinePrice = p.costcoOfflinePrice,
                        offlinePriceSource = p.offlinePriceSource,
                        offlinePriceDate = p.offlinePriceDate,
                        offlinePriceTagUrl = p.offlinePriceTagUrl,
                        offlineSourceUrl = p.offlineSourceUrl,
                        costcoUrl = p.costcoUrl,
                        imageUrl = p.imageUrl,
                        weightKg = p.weightKg,
                        dimensionSumCm = p.dimensionSumCm,
                        description = p.description,
                        isOnSale = p.isOnSale,
                    )
                }
                sourceLabel = "android_naver_daangn_refresh"
            } else {
                val costcoRes = costcoClient.fetchCostcoOnlineLive(maxItems = settings.costcoFetchCount)
                val storeMap = weeklyCocoClient.getStorePriceMap(forceRefresh = true)

                if (costcoRes.ok && costcoRes.items.isNotEmpty()) {
                    sourceNotes.add(costcoRes.message)
                    if (storeMap.isNotEmpty()) {
                        val enriched = costcoRes.items.map { WeeklyCocoParser.enrichItemWithOfflinePrice(it, storeMap) }
                        val verifiedOnline = enriched.filter { it.costcoOfflinePrice != null }
                        val excludedAudit = enriched.filter {
                            it.costcoOfflinePrice == null && !EligibilityFilter.evaluateProductEligibility(
                                name = it.name,
                                category = it.category,
                                subcategory = it.subcategory,
                                storageType = it.storageType,
                                weightKg = it.weightKg,
                                dimensionSumCm = it.dimensionSumCm,
                                description = it.description,
                                costcoUrl = it.costcoUrl,
                                isTire = it.isTire,
                                settings = settings,
                            ).allowed
                        }.take(30)
                        val existingNums = verifiedOnline.map { it.costcoCode.filter(Char::isDigit) }.toSet()
                        val extras = WeeklyCocoParser.getStoreOnlyItems(
                            existingCodes = existingNums,
                            storeMap = storeMap,
                            maxExtra = 140,
                            settings = settings,
                        )
                        rawItems = verifiedOnline + extras + excludedAudit
                        sourceNotes.add("실제 매장가 ${verifiedOnline.size + extras.size}건")
                    } else {
                        rawItems = costcoRes.items
                    }
                    db.clearUnwatchedNonManual()
                } else if (storeMap.isNotEmpty()) {
                    // 코스트코 온라인이 일시 차단되더라도 주간코코 실제 매장 가격표만으로 수집 지속!
                    val extras = WeeklyCocoParser.getStoreOnlyItems(
                        existingCodes = emptySet(),
                        storeMap = storeMap,
                        maxExtra = 180,
                        settings = settings,
                    )
                    rawItems = extras
                    sourceNotes.add("주간코코 실제 매장가 ${extras.size}건 직접 수집")
                } else {
                    throw IllegalStateException(costcoRes.message)
                }
            }

            val total = rawItems.size
            val doneCnt = AtomicInteger(0)
            val allowedCnt = AtomicInteger(0)
            val excludedCnt = AtomicInteger(0)
            val matchedCnt = AtomicInteger(0)

            _syncProgress.value = SyncProgress(
                running = true,
                stage = "matching",
                total = total,
                message = "총 ${total}개 네이버·당근 실거래가 병렬 직접 파싱 중...",
            )

            val sem = Semaphore(permits = 6)
            coroutineScope {
                rawItems.map { raw ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            val prod = evaluateAndMatchSingleItem(raw, settings, naverClient)
                            db.upsertProduct(prod)

                            val c = doneCnt.incrementAndGet()
                            val a = if (prod.filterStatus == "allowed") allowedCnt.incrementAndGet() else allowedCnt.get()
                            val e = if (prod.filterStatus == "excluded") excludedCnt.incrementAndGet() else excludedCnt.get()
                            val m = if (prod.daangnListingCount > 0 || prod.naverLowestPrice > 0) matchedCnt.incrementAndGet() else matchedCnt.get()

                            _syncProgress.value = SyncProgress(
                                running = true,
                                stage = "matching",
                                current = c,
                                total = total,
                                allowedSoFar = a,
                                excludedSoFar = e,
                                matchedSoFar = m,
                                currentItemName = raw.name,
                                message = "직접 파싱 ${c}/${total} · 통과 ${a} · 제외 ${e}",
                            )
                        }
                    }
                }.awaitAll()
            }

            val finishedAt = utcNowIso()
            val msg = (sourceNotes + "총 ${total}건 처리: 통과 ${allowedCnt.get()}건 / 매칭 ${matchedCnt.get()}건 / 제외 ${excludedCnt.get()}건")
                .joinToString(" | ")

            db.addSyncLog(
                SyncLogEntry(
                    source = sourceLabel,
                    status = "success",
                    totalFetched = total,
                    allowedCount = allowedCnt.get(),
                    excludedCount = excludedCnt.get(),
                    matchedCount = matchedCnt.get(),
                    message = msg,
                    startedAt = startedAt,
                    finishedAt = finishedAt,
                )
            )
            _syncProgress.value = SyncProgress(running = false, stage = "done", current = total, total = total, message = msg)
            msg
        } catch (exc: Exception) {
            val errMsg = "실시간 수집 실패: ${exc.message ?: exc.javaClass.simpleName}"
            _syncProgress.value = SyncProgress(running = false, stage = "error", message = errMsg)
            errMsg
        }
    }

    suspend fun syncLatestSnapshotFromGitHub(): String =
        syncLatestSnapshotFromServer(silent = false).getOrElse {
            "서버 동기화 실패: ${it.message ?: "네트워크 오류"}"
        }

    suspend fun syncLatestSnapshotFromServer(silent: Boolean = false): Result<String> = withContext(Dispatchers.IO) {
        if (_syncProgress.value.running) {
            return@withContext Result.success("이미 동기화 진행 중입니다.")
        }
        val settings = db.getSettings()
        val customBase = settings.serverUrl.trim().trimEnd('/')
        val candidates = buildList {
            if (customBase.startsWith("http://") || customBase.startsWith("https://")) {
                add("$customBase/api/snapshot" to "custom_backend_server")
            }
            val bust = System.currentTimeMillis()
            add("$GITHUB_SNAPSHOT_URL?t=$bust" to "github_cloud_server")
            add("$GITHUB_RAW_SNAPSHOT_URL?t=$bust" to "github_raw_server")
        }

        if (!silent) {
            _syncProgress.value = SyncProgress(running = true, stage = "snapshot", message = "서버에서 최신 시세 불러오는 중...")
        }
        var lastError: Throwable? = null
        for ((url, sourceTag) in candidates) {
            val fetched = HttpClients.fetchText(url)
            if (fetched.isFailure) {
                lastError = fetched.exceptionOrNull()
                continue
            }
            val (code, jsonStr) = fetched.getOrThrow()
            if (code != 200 || !jsonStr.trimStart().startsWith("{")) {
                lastError = IllegalStateException("HTTP $code")
                continue
            }
            val cnt = try {
                importSnapshotJson(jsonStr, clearOld = true, logSource = sourceTag)
            } catch (exc: Exception) {
                lastError = exc
                0
            }
            if (cnt > 0) {
                val label = if (sourceTag == "custom_backend_server") "내 서버" else "클라우드 서버"
                val msg = "☁️ $label 최신 시세 ${cnt}건 불러오기 완료!"
                _syncProgress.value = SyncProgress(running = false, stage = "done", current = cnt, total = cnt, message = msg)
                return@withContext Result.success(msg)
            }
        }
        val errMsg = "서버 동기화 실패: ${lastError?.message ?: "응답 없음"}"
        if (!silent) {
            _syncProgress.value = SyncProgress(running = false, stage = "error", message = errMsg)
        }
        Result.failure(IllegalStateException(errMsg))
    }

    suspend fun triggerRemoteServerScrapeAndSync(): String = withContext(Dispatchers.IO) {
        val customBase = db.getSettings().serverUrl.trim().trimEnd('/')
        if (!customBase.startsWith("http://") && !customBase.startsWith("https://")) {
            return@withContext syncLatestSnapshotFromGitHub()
        }
        if (_syncProgress.value.running) return@withContext "이미 동기화 진행 중입니다."
        _syncProgress.value = SyncProgress(running = true, stage = "fetching_costco", message = "서버에 실시간 재수집 요청 중...")
        val postRes = HttpClients.postJson(
            url = "$customBase/api/sync",
            jsonBody = """{"mode":"auto","async":true}""",
            timeoutSec = 25L,
        )
        _syncProgress.value = SyncProgress(running = false, stage = "idle")
        if (postRes.isFailure) {
            return@withContext "서버 연결 실패: ${postRes.exceptionOrNull()?.message ?: "주소를 확인하세요"}"
        }
        val (code, _) = postRes.getOrThrow()
        if (code in 200..299) {
            val loaded = syncLatestSnapshotFromServer(silent = false)
            return@withContext loaded.fold(
                onSuccess = { "🖥️ 서버가 백그라운드 재수집을 시작했고, 현재 데이터를 불러왔습니다 ($it)" },
                onFailure = { "🖥️ 서버가 백그라운드 재수집을 시작했습니다. 잠시 후 서버 불러오기를 눌러주세요." },
            )
        }
        "서버 응답 오류 (HTTP $code)"
    }

    private fun evaluateAndMatchSingleItem(
        raw: RawCostcoItem,
        settings: AppSettings,
        naverClient: NaverLiveClient,
    ): Product {
        val dec = EligibilityFilter.evaluateProductEligibility(
            name = raw.name,
            category = raw.category,
            subcategory = raw.subcategory,
            storageType = raw.storageType,
            weightKg = raw.weightKg,
            dimensionSumCm = raw.dimensionSumCm,
            description = raw.description,
            costcoUrl = raw.costcoUrl,
            isTire = raw.isTire,
            settings = settings,
        )
        val compliance = ComplianceEngine.evaluateLegalCompliance(
            name = raw.name,
            category = raw.category,
            subcategory = raw.subcategory,
            costcoUrl = raw.costcoUrl,
            description = raw.description,
        )

        if (!dec.allowed) {
            return Product(
                costcoCode = raw.costcoCode,
                name = raw.name,
                brand = raw.brand,
                category = raw.category,
                subcategory = raw.subcategory,
                storageType = raw.storageType,
                sourceType = raw.sourceType,
                costcoPrice = raw.costcoPrice,
                costcoRegularPrice = raw.costcoRegularPrice,
                costcoDiscount = raw.costcoDiscount,
                costcoOfflinePrice = raw.costcoOfflinePrice,
                offlinePriceSource = raw.offlinePriceSource,
                offlinePriceDate = raw.offlinePriceDate,
                offlinePriceTagUrl = raw.offlinePriceTagUrl,
                offlineSourceUrl = raw.offlineSourceUrl,
                costcoUrl = raw.costcoUrl,
                imageUrl = raw.imageUrl,
                weightKg = dec.specs.weightKg,
                dimensionSumCm = dec.specs.dimensionSumCm,
                description = raw.description,
                isOnSale = raw.isOnSale,
                filterStatus = dec.status,
                filterCategory = dec.categoryCode,
                excludeReason = dec.reason,
                legalWarningLevel = compliance.level,
                legalWarningBadge = compliance.badge,
                legalWarningLaw = compliance.law,
                legalWarningMessage = compliance.message,
                lastSyncedAt = utcNowIso(),
            )
        }

        val effStorePrice = raw.costcoOfflinePrice ?: raw.costcoPrice
        val matched = naverClient.matchProduct(raw.name, raw.brand, effStorePrice, allowLive = true)
        val daangnRes = daangnClient.matchProduct(
            costcoName = raw.name,
            costcoBrand = raw.brand,
            costcoPrice = effStorePrice,
            allowLive = settings.enableDaangnFetch,
        )
        val liq = DemandEngine.computeLiquidityMetrics(
            naverPurchaseCount = matched.naverPurchaseCount,
            naverReviewCount = matched.naverReviewCount,
            naverKeepCount = matched.naverKeepCount,
            naverSellerCount = matched.naverSellerCount,
            daangnTotalListings = daangnRes.daangnTotalListings,
            daangnRecent14dCount = daangnRes.daangnRecent14dCount,
            daangnNewListingCount = daangnRes.daangnListingCount,
        )
        val margin = MarginEngine.calculateMargin(
            costcoOnlinePrice = raw.costcoPrice,
            naverLowestPrice = matched.naverLowestPrice,
            costcoOfflinePrice = raw.costcoOfflinePrice,
            matchConfidence = matched.matchConfidence,
            daangnMedianPrice = daangnRes.daangnMedianPrice,
            daangnMinPrice = daangnRes.daangnMinPrice,
            daangnListingCount = daangnRes.daangnListingCount,
            settings = settings,
        )

        return Product(
            costcoCode = raw.costcoCode,
            name = raw.name,
            brand = raw.brand,
            category = raw.category,
            subcategory = raw.subcategory,
            storageType = raw.storageType,
            sourceType = raw.sourceType,
            costcoPrice = raw.costcoPrice,
            costcoRegularPrice = raw.costcoRegularPrice,
            costcoDiscount = raw.costcoDiscount,
            costcoOfflinePrice = raw.costcoOfflinePrice,
            offlinePriceSource = raw.offlinePriceSource,
            offlinePriceDate = raw.offlinePriceDate,
            offlinePriceTagUrl = raw.offlinePriceTagUrl,
            offlineSourceUrl = raw.offlineSourceUrl,
            costcoUrl = raw.costcoUrl,
            imageUrl = raw.imageUrl.ifBlank { matched.matchedImage },
            weightKg = dec.specs.weightKg,
            dimensionSumCm = dec.specs.dimensionSumCm,
            description = raw.description,
            isOnSale = raw.isOnSale,
            filterStatus = dec.status,
            filterCategory = dec.categoryCode,
            excludeReason = dec.reason,
            naverLowestPrice = matched.naverLowestPrice,
            naverMedianPrice = matched.naverMedianPrice,
            naverMatchConfidence = matched.matchConfidence,
            naverMatchedTitle = matched.matchedTitle,
            naverMatchedMall = matched.matchedMall,
            naverMatchedUrl = matched.matchedUrl,
            naverMatchedImage = matched.matchedImage,
            naverTopMatches = matched.topMatches,
            naverSource = matched.naverSource,
            daangnListingCount = daangnRes.daangnListingCount,
            daangnExcludedUsedCount = daangnRes.daangnExcludedUsedCount,
            daangnMinPrice = daangnRes.daangnMinPrice,
            daangnMedianPrice = daangnRes.daangnMedianPrice,
            daangnAvgPrice = daangnRes.daangnAvgPrice,
            daangnTopListings = daangnRes.daangnTopListings,
            daangnSearchUrl = daangnRes.daangnSearchUrl,
            salePriceSource = margin.salePriceSource,
            legalWarningLevel = compliance.level,
            legalWarningBadge = compliance.badge,
            legalWarningLaw = compliance.law,
            legalWarningMessage = compliance.message,
            naverPurchaseCount = liq.naverPurchaseCount,
            naverReviewCount = liq.naverReviewCount,
            naverKeepCount = liq.naverKeepCount,
            naverDemandScore = liq.naverDemandScore,
            daangnTotalListings = liq.daangnTotalListings,
            daangnRecent14dCount = liq.daangnRecent14dCount,
            daangnDemandScore = liq.daangnDemandScore,
            liquidityScore = liq.liquidityScore,
            liquidityLabel = liq.liquidityLabel,
            expectedSalePrice = margin.expectedSalePrice,
            netProfit = margin.netProfit,
            netMarginRate = margin.netMarginRate,
            grossSpread = margin.grossSpread,
            grade = margin.grade,
            dealScore = margin.dealScore,
            lastSyncedAt = utcNowIso(),
        )
    }

    suspend fun evaluateQuickCheck(
        name: String,
        costcoPrice: Int,
        naverOverride: Int?,
        saveToDb: Boolean,
    ): QuickCheckResult = withContext(Dispatchers.IO) {
        val settings = db.getSettings()
        val inferredCat = CostcoParser.inferCategory(name)
        val inferredBrand = CostcoParser.inferBrand(name)
        val dec = EligibilityFilter.evaluateProductEligibility(name = name, category = inferredCat, settings = settings)
        val legal = ComplianceEngine.evaluateLegalCompliance(name = name, category = inferredCat)
        val naverClient = NaverLiveClient(excludeOversea = settings.excludeOverseaNaver)

        val matched = naverClient.matchProduct(name, inferredBrand, costcoPrice, allowLive = true)
        val dRes = daangnClient.matchProduct(
            costcoName = name,
            costcoBrand = inferredBrand,
            costcoPrice = costcoPrice,
            allowLive = settings.enableDaangnFetch && dec.allowed,
        )

        val effNaver = if (naverOverride != null && naverOverride > 0) naverOverride else matched.naverLowestPrice
        val effConf = if (naverOverride != null && naverOverride > 0) 95.0 else matched.matchConfidence
        val margin = MarginEngine.calculateMargin(
            costcoOnlinePrice = costcoPrice,
            naverLowestPrice = effNaver,
            costcoOfflinePrice = costcoPrice,
            matchConfidence = effConf,
            daangnMedianPrice = dRes.daangnMedianPrice,
            daangnMinPrice = dRes.daangnMinPrice,
            daangnListingCount = dRes.daangnListingCount,
            settings = settings,
        )
        val liq = DemandEngine.computeLiquidityMetrics(
            naverPurchaseCount = matched.naverPurchaseCount,
            naverReviewCount = matched.naverReviewCount,
            naverKeepCount = matched.naverKeepCount,
            naverSellerCount = matched.naverSellerCount,
            daangnTotalListings = dRes.daangnTotalListings,
            daangnRecent14dCount = dRes.daangnRecent14dCount,
            daangnNewListingCount = dRes.daangnListingCount,
        )

        var savedId: Long? = null
        if (saveToDb) {
            val hashBytes = MessageDigest.getInstance("MD5").digest(name.toByteArray(Charsets.UTF_8))
            val hex = hashBytes.take(4).joinToString("") { "%02X".format(it) }
            savedId = db.upsertProduct(
                Product(
                    costcoCode = "STORE-$hex",
                    name = name,
                    brand = inferredBrand,
                    category = inferredCat,
                    subcategory = "매장현장입력",
                    storageType = "ambient",
                    sourceType = "store_manual",
                    costcoPrice = costcoPrice,
                    costcoRegularPrice = costcoPrice,
                    costcoOfflinePrice = costcoPrice,
                    offlinePriceSource = "manual",
                    imageUrl = matched.matchedImage,
                    weightKg = dec.specs.weightKg,
                    dimensionSumCm = dec.specs.dimensionSumCm,
                    filterStatus = dec.status,
                    filterCategory = dec.categoryCode,
                    excludeReason = dec.reason,
                    legalWarningLevel = legal.level,
                    legalWarningBadge = legal.badge,
                    legalWarningLaw = legal.law,
                    legalWarningMessage = legal.message,
                    naverLowestPrice = effNaver,
                    naverMedianPrice = if (matched.naverMedianPrice > 0) matched.naverMedianPrice else effNaver,
                    naverMatchConfidence = effConf,
                    naverMatchedTitle = matched.matchedTitle.ifBlank { name },
                    naverMatchedMall = matched.matchedMall.ifBlank { if (naverOverride != null) "직접입력" else "" },
                    naverMatchedUrl = matched.matchedUrl,
                    naverMatchedImage = matched.matchedImage,
                    naverTopMatches = matched.topMatches,
                    naverSource = if (naverOverride != null) "manual_override" else matched.naverSource,
                    daangnListingCount = dRes.daangnListingCount,
                    daangnExcludedUsedCount = dRes.daangnExcludedUsedCount,
                    daangnMinPrice = dRes.daangnMinPrice,
                    daangnMedianPrice = dRes.daangnMedianPrice,
                    daangnAvgPrice = dRes.daangnAvgPrice,
                    daangnTopListings = dRes.daangnTopListings,
                    daangnSearchUrl = dRes.daangnSearchUrl,
                    salePriceSource = margin.salePriceSource,
                    naverPurchaseCount = liq.naverPurchaseCount,
                    naverReviewCount = liq.naverReviewCount,
                    naverKeepCount = liq.naverKeepCount,
                    naverDemandScore = liq.naverDemandScore,
                    daangnTotalListings = liq.daangnTotalListings,
                    daangnRecent14dCount = liq.daangnRecent14dCount,
                    daangnDemandScore = liq.daangnDemandScore,
                    liquidityScore = liq.liquidityScore,
                    liquidityLabel = liq.liquidityLabel,
                    expectedSalePrice = margin.expectedSalePrice,
                    netProfit = margin.netProfit,
                    netMarginRate = margin.netMarginRate,
                    grossSpread = margin.grossSpread,
                    grade = margin.grade,
                    dealScore = margin.dealScore,
                )
            )
        }

        QuickCheckResult(
            name = name,
            brand = inferredBrand,
            category = inferredCat,
            filter = dec,
            legal = legal,
            naverLowestPrice = effNaver,
            naverMedianPrice = matched.naverMedianPrice,
            naverConfidence = effConf,
            naverSearchUrl = matched.searchUrl,
            naverTopMatches = matched.topMatches,
            daangnListingCount = dRes.daangnListingCount,
            daangnExcludedUsedCount = dRes.daangnExcludedUsedCount,
            daangnMinPrice = dRes.daangnMinPrice,
            daangnMedianPrice = dRes.daangnMedianPrice,
            daangnTopListings = dRes.daangnTopListings,
            daangnSearchUrl = dRes.daangnSearchUrl,
            liquidity = liq,
            margin = margin,
            savedProductId = savedId,
        )
    }

    suspend fun importBulkText(rawText: String): List<BulkImportItemResult> = withContext(Dispatchers.IO) {
        val parsed = CostcoParser.parseBulkCostcoText(rawText)
        if (parsed.isEmpty()) return@withContext emptyList()
        val settings = db.getSettings()
        val naverClient = NaverLiveClient(excludeOversea = settings.excludeOverseaNaver)
        val sem = Semaphore(4)
        coroutineScope {
            parsed.map { raw ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        val prod = evaluateAndMatchSingleItem(raw, settings, naverClient)
                        val id = db.upsertProduct(prod)
                        BulkImportItemResult(
                            id = id,
                            name = prod.name,
                            filterStatus = prod.filterStatus,
                            excludeReason = prod.excludeReason,
                            netProfit = prod.netProfit,
                            grade = prod.grade,
                        )
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun recalculateAll(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val settings = db.getSettings()
        val all = db.listProducts(filterStatus = "all", limit = 1000)
        var allowed = 0
        var excluded = 0
        for (prod in all) {
            val dec = EligibilityFilter.evaluateProductEligibility(
                name = prod.name,
                category = prod.category,
                subcategory = prod.subcategory,
                storageType = prod.storageType,
                weightKg = prod.weightKg,
                dimensionSumCm = prod.dimensionSumCm,
                description = prod.description,
                costcoUrl = prod.costcoUrl,
                settings = settings,
            )
            val finalStatus = if (prod.manualOverride == "allowed" || prod.manualOverride == "excluded") prod.manualOverride!! else dec.status
            if (finalStatus == "allowed") allowed++ else excluded++

            val legal = ComplianceEngine.evaluateLegalCompliance(
                name = prod.name,
                category = prod.category,
                subcategory = prod.subcategory,
                costcoUrl = prod.costcoUrl,
                description = prod.description,
            )
            val margin = MarginEngine.calculateMargin(
                costcoOnlinePrice = prod.costcoPrice,
                naverLowestPrice = prod.naverLowestPrice,
                costcoOfflinePrice = prod.costcoOfflinePrice,
                matchConfidence = prod.naverMatchConfidence,
                daangnMedianPrice = prod.daangnMedianPrice,
                daangnMinPrice = prod.daangnMinPrice,
                daangnListingCount = prod.daangnListingCount,
                settings = settings,
            )
            db.updateProduct(
                prod.copy(
                    filterStatus = finalStatus,
                    filterCategory = dec.categoryCode,
                    excludeReason = dec.reason,
                    legalWarningLevel = legal.level,
                    legalWarningBadge = legal.badge,
                    legalWarningLaw = legal.law,
                    legalWarningMessage = legal.message,
                    salePriceSource = margin.salePriceSource,
                    expectedSalePrice = margin.expectedSalePrice,
                    netProfit = margin.netProfit,
                    netMarginRate = margin.netMarginRate,
                    grossSpread = margin.grossSpread,
                    grade = margin.grade,
                    dealScore = margin.dealScore,
                )
            )
        }
        allowed to excluded
    }

    suspend fun toggleWatch(productId: Long): Product? = withContext(Dispatchers.IO) {
        val prod = db.getProduct(productId) ?: return@withContext null
        val updated = prod.copy(isWatched = !prod.isWatched)
        db.updateProduct(updated)
        updated
    }

    suspend fun allowManualOverride(productId: Long): Unit = withContext(Dispatchers.IO) {
        val prod = db.getProduct(productId) ?: return@withContext
        db.updateProduct(prod.copy(manualOverride = "allowed", filterStatus = "allowed"))
    }

    suspend fun updateProductPrices(productId: Long, offlinePrice: Int?, naverLowestPrice: Int?): Product? =
        withContext(Dispatchers.IO) {
            val prod = db.getProduct(productId) ?: return@withContext null
            val settings = db.getSettings()
            val newOffline = offlinePrice?.takeIf { it > 0 }
            val newNaver = naverLowestPrice?.takeIf { it > 0 } ?: prod.naverLowestPrice
            val margin = MarginEngine.calculateMargin(
                costcoOnlinePrice = prod.costcoPrice,
                naverLowestPrice = newNaver,
                costcoOfflinePrice = newOffline,
                matchConfidence = prod.naverMatchConfidence,
                daangnMedianPrice = prod.daangnMedianPrice,
                daangnMinPrice = prod.daangnMinPrice,
                daangnListingCount = prod.daangnListingCount,
                settings = settings,
            )
            val updated = prod.copy(
                costcoOfflinePrice = newOffline,
                offlinePriceSource = if (newOffline != null) "manual" else "",
                naverLowestPrice = newNaver,
                salePriceSource = margin.salePriceSource,
                expectedSalePrice = margin.expectedSalePrice,
                netProfit = margin.netProfit,
                netMarginRate = margin.netMarginRate,
                grossSpread = margin.grossSpread,
                grade = margin.grade,
                dealScore = margin.dealScore,
            )
            db.updateProduct(updated)
            updated
        }

    suspend fun testDirectScraping(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val settings = db.getSettings()
        NaverLiveClient(excludeOversea = settings.excludeOverseaNaver).testConnection()
    }

    suspend fun listProducts(
        filterStatus: String = "allowed",
        category: String = "",
        query: String = "",
        onlyOnSale: Boolean = false,
        onlyWatched: Boolean = false,
        minProfit: Int? = null,
        minLiquidity: Int? = null,
        onlyVerifiedStore: Boolean = true,
        onlyDaangnVerified: Boolean = true,
        hideProhibited: Boolean = false,
        excludeHff: Boolean = false,
        sort: String = "daangn_margin_desc",
    ): List<Product> = withContext(Dispatchers.IO) {
        db.listProducts(
            filterStatus = filterStatus,
            category = category,
            query = query,
            onlyOnSale = onlyOnSale,
            onlyWatched = onlyWatched,
            minProfit = minProfit,
            minLiquidity = minLiquidity,
            onlyVerifiedStore = onlyVerifiedStore,
            onlyDaangnVerified = onlyDaangnVerified,
            hideProhibited = hideProhibited,
            excludeHff = excludeHff,
            sort = sort,
            limit = 220,
        )
    }

    suspend fun getSummaryStats(onlyVerifiedStore: Boolean, onlyDaangnVerified: Boolean): SummaryStats =
        withContext(Dispatchers.IO) { db.getSummaryStats(onlyVerifiedStore, onlyDaangnVerified) }

    suspend fun listSyncLogs(): List<SyncLogEntry> = withContext(Dispatchers.IO) { db.listSyncLogs() }
    suspend fun listLedger(): Pair<LedgerSummary, List<LedgerEntry>> = withContext(Dispatchers.IO) { db.listLedger() }
    suspend fun addLedger(entry: LedgerEntry): Long = withContext(Dispatchers.IO) { db.addLedger(entry) }
    suspend fun markLedgerSold(id: Long, price: Int): Unit = withContext(Dispatchers.IO) { db.markLedgerSold(id, price) }
    suspend fun deleteLedger(id: Long): Unit = withContext(Dispatchers.IO) { db.deleteLedger(id) }
}
