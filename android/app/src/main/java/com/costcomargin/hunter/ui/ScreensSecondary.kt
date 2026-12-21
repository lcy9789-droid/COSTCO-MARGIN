package com.costcomargin.hunter.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.costcomargin.hunter.data.NativePhotoHelper
import com.costcomargin.hunter.engine.AppSettings
import com.costcomargin.hunter.engine.Product
import com.costcomargin.hunter.engine.QuickCheckResult
import com.costcomargin.hunter.engine.SyncProgress
import kotlin.math.roundToInt

// ================= TAB 2: 매장 현장 계산기 =================
@Composable
fun QuickCalcScreen(
    ui: MainUiState,
    onRunQuickCheck: (String, Int, Int?, Boolean) -> Unit,
    onOpenSavedProduct: (Long) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var costcoPrice by remember { mutableStateOf("") }
    var naverOverride by remember { mutableStateOf("") }
    var saveToDb by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("🧮 코스트코 현장 마진 계산기", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                Text(
                    "매장에서 본 상품명과 가격표 금액을 넣으면 신선·부피·법령 필터 + 네이버·당근 실거래 시세를 폰에서 직접 즉시 계산합니다.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        "오쏘몰 이뮨 멀티비타민 30일분" to 79900,
                        "타이레놀 500mg 일반의약품" to 9900,
                        "노르웨이 생연어 필렛 1.5kg" to 46900,
                        "커클랜드 바스 티슈 30롤 화장지" to 24990,
                    ).forEach { (sampleName, samplePrice) ->
                        OutlinedButton(
                            onClick = {
                                name = sampleName
                                costcoPrice = samplePrice.toString()
                                naverOverride = ""
                                onRunQuickCheck(sampleName, samplePrice, null, saveToDb)
                            },
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                        ) {
                            Text(sampleName.take(10), fontSize = 11.sp)
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("코스트코 상품명 (용량/개수 포함)") },
                    placeholder = { Text("예: 에스트라 아토베리어 365 크림 100ml x 2개") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = costcoPrice,
                        onValueChange = { costcoPrice = it.filter(Char::isDigit) },
                        label = { Text("매장 가격 (원)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = naverOverride,
                        onValueChange = { naverOverride = it.filter(Char::isDigit) },
                        label = { Text("네이버 최저가(선택)") },
                        placeholder = { Text("자동검색") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { saveToDb = !saveToDb }) {
                    Checkbox(checked = saveToDb, onCheckedChange = { saveToDb = it })
                    Text("계산 후 꿀매 탐색 목록에 자동 저장", fontSize = 13.sp)
                }

                Button(
                    onClick = { onRunQuickCheck(name, costcoPrice.toIntOrNull() ?: 0, naverOverride.toIntOrNull(), saveToDb) },
                    enabled = !ui.quickCheckLoading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (ui.quickCheckLoading) "폰에서 직접 검색·분석 중..." else "⚡ 필터 검사 & 당근·네이버 즉시 계산")
                }
            }
        }

        ui.quickCheckResult?.let { res ->
            QuickCheckResultCard(res = res, onOpenSavedProduct = onOpenSavedProduct)
        }
    }
}

@Composable
private fun QuickCheckResultCard(res: QuickCheckResult, onOpenSavedProduct: (Long) -> Unit) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (!res.filter.allowed) BrandColors.DangerSoft else MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(
            1.dp,
            if (!res.filter.allowed) BrandColors.DangerRed.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (res.legal.level == "PROHIBITED" || res.legal.level == "CAUTION") {
                val isProh = res.legal.level == "PROHIBITED"
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isProh) Color(0xFFFFD6D6) else BrandColors.AmberBg,
                    border = BorderStroke(1.dp, if (isProh) BrandColors.DangerRed else BrandColors.AmberBorder),
                ) {
                    Text(
                        "${res.legal.badge} (${res.legal.law}): ${res.legal.message}",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isProh) BrandColors.DangerRed else BrandColors.AmberCaution,
                        modifier = Modifier.padding(9.dp),
                    )
                }
            }

            if (!res.filter.allowed) {
                SmallPillBadge("⛔ 리셀 제외 대상 (${res.filter.categoryCode})", BrandColors.DangerRed, Color.White)
                Text(res.name, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                Text("제외 사유: ${res.filter.reason}", color = BrandColors.DangerRed, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallPillBadge(gradeBadgeLabel(res.margin.grade), BrandColors.DaangnOrange, Color.White)
                    SmallPillBadge("✅ 신선·부피 통과", BrandColors.NaverSoft, Color(0xFF0A7D38))
                    if (res.liquidity.liquidityScore > 0) {
                        SmallPillBadge("${res.liquidity.liquidityLabel} ${res.liquidity.liquidityScore}점", Color(0xFFDBEAFE), Color(0xFF1D4ED8))
                    }
                }
                Text(res.name, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DemandMiniGauge(
                        modifier = Modifier.weight(1f),
                        title = "🟢 네이버 거래",
                        score = res.liquidity.naverDemandScore,
                        sub = "구매 ${compactCount(res.liquidity.naverPurchaseCount)} · 리뷰 ${compactCount(res.liquidity.naverReviewCount)}",
                        color = BrandColors.NaverGreen,
                    )
                    DemandMiniGauge(
                        modifier = Modifier.weight(1f),
                        title = "🥕 당근 거래",
                        score = res.liquidity.daangnDemandScore,
                        sub = "새상품 ${res.daangnListingCount}건 · 최저 ${if (res.daangnMinPrice > 0) formatWon(res.daangnMinPrice) else "없음"}",
                        color = BrandColors.DaangnOrange,
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("코스트코 매장가", fontSize = 10.5.sp)
                        Text(formatWon(res.margin.effectiveCostcoPrice), fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("네이버 최저가", fontSize = 10.5.sp)
                        Text(
                            if (res.naverLowestPrice > 0) formatWon(res.naverLowestPrice) else "미매칭",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.5.sp,
                            color = BrandColors.NaverGreen,
                        )
                    }
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text("당근 예상순익", fontSize = 10.5.sp)
                        Text(
                            formatSignedWon(res.margin.netProfit),
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.5.sp,
                            color = if (res.margin.netProfit > 0) BrandColors.DaangnOrange else BrandColors.DangerRed,
                        )
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { NativePhotoHelper.openExternalUrl(context, res.naverSearchUrl) }, modifier = Modifier.weight(1f)) {
                        Text("🟢 네이버 ↗", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { NativePhotoHelper.openExternalUrl(context, res.daangnSearchUrl) }, modifier = Modifier.weight(1f)) {
                        Text("🥕 당근 ↗", fontSize = 12.sp)
                    }
                }
                res.savedProductId?.let { pid ->
                    Button(onClick = { onOpenSavedProduct(pid) }, modifier = Modifier.fillMaxWidth()) {
                        Text("📸 상세 · 사진/글 당근 등록하기")
                    }
                }
            }
        }
    }
}

// ================= TAB 3: 실시간 수집 & 일괄 등록 =================
@Composable
fun SyncScreen(
    ui: MainUiState,
    sync: SyncProgress,
    onRunFullLiveSync: () -> Unit,
    onRefreshPricesOnly: () -> Unit,
    onRunGitHubSnapshotSync: () -> Unit,
    onRequestServerScrape: () -> Unit,
    onRunBulkImport: (String) -> Unit,
) {
    var bulkText by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (sync.running) {
            item { SyncProgressCard(sync) }
        }

        item {
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("☁️ 서버 자동 연동 · 1초 불러오기", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                    Text(
                        "서버가 매시간 코스트코·주간코코 실제 매장가·네이버·당근 시세를 미리 수집해 두며, 앱을 켜면 폰이 크롤링하지 않고 서버에서 바로 불러옵니다.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onRunGitHubSnapshotSync,
                        enabled = !sync.running && !ui.isAutoSyncingServer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (ui.isAutoSyncingServer) "서버에서 불러오는 중..." else "🔄 서버 최신 시세 지금 불러오기")
                    }
                    if (ui.settings.serverUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = onRequestServerScrape,
                            enabled = !sync.running,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("🖥️ 내 백엔드 서버에 즉시 재수집 요청", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("📱 폰에서 직접 파싱 (선택·현장 보조)", fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                    Text(
                        "서버 연결 없이 급히 폰 자체에서 다시 긁고 싶을 때만 사용하세요.",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRunFullLiveSync, enabled = !sync.running, modifier = Modifier.weight(1f)) {
                            Text("전체 직접수집", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = onRefreshPricesOnly, enabled = !sync.running, modifier = Modifier.weight(1f)) {
                            Text("시세만 재파싱", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("📥 할인 리스트 일괄 매칭", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                        TextButton(onClick = {
                            bulkText = "브리타 막스트라 프로 필터 6개입, 34900\n센트룸 멀티구미 160정 27,900원\n미국산 프라임 소고기 척아이롤 49,900원\n삼성 65인치 QLED TV 1,199,000원"
                        }) { Text("예시 채우기", fontSize = 12.sp) }
                    }
                    OutlinedTextField(
                        value = bulkText,
                        onValueChange = { bulkText = it },
                        minLines = 4,
                        placeholder = { Text("한 줄에 하나씩 '상품명, 가격' 또는 '상품명 29,900원'", fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { onRunBulkImport(bulkText) },
                        enabled = !ui.bulkImportLoading && bulkText.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (ui.bulkImportLoading) "매칭 중..." else "🚀 일괄 필터링 & 네이버·당근 매칭 실행")
                    }
                    if (ui.bulkImportResults.isNotEmpty()) {
                        ui.bulkImportResults.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(item.name, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Text(
                                    if (item.filterStatus == "allowed") "${item.grade}급 ${formatSignedWon(item.netProfit)}" else "제외됨",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (item.filterStatus == "allowed") BrandColors.DaangnOrange else BrandColors.DangerRed,
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Text("🕒 최근 동기화 기록", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        }
        items(ui.syncLogs) { log ->
            Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        SmallPillBadge(log.source, BrandColors.NaverSoft, Color(0xFF0A7D38))
                        Text(log.finishedAt.take(16).replace("T", " "), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(log.message, fontSize = 12.sp)
                }
            }
        }
    }
}

// ================= TAB 4: 찜 & 매입·판매 장부 =================
@Composable
fun LedgerScreen(
    ui: MainUiState,
    onOpenProduct: (Product) -> Unit,
    onToggleWatch: (Long) -> Unit,
    onAddLedger: (String, Int, Int, Int, String) -> Unit,
    onMarkSold: (Long, Int) -> Unit,
    onDeleteLedger: (Long) -> Unit,
) {
    var subTab by remember { mutableIntStateOf(0) }
    var showAddForm by remember { mutableStateOf(false) }
    var soldTargetId by remember { mutableStateOf<Long?>(null) }
    var soldPriceInput by remember { mutableStateOf("") }

    if (soldTargetId != null) {
        AlertDialog(
            onDismissRequest = { soldTargetId = null },
            title = { Text("판매 완료 금액 입력") },
            text = {
                OutlinedTextField(
                    value = soldPriceInput,
                    onValueChange = { soldPriceInput = it.filter(Char::isDigit) },
                    label = { Text("실제 판매가 (원)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(onClick = {
                    val p = soldPriceInput.toIntOrNull()
                    if (p != null && p > 0) {
                        onMarkSold(soldTargetId!!, p)
                        soldTargetId = null
                    }
                }) { Text("완료 처리") }
            },
            dismissButton = { TextButton(onClick = { soldTargetId = null }) { Text("취소") } },
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = subTab) {
            Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("⭐ 찜한 꿀매 (${ui.watchedDeals.size})") })
            Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("📒 매입·판매 장부") })
        }

        if (subTab == 0) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (ui.watchedDeals.isEmpty()) {
                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                "아직 찜한 상품이 없습니다.\n꿀매 탐색에서 ★ 버튼을 눌러 저장해 보세요.",
                                modifier = Modifier.padding(24.dp),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(ui.watchedDeals, key = { it.id }) { p ->
                        DealProductCard(product = p, onClick = { onOpenProduct(p) }, onToggleWatch = { onToggleWatch(p.id) })
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LedgerKpiBox(Modifier.weight(1f), "실현 순익", formatSignedWon(ui.ledgerSummary.realizedProfit), "완료 ${ui.ledgerSummary.soldCount}건", BrandColors.NaverGreen)
                        LedgerKpiBox(Modifier.weight(1f), "재고 투자", formatWon(ui.ledgerSummary.inventoryInvested), "보유 ${ui.ledgerSummary.stockedCount}건", MaterialTheme.colorScheme.onSurface)
                        LedgerKpiBox(Modifier.weight(1f), "예상 수익", formatSignedWon(ui.ledgerSummary.expectedInventoryProfit), "목표가 기준", BrandColors.DaangnOrange)
                    }
                }

                item {
                    Card(shape = RoundedCornerShape(14.dp)) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("➕ 매입 내역 직접 추가", fontWeight = FontWeight.Bold)
                                TextButton(onClick = { showAddForm = !showAddForm }) { Text(if (showAddForm) "닫기" else "열기") }
                            }
                            if (showAddForm) {
                                var pName by remember { mutableStateOf("") }
                                var buyP by remember { mutableStateOf("") }
                                var targetP by remember { mutableStateOf("") }
                                var qty by remember { mutableStateOf("1") }
                                var channel by remember { mutableStateOf("당근 직거래") }
                                OutlinedTextField(value = pName, onValueChange = { pName = it }, label = { Text("상품명") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(value = buyP, onValueChange = { buyP = it.filter(Char::isDigit) }, label = { Text("매입가") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                                    OutlinedTextField(value = targetP, onValueChange = { targetP = it.filter(Char::isDigit) }, label = { Text("목표판매가") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(value = qty, onValueChange = { qty = it.filter(Char::isDigit) }, label = { Text("수량") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                                    OutlinedTextField(value = channel, onValueChange = { channel = it }, label = { Text("채널") }, modifier = Modifier.weight(1f))
                                }
                                Button(
                                    onClick = {
                                        val b = buyP.toIntOrNull() ?: 0
                                        if (pName.isNotBlank() && b > 0) {
                                            onAddLedger(pName, b, targetP.toIntOrNull() ?: 0, qty.toIntOrNull() ?: 1, channel)
                                            pName = ""; buyP = ""; targetP = ""; showAddForm = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("장부에 기록") }
                            }
                        }
                    }
                }

                items(ui.ledgerItems, key = { it.id }) { entry ->
                    val isSold = entry.status == "sold"
                    Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    SmallPillBadge(if (isSold) "판매완료" else "재고보유", if (isSold) BrandColors.NaverSoft else Color(0xFFDBEAFE), if (isSold) Color(0xFF0A7D38) else Color(0xFF1D4ED8))
                                    SmallPillBadge("${entry.channel} · ${entry.quantity}개", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(
                                    formatSignedWon(entry.profit),
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (entry.profit >= 0) BrandColors.NaverGreen else BrandColors.DangerRed,
                                )
                            }
                            Text(entry.productName, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("매입 ${formatWon(entry.buyPrice)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    if (isSold) "실판매 ${formatWon(entry.actualSellPrice ?: 0)}" else "목표가 ${formatWon(entry.targetSellPrice)}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                if (!isSold) {
                                    Button(
                                        onClick = {
                                            soldPriceInput = (entry.targetSellPrice.takeIf { it > 0 } ?: entry.buyPrice).toString()
                                            soldTargetId = entry.id
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) { Text("✅ 판매완료", fontSize = 11.5.sp) }
                                } else {
                                    Text("판매일 ${(entry.soldAt ?: "").take(10)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                OutlinedButton(
                                    onClick = { onDeleteLedger(entry.id) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) { Text("삭제", fontSize = 11.5.sp, color = BrandColors.DangerRed) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LedgerKpiBox(modifier: Modifier, label: String, value: String, sub: String, color: Color) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(label, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = color)
            Text(sub, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ================= TAB 5: 설정 & 제외 상품 검수 =================
@Composable
fun SettingsScreen(
    ui: MainUiState,
    onSaveSettings: (AppSettings) -> Unit,
    onTestConnection: ((Boolean, String) -> Unit) -> Unit,
    onAllowOverride: (Long) -> Unit,
) {
    val s = ui.settings
    var tradeMode by remember(s) { mutableStateOf(s.tradeMode) }
    var pricingBasis by remember(s) { mutableStateOf(s.pricingBasis) }
    var resaleRatio by remember(s) { mutableFloatStateOf((s.resalePriceRatio * 100).roundToInt().toFloat()) }
    var shippingCost by remember(s) { mutableStateOf(s.shippingCost.toString()) }
    var feeRatePct by remember(s) { mutableStateOf("%.1f".format(s.platformFeeRate * 100)) }
    var minLiq by remember(s) { mutableStateOf(s.minLiquidityScore) }
    var maxWeight by remember(s) { mutableStateOf(s.maxWeightKgDirect.toString()) }
    var excludeHff by remember(s) { mutableStateOf(s.excludeHealthSupplements) }
    var excludeOversea by remember(s) { mutableStateOf(s.excludeOverseaNaver) }
    var customExcl by remember(s) { mutableStateOf(s.customExcludeKeywords) }
    var karrotLoc by remember(s) { mutableStateOf(s.karrotLocation) }
    var serverUrl by remember(s) { mutableStateOf(s.serverUrl) }
    var testMsg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("⚙️ 당근 C2C 마진 · 제외 필터 설정", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onTestConnection { ok, msg -> testMsg = ok to msg } },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("🔌 폰 실시간 직접 파싱 연결 테스트") }
                    }
                    testMsg?.let { (ok, msg) ->
                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = if (ok) BrandColors.NaverSoft else BrandColors.DangerSoft,
                        ) {
                            Text(
                                (if (ok) "✅ " else "❌ ") + msg,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(9.dp),
                                color = if (ok) Color(0xFF0A7D38) else BrandColors.DangerRed,
                            )
                        }
                    }

                    Text("거래 방식", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable {
                            tradeMode = "direct"; shippingCost = "0"; feeRatePct = "0.0"
                        }) {
                            RadioButton(selected = tradeMode == "direct", onClick = { tradeMode = "direct"; shippingCost = "0"; feeRatePct = "0.0" })
                            Text("🥕 당근 직거래", fontSize = 13.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable {
                            tradeMode = "parcel"; shippingCost = "3500"; feeRatePct = "3.5"
                        }) {
                            RadioButton(selected = tradeMode == "parcel", onClick = { tradeMode = "parcel"; shippingCost = "3500"; feeRatePct = "3.5" })
                            Text("📦 택배 병행", fontSize = 13.sp)
                        }
                    }

                    Text("순이익 산정 기준가", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = pricingBasis == "daangn_real",
                            onClick = { pricingBasis = "daangn_real" },
                            label = { Text("🥕 당근 최저·하위25%", fontSize = 11.5.sp) },
                        )
                        FilterChip(
                            selected = pricingBasis == "naver_ratio",
                            onClick = { pricingBasis = "naver_ratio" },
                            label = { Text("🟢 네이버 비율", fontSize = 11.5.sp) },
                        )
                    }

                    Text("네이버 기준 비율: ${resaleRatio.toInt()}%", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Slider(value = resaleRatio, onValueChange = { resaleRatio = it }, valueRange = 75f..100f)

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = shippingCost, onValueChange = { shippingCost = it.filter(Char::isDigit) }, label = { Text("배송비(원)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                        OutlinedTextField(value = feeRatePct, onValueChange = { feeRatePct = it }, label = { Text("수수료(%)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        OutlinedTextField(value = maxWeight, onValueChange = { maxWeight = it }, label = { Text("최대kg") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }

                    Text("저거래 숨김 기본 점수: ${minLiq}점↑", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0, 20, 40, 60, 75).forEach { score ->
                            FilterChip(
                                selected = minLiq == score,
                                onClick = { minLiq = score },
                                label = { Text(if (score == 0) "전체" else "${score}점↑", fontSize = 11.5.sp) },
                            )
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("💊 건강기능식품 제외", fontSize = 13.sp)
                        Switch(checked = excludeHff, onCheckedChange = { excludeHff = it })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("국내 정품만 (네이버 해외직구 제외)", fontSize = 13.sp)
                        Switch(checked = excludeOversea, onCheckedChange = { excludeOversea = it })
                    }

                    OutlinedTextField(
                        value = customExcl,
                        onValueChange = { customExcl = it },
                        label = { Text("추가 제외 키워드 (쉼표 구분)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = karrotLoc,
                        onValueChange = { karrotLoc = it },
                        label = { Text("당근 판매글 기본 거래희망 장소") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("백엔드 서버 주소 (선택 · 비우면 24시간 GitHub 클라우드)") },
                        placeholder = { Text("예: http://192.168.0.10:8080 또는 https://도메인") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Button(
                        onClick = {
                            onSaveSettings(
                                s.copy(
                                    tradeMode = tradeMode,
                                    sizeFilterMode = tradeMode,
                                    pricingBasis = pricingBasis,
                                    resalePriceRatio = resaleRatio / 100.0,
                                    shippingCost = shippingCost.toIntOrNull() ?: 0,
                                    platformFeeRate = (feeRatePct.toDoubleOrNull() ?: 0.0) / 100.0,
                                    maxWeightKgDirect = maxWeight.toDoubleOrNull() ?: 8.0,
                                    minLiquidityScore = minLiq,
                                    excludeHealthSupplements = excludeHff,
                                    excludeOverseaNaver = excludeOversea,
                                    customExcludeKeywords = customExcl,
                                    karrotLocation = karrotLoc,
                                    serverUrl = serverUrl.trim(),
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("💾 설정 저장 및 전체 마진 재계산") }
                }
            }
        }

        item {
            Text("🛡️ 자동 제외된 신선/부피 초과 상품 (${ui.excludedProducts.size}건)", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
        }
        items(ui.excludedProducts, key = { it.id }) { item ->
            Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        val badgeTxt = when (item.filterCategory) {
                            "PERISHABLE" -> "🥩 신선식품 제외"
                            "BULKY" -> "📦 부피/무게 제외"
                            else -> "사용자 제외"
                        }
                        SmallPillBadge(badgeTxt, BrandColors.DangerSoft, BrandColors.DangerRed)
                        OutlinedButton(
                            onClick = { onAllowOverride(item.id) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) { Text("수동 허용", fontSize = 11.sp) }
                    }
                    Text(item.name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(item.excludeReason, fontSize = 11.5.sp, color = BrandColors.DangerRed)
                }
            }
        }
    }
}
