package com.costcomargin.hunter.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.costcomargin.hunter.data.MarginRepository
import com.costcomargin.hunter.data.NativePhotoHelper
import com.costcomargin.hunter.engine.AppSettings
import com.costcomargin.hunter.engine.BulkImportItemResult
import com.costcomargin.hunter.engine.LedgerEntry
import com.costcomargin.hunter.engine.LedgerSummary
import com.costcomargin.hunter.engine.MarginEngine
import com.costcomargin.hunter.engine.Product
import com.costcomargin.hunter.engine.QuickCheckResult
import com.costcomargin.hunter.engine.SummaryStats
import com.costcomargin.hunter.engine.SyncLogEntry
import com.costcomargin.hunter.engine.SyncProgress
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class MainTab(val label: String) {
    DEALS("꿀매탐색"),
    CALC("현장계산"),
    SYNC("자동수집"),
    LEDGER("찜·장부"),
    SETTINGS("설정·검수"),
}

enum class SortOption(val key: String, val label: String) {
    DAANGN_MARGIN("daangn_margin_desc", "🥕 당근거래×마진율순"),
    DAANGN_ONLY("daangn_desc", "🥕 당근 거래점수순"),
    LIQUIDITY("liquidity_desc", "⚡ 종합 회전율순"),
    PROFIT("profit_desc", "💰 순이익 높은순"),
    MARGIN("margin_desc", "📈 마진율(%)순"),
    SPREAD("spread_desc", "🟢 네이버 차익큰순"),
    PRICE_ASC("price_asc", "🏷️ 실제매장가 저가순"),
}

data class PreparedPhoto(
    val file: File,
    val label: String,
)

data class MainUiState(
    val activeTab: MainTab = MainTab.DEALS,
    val settings: AppSettings = AppSettings(),
    val summary: SummaryStats = SummaryStats(),
    val deals: List<Product> = emptyList(),
    val watchedDeals: List<Product> = emptyList(),
    val excludedProducts: List<Product> = emptyList(),
    val searchQuery: String = "",
    val selectedCategory: String = "전체",
    val sortOption: SortOption = SortOption.DAANGN_MARGIN,
    val minProfit: Int? = 1,
    val minLiquidity: Int = 40,
    val onlyDaangnVerified: Boolean = true,
    val onlyOnSale: Boolean = false,
    val hideProhibited: Boolean = false,
    val excludeHff: Boolean = false,
    val selectedProduct: Product? = null,
    val preparedPhotos: List<PreparedPhoto> = emptyList(),
    val addPhotoBadge: Boolean = false,
    val isWorkingPhoto: Boolean = false,
    val quickCheckLoading: Boolean = false,
    val quickCheckResult: QuickCheckResult? = null,
    val bulkImportLoading: Boolean = false,
    val bulkImportResults: List<BulkImportItemResult> = emptyList(),
    val syncLogs: List<SyncLogEntry> = emptyList(),
    val ledgerSummary: LedgerSummary = LedgerSummary(),
    val ledgerItems: List<LedgerEntry> = emptyList(),
    val isLoadingInitial: Boolean = true,
    val isAutoSyncingServer: Boolean = false,
    val autoRelaxNotice: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = MarginRepository(application)
    private val appContext get() = getApplication<Application>()

    private val _ui = MutableStateFlow(MainUiState())
    val ui: StateFlow<MainUiState> = _ui.asStateFlow()

    val syncProgress: StateFlow<SyncProgress> = repo.syncProgress

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            repo.ensureSeeded()
            val s = repo.db.getSettings()
            _ui.update {
                it.copy(
                    settings = s,
                    minLiquidity = s.minLiquidityScore,
                    onlyDaangnVerified = s.onlyDaangnVerified,
                    hideProhibited = s.hideProhibitedLegal,
                    excludeHff = s.excludeHealthSupplements,
                    isLoadingInitial = false,
                )
            }
            refreshSummaryAndDeals()
            autoSyncFromServer(force = false)
        }
    }

    fun onAppForeground() {
        if (!_ui.value.isLoadingInitial && !_ui.value.isAutoSyncingServer) {
            viewModelScope.launch {
                autoSyncFromServer(force = false)
            }
        }
    }

    private suspend fun autoSyncFromServer(force: Boolean) {
        if (!force && !repo.shouldAutoSyncFromServer()) return
        _ui.update { it.copy(isAutoSyncingServer = true) }
        val res = repo.syncLatestSnapshotFromServer(silent = !force)
        _ui.update { it.copy(isAutoSyncingServer = false, syncLogs = repo.listSyncLogs()) }
        if (res.isSuccess) {
            refreshSummaryAndDeals()
            if (force) {
                toast(res.getOrNull() ?: "☁️ 서버 최신 시세를 반영했습니다")
            }
        } else if (force) {
            toast(res.exceptionOrNull()?.message ?: "서버 동기화에 실패했습니다")
        }
    }

    private fun toast(msg: String) {
        _toasts.tryEmit(msg)
    }

    fun switchTab(tab: MainTab) {
        _ui.update { it.copy(activeTab = tab) }
        viewModelScope.launch {
            when (tab) {
                MainTab.DEALS -> refreshSummaryAndDeals()
                MainTab.SYNC -> _ui.update { it.copy(syncLogs = repo.listSyncLogs()) }
                MainTab.LEDGER -> refreshLedgerAndWatched()
                MainTab.SETTINGS -> refreshExcluded()
                MainTab.CALC -> Unit
            }
        }
    }

    fun refreshSummaryAndDeals() {
        viewModelScope.launch {
            val st = _ui.value
            var effDaangn = st.onlyDaangnVerified
            var effLiq = st.minLiquidity
            var notice: String? = null

            var deals = repo.listProducts(
                filterStatus = "allowed",
                category = st.selectedCategory,
                query = st.searchQuery,
                onlyOnSale = st.onlyOnSale,
                minProfit = st.minProfit,
                minLiquidity = effLiq.takeIf { it > 0 },
                onlyVerifiedStore = true,
                onlyDaangnVerified = effDaangn,
                hideProhibited = st.hideProhibited,
                excludeHff = st.excludeHff,
                sort = st.sortOption.key,
            )

            if (deals.isEmpty() && st.searchQuery.isBlank() && st.selectedCategory == "전체" && !st.onlyOnSale) {
                if (effDaangn) {
                    val noDaangn = repo.listProducts(
                        filterStatus = "allowed",
                        minProfit = st.minProfit,
                        minLiquidity = effLiq.takeIf { it > 0 },
                        onlyVerifiedStore = true,
                        onlyDaangnVerified = false,
                        hideProhibited = st.hideProhibited,
                        excludeHff = st.excludeHff,
                        sort = st.sortOption.key,
                    )
                    if (noDaangn.isNotEmpty()) {
                        effDaangn = false
                        deals = noDaangn
                        notice = "당근 실매물 확인 상품이 0건이어서 실제매장가·네이버 수익 상품을 자동 표시했습니다."
                    }
                }
                if (deals.isEmpty() && effLiq > 0) {
                    val relaxedLiq = repo.listProducts(
                        filterStatus = "allowed",
                        minProfit = st.minProfit,
                        minLiquidity = null,
                        onlyVerifiedStore = true,
                        onlyDaangnVerified = effDaangn,
                        hideProhibited = st.hideProhibited,
                        excludeHff = st.excludeHff,
                        sort = st.sortOption.key,
                    )
                    if (relaxedLiq.isNotEmpty()) {
                        effLiq = 0
                        deals = relaxedLiq
                        notice = "거래점수 ${st.minLiquidity}점↑ 상품이 없어 전체 실제매장가 수익 상품을 표시합니다."
                    }
                }
            }

            val summary = repo.getSummaryStats(
                onlyVerifiedStore = true,
                onlyDaangnVerified = effDaangn,
            )
            _ui.update {
                it.copy(
                    onlyDaangnVerified = effDaangn,
                    minLiquidity = effLiq,
                    autoRelaxNotice = notice,
                    summary = summary,
                    deals = deals,
                )
            }
        }
    }

    fun updateSearch(q: String) {
        _ui.update { it.copy(searchQuery = q) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(200)
            refreshSummaryAndDeals()
        }
    }

    fun selectCategory(cat: String) {
        _ui.update { it.copy(selectedCategory = cat) }
        refreshSummaryAndDeals()
    }

    fun selectSort(opt: SortOption) {
        _ui.update { it.copy(sortOption = opt) }
        refreshSummaryAndDeals()
    }

    fun selectMinProfit(minP: Int?) {
        _ui.update { it.copy(minProfit = minP) }
        refreshSummaryAndDeals()
    }

    fun selectMinLiquidity(score: Int) {
        _ui.update { it.copy(minLiquidity = score) }
        viewModelScope.launch {
            val next = _ui.value.settings.copy(minLiquidityScore = score)
            repo.db.saveSettings(next)
            _ui.update { it.copy(settings = next) }
            refreshSummaryAndDeals()
        }
    }

    fun toggleOnlyDaangnVerified() {
        val nextVal = !_ui.value.onlyDaangnVerified
        _ui.update { it.copy(onlyDaangnVerified = nextVal) }
        viewModelScope.launch {
            val next = _ui.value.settings.copy(onlyDaangnVerified = nextVal)
            repo.db.saveSettings(next)
            _ui.update { it.copy(settings = next) }
            toast(if (nextVal) "🥕 실제 당근 거래금액 확인 상품만 표시합니다" else "네이버 추정 상품도 함께 표시합니다")
            refreshSummaryAndDeals()
        }
    }

    fun toggleOnlyOnSale() {
        _ui.update { it.copy(onlyOnSale = !it.onlyOnSale) }
        refreshSummaryAndDeals()
    }

    fun toggleHideProhibited() {
        val nextVal = !_ui.value.hideProhibited
        _ui.update { it.copy(hideProhibited = nextVal) }
        viewModelScope.launch {
            val next = _ui.value.settings.copy(hideProhibitedLegal = nextVal)
            repo.db.saveSettings(next)
            _ui.update { it.copy(settings = next) }
            refreshSummaryAndDeals()
        }
    }

    fun toggleExcludeHff() {
        val nextVal = !_ui.value.excludeHff
        _ui.update { it.copy(excludeHff = nextVal) }
        viewModelScope.launch {
            val next = _ui.value.settings.copy(excludeHealthSupplements = nextVal)
            repo.db.saveSettings(next)
            _ui.update { it.copy(settings = next) }
            toast(if (nextVal) "💊 건강기능식품을 목록에서 제외했습니다" else "건강기능식품이 다시 표시됩니다")
            refreshSummaryAndDeals()
        }
    }

    fun toggleTradeModeOneTap() {
        viewModelScope.launch {
            val cur = _ui.value.settings
            val isDirect = cur.tradeMode == "direct"
            val next = if (isDirect) {
                cur.copy(
                    tradeMode = "parcel",
                    sizeFilterMode = "parcel",
                    shippingCost = 3500,
                    platformFeeRate = 0.035,
                )
            } else {
                cur.copy(
                    tradeMode = "direct",
                    sizeFilterMode = "direct",
                    shippingCost = 0,
                    platformFeeRate = 0.0,
                )
            }
            repo.db.saveSettings(next)
            repo.recalculateAll()
            _ui.update { it.copy(settings = next) }
            toast(if (isDirect) "📦 택배 거래 모드 (배송비 3,500원 · 5kg)" else "🥕 당근 직거래 모드 (배송비 0원 · 8kg)")
            refreshSummaryAndDeals()
        }
    }

    // ---------- Product Modal & Native Photo Helper ----------
    fun openProduct(product: Product) {
        _ui.update { it.copy(selectedProduct = product, preparedPhotos = emptyList()) }
    }

    fun openProductById(pid: Long) {
        viewModelScope.launch {
            val prod = repo.db.getProduct(pid)
            if (prod != null) openProduct(prod)
        }
    }

    fun closeProduct() {
        _ui.update { it.copy(selectedProduct = null, preparedPhotos = emptyList()) }
    }

    fun copyTextWithToast(label: String, text: String) {
        NativePhotoHelper.copyToClipboard(appContext, label, text)
        toast("📋 '${label}'이(가) 클립보드에 복사되었습니다!")
    }

    fun toggleAddPhotoBadge(checked: Boolean) {
        _ui.update { it.copy(addPhotoBadge = checked) }
    }

    fun toggleWatch(productId: Long) {
        viewModelScope.launch {
            val updated = repo.toggleWatch(productId) ?: return@launch
            toast(if (updated.isWatched) "⭐ 찜 목록에 추가했습니다" else "찜 해제했습니다")
            if (_ui.value.selectedProduct?.id == productId) {
                _ui.update { it.copy(selectedProduct = updated) }
            }
            refreshSummaryAndDeals()
            refreshLedgerAndWatched()
        }
    }

    fun saveCorrectedPrices(productId: Long, offlinePrice: Int?, naverPrice: Int?) {
        viewModelScope.launch {
            val updated = repo.updateProductPrices(productId, offlinePrice, naverPrice) ?: return@launch
            _ui.update { it.copy(selectedProduct = updated) }
            toast("💾 수정 가격이 반영되어 순이익이 재계산되었습니다")
            refreshSummaryAndDeals()
        }
    }

    fun buildKarrotPost(product: Product, customSalePrice: Int? = null): String {
        val s = _ui.value.settings
        return MarginEngine.generateKarrotPost(
            productName = product.name,
            expectedSalePrice = customSalePrice ?: product.expectedSalePrice,
            naverLowestPrice = product.naverLowestPrice,
            location = s.karrotLocation,
            tradeMode = s.tradeMode,
        ).fullText
    }

    fun saveRemotePhotoToGallery(product: Product, imageUrl: String, label: String) {
        viewModelScope.launch {
            _ui.update { it.copy(isWorkingPhoto = true) }
            val fileBase = NativePhotoHelper.sanitizeFileBase(product.name)
            val file = NativePhotoHelper.downloadRemoteUrlAsSquareCacheFile(
                context = appContext,
                imageUrl = imageUrl,
                fileName = "${fileBase}_${System.currentTimeMillis()}.jpg",
                addBadge = _ui.value.addPhotoBadge,
            )
            val saved = if (file != null) NativePhotoHelper.saveFileToGallery(appContext, file) else false
            _ui.update { it.copy(isWorkingPhoto = false) }
            toast(if (saved) "📥 '$label' 1:1 정사각형 사진이 갤러리에 저장되었습니다!" else "사진 저장에 실패했습니다")
        }
    }

    fun handleLocalCapturedUris(product: Product, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _ui.update { it.copy(isWorkingPhoto = true) }
            val fileBase = NativePhotoHelper.sanitizeFileBase(product.name)
            val added = mutableListOf<PreparedPhoto>()
            for ((idx, uri) in uris.withIndex()) {
                val f = NativePhotoHelper.prepareLocalUriAsSquareCacheFile(
                    context = appContext,
                    uri = uri,
                    fileName = "${fileBase}_real_${System.currentTimeMillis()}_${idx + 1}.jpg",
                    addBadge = _ui.value.addPhotoBadge,
                )
                if (f != null) {
                    added.add(PreparedPhoto(f, "실물 ${(_ui.value.preparedPhotos.size + added.size + 1)}"))
                }
            }
            _ui.update {
                it.copy(
                    preparedPhotos = it.preparedPhotos + added,
                    isWorkingPhoto = false,
                )
            }
            if (added.isNotEmpty()) {
                toast("📸 당근용 1:1 실물 사진 ${added.size}장 준비 완료!")
            }
        }
    }

    fun removePreparedPhoto(idx: Int) {
        _ui.update {
            val mutable = it.preparedPhotos.toMutableList()
            if (idx in mutable.indices) mutable.removeAt(idx)
            it.copy(preparedPhotos = mutable)
        }
    }

    fun shareToDaangn(product: Product, customSalePrice: Int, selectedRefUrl: String?) {
        viewModelScope.launch {
            _ui.update { it.copy(isWorkingPhoto = true) }
            val postText = buildKarrotPost(product, customSalePrice)
            var files = _ui.value.preparedPhotos.map { it.file }

            if (files.isEmpty() && !selectedRefUrl.isNullOrBlank()) {
                val fileBase = NativePhotoHelper.sanitizeFileBase(product.name)
                val f = NativePhotoHelper.downloadRemoteUrlAsSquareCacheFile(
                    context = appContext,
                    imageUrl = selectedRefUrl,
                    fileName = "${fileBase}_share.jpg",
                    addBadge = _ui.value.addPhotoBadge,
                )
                if (f != null) files = listOf(f)
            }
            _ui.update { it.copy(isWorkingPhoto = false) }

            if (files.isEmpty()) {
                NativePhotoHelper.copyToClipboard(appContext, "당근 판매글", postText)
                NativePhotoHelper.openDaangnAppOrWeb(appContext)
                toast("📋 판매글 복사 완료! 당근 앱을 엽니다")
            } else {
                val ok = NativePhotoHelper.sharePhotosAndTextToDaangn(
                    context = appContext,
                    files = files,
                    fullText = postText,
                    preferDaangnDirect = true,
                )
                toast(if (ok) "🥕 판매글 복사 완료! 당근에서 붙여넣기 하세요" else "공유 앱을 찾을 수 없습니다")
            }
        }
    }

    fun saveAllPreparedToGallery() {
        val photos = _ui.value.preparedPhotos
        if (photos.isEmpty()) return
        viewModelScope.launch {
            var okCnt = 0
            for (p in photos) {
                if (NativePhotoHelper.saveFileToGallery(appContext, p.file)) okCnt++
            }
            toast("📥 1:1 실물 사진 ${okCnt}장을 갤러리에 저장했습니다!")
        }
    }

    // ---------- Sync, Quick Check, Bulk Import ----------
    fun runDirectLiveSync(refreshOnly: Boolean = false) {
        viewModelScope.launch {
            val msg = repo.runDirectLiveSync(refreshPricesOnly = refreshOnly)
            toast(msg)
            _ui.update { it.copy(syncLogs = repo.listSyncLogs()) }
            refreshSummaryAndDeals()
        }
    }

    fun runGitHubSnapshotSync() {
        viewModelScope.launch {
            autoSyncFromServer(force = true)
        }
    }

    fun runRemoteServerScrape() {
        viewModelScope.launch {
            val msg = repo.triggerRemoteServerScrapeAndSync()
            toast(msg)
            _ui.update { it.copy(syncLogs = repo.listSyncLogs()) }
            refreshSummaryAndDeals()
        }
    }

    fun runQuickCheck(name: String, costcoPrice: Int, naverOverride: Int?, saveToDb: Boolean) {
        if (name.isBlank() || costcoPrice <= 0) {
            toast("상품명과 코스트코 가격을 입력하세요")
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(quickCheckLoading = true) }
            val res = repo.evaluateQuickCheck(name.trim(), costcoPrice, naverOverride, saveToDb)
            _ui.update { it.copy(quickCheckLoading = false, quickCheckResult = res) }
            if (res.savedProductId != null) {
                toast("⚡ 실시간 계산 완료 · 탐색 목록에 저장됨")
                refreshSummaryAndDeals()
            } else {
                toast("⚡ 실시간 계산 완료")
            }
        }
    }

    fun runBulkImport(rawText: String) {
        if (rawText.isBlank()) return
        viewModelScope.launch {
            _ui.update { it.copy(bulkImportLoading = true) }
            val items = repo.importBulkText(rawText)
            _ui.update {
                it.copy(
                    bulkImportLoading = false,
                    bulkImportResults = items,
                    syncLogs = repo.listSyncLogs(),
                )
            }
            toast("🚀 일괄 매칭 ${items.size}건 완료!")
            refreshSummaryAndDeals()
        }
    }

    // ---------- Ledger & Watched ----------
    fun refreshLedgerAndWatched() {
        viewModelScope.launch {
            val watched = repo.listProducts(filterStatus = "allowed", onlyWatched = true, onlyVerifiedStore = false, onlyDaangnVerified = false, sort = "profit_desc")
            val (lSum, lItems) = repo.listLedger()
            _ui.update { it.copy(watchedDeals = watched, ledgerSummary = lSum, ledgerItems = lItems) }
        }
    }

    fun addLedgerEntry(name: String, buyPrice: Int, targetPrice: Int, qty: Int, channel: String, productId: Long? = null) {
        viewModelScope.launch {
            val s = _ui.value.settings
            repo.addLedger(
                LedgerEntry(
                    productId = productId,
                    productName = name,
                    buyPrice = buyPrice,
                    targetSellPrice = targetPrice,
                    shippingCost = s.shippingCost,
                    quantity = qty,
                    channel = channel,
                )
            )
            toast("📒 매입·판매 장부에 등록되었습니다")
            refreshLedgerAndWatched()
        }
    }

    fun markLedgerSold(id: Long, actualPrice: Int) {
        viewModelScope.launch {
            repo.markLedgerSold(id, actualPrice)
            toast("🎉 판매 완료 처리되었습니다!")
            refreshLedgerAndWatched()
        }
    }

    fun deleteLedger(id: Long) {
        viewModelScope.launch {
            repo.deleteLedger(id)
            toast("장부 항목을 삭제했습니다")
            refreshLedgerAndWatched()
        }
    }

    // ---------- Settings & Excluded Audit ----------
    fun refreshExcluded() {
        viewModelScope.launch {
            val excl = repo.listProducts(
                filterStatus = "excluded",
                onlyVerifiedStore = false,
                onlyDaangnVerified = false,
                sort = "updated_desc",
            )
            _ui.update { it.copy(excludedProducts = excl) }
        }
    }

    fun allowManualOverride(productId: Long) {
        viewModelScope.launch {
            repo.allowManualOverride(productId)
            toast("✅ 수동으로 리셀 허용 목록에 복원했습니다")
            refreshExcluded()
            refreshSummaryAndDeals()
        }
    }

    fun saveSettingsAndRecalculate(newSettings: AppSettings) {
        viewModelScope.launch {
            val saved = repo.db.saveSettings(newSettings)
            val (a, e) = repo.recalculateAll()
            _ui.update {
                it.copy(
                    settings = saved,
                    minLiquidity = saved.minLiquidityScore,
                    onlyDaangnVerified = saved.onlyDaangnVerified,
                    hideProhibited = saved.hideProhibitedLegal,
                    excludeHff = saved.excludeHealthSupplements,
                )
            }
            toast("💾 설정 저장 완료! (통과 $a · 제외 $e)")
            refreshExcluded()
            refreshSummaryAndDeals()
        }
    }

    fun testScraperConnection(onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            val (ok, msg) = repo.testDirectScraping()
            onResult(ok, msg)
        }
    }
}
