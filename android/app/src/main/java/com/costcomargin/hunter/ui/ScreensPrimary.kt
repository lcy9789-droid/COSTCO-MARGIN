package com.costcomargin.hunter.ui

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.costcomargin.hunter.data.NativePhotoHelper
import com.costcomargin.hunter.engine.MarginEngine
import com.costcomargin.hunter.engine.Product
import com.costcomargin.hunter.engine.SyncProgress
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun DealsScreen(
    ui: MainUiState,
    sync: SyncProgress,
    onSearchChange: (String) -> Unit,
    onSelectSort: (SortOption) -> Unit,
    onSelectMinLiquidity: (Int) -> Unit,
    onSelectMinProfit: (Int?) -> Unit,
    onToggleOnlyDaangn: () -> Unit,
    onToggleOnlySale: () -> Unit,
    onToggleHideProhibited: () -> Unit,
    onToggleExcludeHff: () -> Unit,
    onSelectCategory: (String) -> Unit,
    onOpenExcluded: () -> Unit,
    onOpenProduct: (Product) -> Unit,
    onToggleWatch: (Long) -> Unit,
    onQuickSnapshotSync: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (sync.running) {
            item {
                SyncProgressCard(sync)
            }
        } else if (ui.isAutoSyncingServer) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = BrandColors.NaverSoft,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "☁️ 서버에서 최신 시세를 자동으로 불러오는 중...",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0A4B25),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
        ui.autoRelaxNotice?.let { noticeText ->
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = BrandColors.AmberBg,
                    border = BorderStroke(1.dp, BrandColors.AmberBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "ℹ️ $noticeText",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandColors.AmberCaution,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }

        // KPI 3-Card Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                KpiCard(
                    modifier = Modifier.weight(1f),
                    label = "안전 꿀매",
                    value = "${ui.summary.profitableCount}건",
                    sub = if (ui.summary.sGradeCount + ui.summary.aGradeCount > 0) {
                        "실제매장·S/A ${ui.summary.sGradeCount + ui.summary.aGradeCount}건"
                    } else "실제매장가 ${ui.summary.allowedCount}건",
                    highlight = true,
                    valueColor = MaterialTheme.colorScheme.primary,
                )
                KpiCard(
                    modifier = Modifier.weight(1f),
                    label = "최고 순이익",
                    value = formatSignedWon(max(0, ui.summary.topProfit)),
                    sub = if (ui.settings.tradeMode == "parcel") "당근실거래·택배" else "당근실거래·직거래",
                    highlight = false,
                    valueColor = BrandColors.NaverGreen,
                )
                KpiCard(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onOpenExcluded() },
                    label = "자동제외 🛡️",
                    value = "${ui.summary.excludedCount}건",
                    sub = "신선${ui.summary.excludedPerishable}·부피${ui.summary.excludedBulky}",
                    highlight = false,
                    valueColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Search & Filter Controls
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = ui.searchQuery,
                    onValueChange = onSearchChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("상품명, 브랜드 검색 (예: 캡슐, 면도날, 치약)", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (ui.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(Icons.Default.Close, contentDescription = "지우기")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )

                // Dropdowns & Toggle Chips Horizontal Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SortDropdownPill(ui.sortOption, onSelectSort)
                    MinLiquidityDropdownPill(ui.minLiquidity, onSelectMinLiquidity)
                    MinProfitDropdownPill(ui.minProfit, onSelectMinProfit)

                    FilterChip(
                        selected = ui.onlyDaangnVerified,
                        onClick = onToggleOnlyDaangn,
                        label = { Text("🥕 당근실거래만", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                    )
                    FilterChip(
                        selected = ui.onlyOnSale,
                        onClick = onToggleOnlySale,
                        label = { Text("할인만", fontSize = 12.sp) },
                    )
                    FilterChip(
                        selected = ui.hideProhibited,
                        onClick = onToggleHideProhibited,
                        label = { Text("금지숨김", fontSize = 12.sp) },
                    )
                    FilterChip(
                        selected = ui.excludeHff,
                        onClick = onToggleExcludeHff,
                        label = { Text("건기식제외", fontSize = 12.sp) },
                    )
                }

                // Category Chips
                val cats = buildList {
                    var totalChip = ui.summary.profitableCount
                    if (ui.excludeHff) {
                        val hff = ui.summary.categories.find { it.name == "건강기능식품" }?.count ?: 0
                        totalChip = max(0, totalChip - hff)
                    }
                    add("전체" to totalChip)
                    for (c in ui.summary.categories) {
                        if (ui.excludeHff && c.name == "건강기능식품") continue
                        add(c.name to c.count)
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(cats) { (catName, cnt) ->
                        FilterChip(
                            selected = ui.selectedCategory == catName,
                            onClick = { onSelectCategory(catName) },
                            label = { Text("$catName ($cnt)", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = BrandColors.DaangnOrange.copy(alpha = 0.16f),
                                selectedLabelColor = BrandColors.DaangnOrange,
                            ),
                        )
                    }
                }
            }
        }

        // List Header + Direct Live Sync Button
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    val scope = if (ui.onlyDaangnVerified) "당근실거래·실제매장가" else "실제매장가"
                    Text(
                        text = "$scope 꿀매 ${ui.deals.size}건",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp,
                    )
                    val lastSyncAt = ui.summary.lastSync?.finishedAt?.take(16)?.replace("T", " ") ?: ""
                    if (lastSyncAt.isNotEmpty()) {
                        Text(
                            text = "서버 자동연동 · $lastSyncAt",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Button(
                    onClick = onQuickSnapshotSync,
                    enabled = !sync.running && !ui.isAutoSyncingServer,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("서버 최신화", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (ui.deals.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("🔎", fontSize = 32.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "현재 필터 조건에 맞는 안전 마진 상품이 없습니다.\n[🥕 당근실거래만] 또는 [거래 40점↑] 조건을 완화해 보세요.",
                            textAlign = TextAlign.Center,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(ui.deals, key = { it.id }) { product ->
                DealProductCard(
                    product = product,
                    onClick = { onOpenProduct(product) },
                    onToggleWatch = { onToggleWatch(product.id) },
                )
            }
        }
    }
}

@Composable
fun SyncProgressCard(sync: SyncProgress) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = BrandColors.NaverSoft),
        border = BorderStroke(1.dp, BrandColors.NaverGreen.copy(alpha = 0.4f)),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = if (sync.currentItemName.isNotBlank()) "🔄 ${sync.currentItemName}" else "🔄 ${sync.message}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    color = Color(0xFF0A4B25),
                )
                if (sync.total > 0) {
                    Text(
                        text = "${sync.current}/${sync.total}",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp,
                        color = BrandColors.NaverGreen,
                    )
                }
            }
            if (sync.total > 0) {
                LinearProgressIndicator(
                    progress = { (sync.current.toFloat() / max(1, sync.total)).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(99.dp)),
                    color = BrandColors.NaverGreen,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(99.dp)),
                    color = BrandColors.NaverGreen,
                )
            }
        }
    }
}

@Composable
private fun KpiCard(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    sub: String,
    highlight: Boolean,
    valueColor: Color,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (highlight) BorderStroke(1.5.dp, BrandColors.DaangnOrange.copy(alpha = 0.4f))
        else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(value, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = valueColor, maxLines = 1)
            Text(sub, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SortDropdownPill(current: SortOption, onSelect: (SortOption) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            shape = RoundedCornerShape(10.dp),
        ) {
            Text("${current.label} ▾", fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            SortOption.entries.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(opt.label, fontSize = 13.sp) },
                    onClick = {
                        expanded = false
                        onSelect(opt)
                    },
                )
            }
        }
    }
}

@Composable
private fun MinLiquidityDropdownPill(current: Int, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf(40 to "🔥 거래 40점↑", 60 to "⚡ 거래 60점↑", 75 to "🚀 거래 75점↑", 20 to "거래 20점↑", 0 to "저거래 포함")
    val label = options.find { it.first == current }?.second ?: "거래 ${current}점↑"
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            shape = RoundedCornerShape(10.dp),
        ) {
            Text("$label ▾", fontSize = 12.sp)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (valInt, txt) ->
                DropdownMenuItem(
                    text = { Text(txt, fontSize = 13.sp) },
                    onClick = {
                        expanded = false
                        onSelect(valInt)
                    },
                )
            }
        }
    }
}

@Composable
private fun MinProfitDropdownPill(current: Int?, onSelect: (Int?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf(1 to "💰 플러스 마진", 3000 to "3천원↑", 5000 to "5천원↑", 10000 to "1만원↑", null to "전체")
    val label = options.find { it.first == current }?.second ?: "마진필터"
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            shape = RoundedCornerShape(10.dp),
        ) {
            Text("$label ▾", fontSize = 12.sp)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (valInt, txt) ->
                DropdownMenuItem(
                    text = { Text(txt, fontSize = 13.sp) },
                    onClick = {
                        expanded = false
                        onSelect(valInt)
                    },
                )
            }
        }
    }
}

@Composable
fun SmallPillBadge(text: String, bg: Color, fg: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun DealProductCard(
    product: Product,
    onClick: () -> Unit,
    onToggleWatch: () -> Unit,
) {
    val gradeBg = when (product.grade) {
        "S" -> BrandColors.DaangnOrange
        "A" -> BrandColors.NaverSoft
        "B" -> BrandColors.CostcoBlue.copy(alpha = 0.12f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val gradeFg = when (product.grade) {
        "S" -> Color.White
        "A" -> Color(0xFF0A7D38)
        "B" -> BrandColors.CostcoBlue
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (product.legalWarningLevel == "PROHIBITED") BorderStroke(1.5.dp, BrandColors.DangerRed.copy(alpha = 0.6f))
        else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Top badges + Star button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    SmallPillBadge(gradeBadgeLabel(product.grade), gradeBg, gradeFg)
                    if (product.liquidityScore > 0) {
                        val (lBg, lFg) = when {
                            product.liquidityScore >= 80 -> Color(0xFFD1FAE5) to Color(0xFF047857)
                            product.liquidityScore >= 60 -> Color(0xFFFFEDD5) to Color(0xFFC2410C)
                            else -> Color(0xFFDBEAFE) to Color(0xFF1D4ED8)
                        }
                        SmallPillBadge("${product.liquidityLabel} ${product.liquidityScore}점", lBg, lFg)
                    }
                    if (product.offlinePriceSource == "weeklycoco_store") {
                        SmallPillBadge("🏷️ 실제 매장가", BrandColors.CostcoBlue.copy(alpha = 0.14f), BrandColors.CostcoBlue)
                    } else if (product.offlinePriceSource == "manual") {
                        SmallPillBadge("✏️ 매장입력", BrandColors.CostcoBlue.copy(alpha = 0.12f), BrandColors.CostcoBlue)
                    }
                    if (product.legalWarningLevel == "PROHIBITED") {
                        SmallPillBadge(product.legalWarningBadge.ifBlank { "⛔ 판매금지" }, BrandColors.DangerRed, Color.White)
                    } else if (product.legalWarningLevel == "CAUTION") {
                        SmallPillBadge(product.legalWarningBadge.ifBlank { "⚠️ 주의" }, BrandColors.AmberBg, BrandColors.AmberCaution)
                    }
                    if (product.isOnSale && product.costcoDiscount > 0) {
                        SmallPillBadge("-${formatWon(product.costcoDiscount)}", BrandColors.CostcoRed.copy(alpha = 0.12f), BrandColors.CostcoRed)
                    }
                }
                IconButton(onClick = onToggleWatch, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = if (product.isWatched) Icons.Filled.Star else Icons.Outlined.StarBorder,
                        contentDescription = "찜하기",
                        tint = if (product.isWatched) Color(0xFFF59F00) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Thumbnail + Title
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (product.imageUrl.isNotBlank()) {
                    AsyncImage(
                        model = product.imageUrl,
                        contentDescription = product.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(62.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = product.name,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        val wTxt = if (product.weightKg != null) "${"%.1f".format(product.weightKg)}kg" else "상온"
                        SmallPillBadge("📦 $wTxt", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                        SmallPillBadge(product.category, MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Daangn Verified Real Price Strip
            val hasDaangn = product.daangnListingCount > 0 && product.daangnMinPrice > 0
            val usedTxt = if (product.daangnExcludedUsedCount > 0) " · 중고${product.daangnExcludedUsedCount}제외" else ""
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (hasDaangn) BrandColors.DaangnOrange.copy(alpha = 0.1f) else MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (hasDaangn) "🥕 당근 새상품 ${product.daangnListingCount}건$usedTxt" else "🥕 당근 새상품 없음$usedTxt",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (hasDaangn) "최저 ${formatWon(product.daangnMinPrice)} · 중간 ${formatWon(product.daangnMedianPrice)}" else "네이버 비율 (${formatWon(product.expectedSalePrice)})",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (hasDaangn) BrandColors.DaangnOrange else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Naver + Daangn Volume Demand Bars
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DemandMiniGauge(
                    modifier = Modifier.weight(1f),
                    title = "🟢 네이버 거래",
                    score = product.naverDemandScore,
                    sub = if (product.naverPurchaseCount > 0 || product.naverReviewCount > 0) {
                        "구매 ${compactCount(product.naverPurchaseCount)} · 리뷰 ${compactCount(product.naverReviewCount)}"
                    } else "판매처 활성",
                    color = BrandColors.NaverGreen,
                )
                DemandMiniGauge(
                    modifier = Modifier.weight(1f),
                    title = "🥕 당근 거래",
                    score = product.daangnDemandScore,
                    sub = "14일 ${product.daangnRecent14dCount}건 · 전체 ${product.daangnTotalListings}건",
                    color = BrandColors.DaangnOrange,
                )
            }

            // 3-Column Price Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (product.offlinePriceSource == "weeklycoco_store") "🏷️ 실제 매장가" else "코스트코 매입",
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(formatWon(product.effectiveCostcoPrice), fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold)
                    Text(
                        if (product.offlinePriceDate.isNotBlank()) "가격표 ${product.offlinePriceDate}" else "확인된 가격",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("네이버 최저가", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        if (product.naverLowestPrice > 0) formatWon(product.naverLowestPrice) else "미조회",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = BrandColors.NaverGreen,
                    )
                    Text("추천 ${formatWon(product.expectedSalePrice)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text("당근 예상순익", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        formatSignedWon(product.netProfit),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (product.netProfit > 0) BrandColors.DaangnOrange else BrandColors.DangerRed,
                    )
                    Text(
                        "${if (product.salePriceSource == "daangn_real") "🥕실매물" else "네이버"} (${"%.1f".format(product.netMarginRate)}%)",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun DemandMiniGauge(
    modifier: Modifier = Modifier,
    title: String,
    score: Int,
    sub: String,
    color: Color,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            Text("${score}점", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = color)
        }
        LinearProgressIndicator(
            progress = { (score / 100f).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(99.dp)),
            color = color,
        )
        Text(sub, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductDetailModalSheet(
    product: Product,
    ui: MainUiState,
    onDismiss: () -> Unit,
    onToggleWatch: () -> Unit,
    onAddLedger: (Int) -> Unit,
    onSavePrices: (Int?, Int?) -> Unit,
    onCopyText: (String, String) -> Unit,
    onSaveRefPhoto: (String, String) -> Unit,
    onTogglePhotoBadge: (Boolean) -> Unit,
    onRemovePreparedPhoto: (Int) -> Unit,
    onSaveAllGallery: () -> Unit,
    onLaunchCamera: () -> Unit,
    onLaunchGallery: () -> Unit,
    onShareToDaangn: (Int, String?) -> Unit,
    buildKarrotPost: (Int) -> String,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        var sliderRatio by remember(product.id) {
            mutableFloatStateOf((ui.settings.resalePriceRatio * 100).roundToInt().coerceIn(75, 100).toFloat())
        }
        var simSalePrice by remember(product.id, product.expectedSalePrice) {
            mutableStateOf(product.expectedSalePrice)
        }
        var selectedRefUrl by remember(product.id) {
            val first = listOfNotNull(
                product.imageUrl.takeIf { it.startsWith("http") },
                product.naverMatchedImage.takeIf { it.startsWith("http") },
            ).firstOrNull()
            mutableStateOf(first)
        }
        var offlineInput by remember(product.id) { mutableStateOf(product.costcoOfflinePrice?.toString() ?: "") }
        var naverInput by remember(product.id) { mutableStateOf(product.naverLowestPrice.takeIf { it > 0 }?.toString() ?: "") }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallPillBadge(gradeBadgeLabel(product.grade), BrandColors.DaangnOrange, Color.White)
                    SmallPillBadge(product.category, MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                    if (product.liquidityScore > 0) {
                        SmallPillBadge("${product.liquidityLabel} ${product.liquidityScore}점", Color(0xFFDBEAFE), Color(0xFF1D4ED8))
                    }
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "닫기") }
            }

            // Legal alert
            if (product.legalWarningLevel == "PROHIBITED" || product.legalWarningLevel == "CAUTION") {
                val isProh = product.legalWarningLevel == "PROHIBITED"
                Card(
                    colors = CardDefaults.cardColors(containerColor = if (isProh) BrandColors.DangerSoft else BrandColors.AmberBg),
                    border = BorderStroke(1.dp, if (isProh) BrandColors.DangerRed else BrandColors.AmberBorder),
                ) {
                    Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "${if (isProh) "⛔ 당근 거래 법령위반 경고" else "⚠️ C2C 리셀 법령 주의"} (${product.legalWarningLaw})",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 12.5.sp,
                            color = if (isProh) BrandColors.DangerRed else BrandColors.AmberCaution,
                        )
                        Text(
                            product.legalWarningMessage,
                            fontSize = 12.sp,
                            color = if (isProh) BrandColors.DangerRed else BrandColors.AmberCaution,
                        )
                    }
                }
            }

            Text(product.name, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            if (product.description.isNotBlank()) {
                Text(product.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // External proof links (price tag photo / WeeklyCoco / Costco)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (product.offlinePriceTagUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = { NativePhotoHelper.openExternalUrl(context, product.offlinePriceTagUrl) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) { Text("🏷️ 매장 가격표 사진 ↗", fontSize = 11.5.sp) }
                }
                if (product.offlineSourceUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = { NativePhotoHelper.openExternalUrl(context, product.offlineSourceUrl) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) { Text("📊 주간코코 ↗", fontSize = 11.5.sp) }
                }
                if (product.costcoUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = { NativePhotoHelper.openExternalUrl(context, product.costcoUrl) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) { Text("🛒 코스트코 ↗", fontSize = 11.5.sp) }
                }
            }

            // 1) Price Comparison Visual
            SectionCard("💰 3단 가격 비교 (실제 매장가 · 당근 · 네이버)") {
                val maxP = maxOf(product.effectiveCostcoPrice, product.naverLowestPrice, product.daangnMinPrice, simSalePrice, 1)
                ComparisonBarRow("실제 매장 매입가", formatWon(product.effectiveCostcoPrice), product.effectiveCostcoPrice / maxP.toFloat(), Color(0xFF475569))
                if (product.daangnListingCount > 0 && product.daangnMinPrice > 0) {
                    ComparisonBarRow("🥕 당근 새상품 최저 (${product.daangnListingCount}건·중간 ${formatWon(product.daangnMedianPrice)})", formatWon(product.daangnMinPrice), product.daangnMinPrice / maxP.toFloat(), Color(0xFFF76707))
                }
                ComparisonBarRow("당근 추천 판매가", formatWon(simSalePrice), simSalePrice / maxP.toFloat(), BrandColors.DaangnOrange)
                ComparisonBarRow("네이버 최저가", if (product.naverLowestPrice > 0) formatWon(product.naverLowestPrice) else "미조회", product.naverLowestPrice / maxP.toFloat(), BrandColors.NaverGreen)
            }

            // 2) Trading Volume & Liquidity Breakdown
            SectionCard("📊 네이버 · 당근 거래량 & 회전율 분석") {
                ComparisonBarRow("⚡ 종합 회전율 지수 (${product.liquidityLabel})", "${product.liquidityScore} / 100점", product.liquidityScore / 100f, BrandColors.LiqBlue)
                ComparisonBarRow("🟢 네이버 거래 지수 (구매·리뷰·찜)", "${product.naverDemandScore} / 100점", product.naverDemandScore / 100f, BrandColors.NaverGreen)
                ComparisonBarRow("🥕 당근 거래 지수 (14일·전체·새상품)", "${product.daangnDemandScore} / 100점", product.daangnDemandScore / 100f, BrandColors.DaangnOrange)
                Spacer(Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MetricBox(Modifier.weight(1f), "네이버 구매", if (product.naverPurchaseCount > 0) "${compactCount(product.naverPurchaseCount)}건" else "-")
                    MetricBox(Modifier.weight(1f), "네이버 리뷰", if (product.naverReviewCount > 0) "${compactCount(product.naverReviewCount)}건" else "-")
                    MetricBox(Modifier.weight(1f), "네이버 찜", if (product.naverKeepCount > 0) "${compactCount(product.naverKeepCount)}건" else "-")
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MetricBox(Modifier.weight(1f), "당근 14일활성", "${product.daangnRecent14dCount}건")
                    MetricBox(Modifier.weight(1f), "당근 전체매물", "${product.daangnTotalListings}건")
                    MetricBox(Modifier.weight(1f), "당근 미개봉", "${product.daangnListingCount}건")
                }
            }

            // 3) Interactive Sale Simulator
            val simFee = (simSalePrice * ui.settings.platformFeeRate).roundToInt()
            val simNet = simSalePrice - product.effectiveCostcoPrice - ui.settings.shippingCost - simFee
            val simMargin = if (product.effectiveCostcoPrice > 0) (simNet.toDouble() / product.effectiveCostcoPrice) * 100.0 else 0.0
            SectionCard("🎚️ 당근 판매가 시뮬레이터") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("비율 ${sliderRatio.toInt()}% → ${formatWon(simSalePrice)}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${formatSignedWon(simNet)} (${"%.1f".format(simMargin)}%)",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (simNet > 0) BrandColors.NaverGreen else BrandColors.DangerRed,
                    )
                }
                if (product.naverLowestPrice > 0) {
                    Slider(
                        value = sliderRatio,
                        onValueChange = { pct ->
                            sliderRatio = pct
                            simSalePrice = MarginEngine.roundToMarketPrice(product.naverLowestPrice * (pct / 100.0))
                        },
                        valueRange = 75f..100f,
                        colors = SliderDefaults.colors(thumbColor = BrandColors.DaangnOrange, activeTrackColor = BrandColors.DaangnOrange),
                    )
                }
            }

            // 4) 📸 Native Photo + Daangn Direct Share Helper (Hero Native Feature!)
            val refPhotos = buildList {
                val seen = mutableSetOf<String>()
                fun addIfValid(u: String, lbl: String) {
                    if (u.startsWith("http") && seen.add(u)) add(u to lbl)
                }
                addIfValid(product.imageUrl, "대표사진")
                addIfValid(product.naverMatchedImage, "네이버사진")
                product.naverTopMatches.forEachIndexed { idx, m -> addIfValid(m.image, "참고 ${idx + 1}") }
                addIfValid(product.offlinePriceTagUrl, "매장가격표")
            }.take(5)

            val fullPost = remember(product.id, simSalePrice, ui.settings) { buildKarrotPost(simSalePrice) }
            val titleOnly = "[새상품] ${product.name} (미개봉)"

            SectionCard("📸 당근 사진 · 판매글 초고속 네이티브 연동") {
                if (refPhotos.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(refPhotos) { (url, label) ->
                            val isSel = selectedRefUrl == url
                            Column(
                                modifier = Modifier
                                    .width(106.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(
                                        width = if (isSel) 2.dp else 1.dp,
                                        color = if (isSel) BrandColors.DaangnOrange else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(10.dp),
                                    )
                                    .background(MaterialTheme.colorScheme.surface)
                                    .clickable { selectedRefUrl = url }
                                    .padding(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                AsyncImage(
                                    model = url,
                                    contentDescription = label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(88.dp)
                                        .clip(RoundedCornerShape(7.dp)),
                                )
                                Text(label, fontSize = 10.sp, maxLines = 1)
                                OutlinedButton(
                                    onClick = { onSaveRefPhoto(url, label) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    modifier = Modifier.fillMaxWidth().height(28.dp),
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(12.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("저장", fontSize = 10.5.sp)
                                }
                            }
                        }
                    }
                }

                // Native Camera & Gallery Pickers (1:1 auto crop + gallery save!)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onLaunchCamera, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("실물 사진 찍기", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onLaunchGallery, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("갤러리 선택", fontSize = 12.sp)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onTogglePhotoBadge(!ui.addPhotoBadge) }) {
                    Checkbox(checked = ui.addPhotoBadge, onCheckedChange = onTogglePhotoBadge)
                    Text("사진 좌상단에 '✨ 미개봉 새상품' 배지 넣기", fontSize = 12.sp)
                }

                if (ui.preparedPhotos.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ui.preparedPhotos.indices.toList()) { idx ->
                            val prep = ui.preparedPhotos[idx]
                            Box(
                                modifier = Modifier
                                    .size(84.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .border(2.dp, BrandColors.DaangnOrange, RoundedCornerShape(9.dp)),
                            ) {
                                AsyncImage(
                                    model = Uri.fromFile(prep.file),
                                    contentDescription = prep.label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(3.dp)
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.65f))
                                        .clickable { onRemovePreparedPhoto(idx) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "삭제", tint = Color.White, modifier = Modifier.size(12.dp))
                                }
                            }
                        }
                    }
                    OutlinedButton(onClick = onSaveAllGallery, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("준비된 실물 사진 ${ui.preparedPhotos.size}장 갤러리 저장", fontSize = 12.sp)
                    }
                }

                // Split copy pills
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { onCopyText("제목", titleOnly) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                    ) { Text("📋 제목복사", fontSize = 11.sp) }
                    OutlinedButton(
                        onClick = { onCopyText("판매가", simSalePrice.toString()) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                    ) { Text("💰 가격복사", fontSize = 11.sp) }
                    OutlinedButton(
                        onClick = { onCopyText("본문", fullPost) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                    ) { Text("📝 글 복사", fontSize = 11.sp) }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Text(fullPost, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                }

                Button(
                    onClick = { onShareToDaangn(simSalePrice, selectedRefUrl) },
                    enabled = !ui.isWorkingPhoto,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandColors.DaangnOrange),
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (ui.isWorkingPhoto) "사진 정리 중..." else "🥕 사진 + 글 당근 앱에 바로 보내기!",
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }

            // 5) Daangn & Naver Verification Lists
            SectionCard("🥕 당근 미개봉 경쟁 매물 (${product.daangnListingCount}건)") {
                if (product.daangnTopListings.isEmpty()) {
                    Text("동일 규격 미개봉 매물이 없습니다.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    product.daangnTopListings.forEach { d ->
                        LinkMatchRow(
                            title = if (d.isUnopened) "✨[미개봉] ${d.title}" else d.title,
                            sub = "📍 ${d.region.ifBlank { "전국" }} · ${d.createdAt.ifBlank { "판매중" }} · 일치 ${d.confidence.roundToInt()}%",
                            price = formatWon(d.price),
                            priceColor = BrandColors.DaangnOrange,
                            onClick = { NativePhotoHelper.openExternalUrl(context, d.url.ifBlank { product.daangnSearchUrl }) },
                        )
                    }
                }
                if (product.daangnSearchUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = { NativePhotoHelper.openExternalUrl(context, product.daangnSearchUrl) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("당근 검색결과 직접 보기 ↗", fontSize = 12.sp)
                    }
                }
            }

            SectionCard("🟢 네이버 최저가 매칭 (${product.naverMatchedMall})") {
                product.naverTopMatches.forEach { m ->
                    LinkMatchRow(
                        title = m.title,
                        sub = "${m.mallName} · 일치도 ${m.confidence.roundToInt()}%",
                        price = formatWon(m.lprice),
                        priceColor = BrandColors.NaverGreen,
                        onClick = { NativePhotoHelper.openExternalUrl(context, m.link.ifBlank { product.naverMatchedUrl }) },
                    )
                }
            }

            // 6) Store price override
            SectionCard("🏪 실제 매장가 / 네이버가 직접 수정") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = offlineInput,
                        onValueChange = { offlineInput = it.filter(Char::isDigit) },
                        label = { Text("실제 매장가", fontSize = 11.5.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = naverInput,
                        onValueChange = { naverInput = it.filter(Char::isDigit) },
                        label = { Text("네이버 최저가", fontSize = 11.5.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Button(
                    onClick = { onSavePrices(offlineInput.toIntOrNull(), naverInput.toIntOrNull()) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("💾 수정 가격 반영 및 재계산")
                }
            }

            // Sticky Bottom Bar
            HorizontalDivider()
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onToggleWatch, modifier = Modifier.weight(1f)) {
                    Text(if (product.isWatched) "★ 찜해제" else "☆ 찜하기", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { onAddLedger(simSalePrice) }, modifier = Modifier.weight(1f)) {
                    Text("📒 매입기록", fontSize = 12.sp)
                }
                Button(
                    onClick = {
                        onCopyText("당근 판매글", fullPost)
                        onShareToDaangn(simSalePrice, selectedRefUrl)
                    },
                    modifier = Modifier.weight(1.2f),
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("🥕 당근등록", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
            content()
        }
    }
}

@Composable
private fun ComparisonBarRow(label: String, rightText: String, fraction: Float, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 11.5.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(rightText, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = color)
        }
        LinearProgressIndicator(
            progress = { fraction.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(99.dp)),
            color = color,
        )
    }
}

@Composable
private fun MetricBox(modifier: Modifier = Modifier, title: String, value: String) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(vertical = 7.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
private fun LinkMatchRow(title: String, sub: String, price: String, priceColor: Color, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("$price ↗", fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = priceColor)
        }
    }
}
