package com.costcomargin.hunter

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.costcomargin.hunter.data.NativePhotoHelper
import com.costcomargin.hunter.ui.BrandColors
import com.costcomargin.hunter.ui.CostcoMarginTheme
import com.costcomargin.hunter.ui.DealsScreen
import com.costcomargin.hunter.ui.LedgerScreen
import com.costcomargin.hunter.ui.MainTab
import com.costcomargin.hunter.ui.MainViewModel
import com.costcomargin.hunter.ui.ProductDetailModalSheet
import com.costcomargin.hunter.ui.QuickCalcScreen
import com.costcomargin.hunter.ui.SettingsScreen
import com.costcomargin.hunter.ui.SmallPillBadge
import com.costcomargin.hunter.ui.SyncScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CostcoMarginTheme {
                CostcoMarginApp()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ViewModelProvider(this)[MainViewModel::class.java].onAppForeground()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CostcoMarginApp(vm: MainViewModel = viewModel()) {
    val ui by vm.ui.collectAsState()
    val sync by vm.syncProgress.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        vm.toasts.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Native Camera & Multi-Photo Gallery Pickers
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    val takePictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val prod = ui.selectedProduct
        val uri = pendingCameraUri
        if (success && prod != null && uri != null) {
            vm.handleLocalCapturedUris(prod, listOf(uri))
        }
    }
    val pickMediaLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(5)) { uris ->
        val prod = ui.selectedProduct
        if (prod != null && uris.isNotEmpty()) {
            vm.handleLocalCapturedUris(prod, uris)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(BrandColors.DaangnOrange),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("🛒", fontSize = 15.sp)
                        }
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("코스트코 마진 헌터", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                            Text("네이티브 앱 · 실제매장가·당근실거래", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                actions = {
                    Row(
                        modifier = Modifier.padding(end = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SmallPillBadge("🏷️ 실제매장", BrandColors.CostcoBlue.copy(alpha = 0.14f), BrandColors.CostcoBlue)
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (ui.settings.tradeMode == "parcel") Color(0xFFDBEAFE) else BrandColors.DaangnSoft,
                            modifier = Modifier.clickable { vm.toggleTradeModeOneTap() },
                        ) {
                            Text(
                                text = if (ui.settings.tradeMode == "parcel") "📦 택배" else "🥕 직거래",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (ui.settings.tradeMode == "parcel") Color(0xFF1D4ED8) else BrandColors.DaangnOrange,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                val items = listOf(
                    MainTab.DEALS to Icons.Default.LocalOffer,
                    MainTab.CALC to Icons.Default.Calculate,
                    MainTab.SYNC to Icons.Default.Sync,
                    MainTab.LEDGER to Icons.Default.Bookmark,
                    MainTab.SETTINGS to Icons.Default.Settings,
                )
                items.forEach { (tab, icon) ->
                    NavigationBarItem(
                        selected = ui.activeTab == tab,
                        onClick = { vm.switchTab(tab) },
                        icon = { Icon(icon, contentDescription = tab.label) },
                        label = { Text(tab.label, fontSize = 10.5.sp, maxLines = 1) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background),
        ) {
            if (ui.isLoadingInitial) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = BrandColors.DaangnOrange)
                        Spacer(Modifier.size(12.dp))
                        Text("실제 매장가·당근 데이터 준비 중...", fontSize = 13.sp)
                    }
                }
            } else {
                when (ui.activeTab) {
                    MainTab.DEALS -> DealsScreen(
                        ui = ui,
                        sync = sync,
                        onSearchChange = vm::updateSearch,
                        onSelectSort = vm::selectSort,
                        onSelectMinLiquidity = vm::selectMinLiquidity,
                        onSelectMinProfit = vm::selectMinProfit,
                        onToggleOnlyDaangn = vm::toggleOnlyDaangnVerified,
                        onToggleOnlySale = vm::toggleOnlyOnSale,
                        onToggleHideProhibited = vm::toggleHideProhibited,
                        onToggleExcludeHff = vm::toggleExcludeHff,
                        onSelectCategory = vm::selectCategory,
                        onOpenExcluded = { vm.switchTab(MainTab.SETTINGS) },
                        onOpenProduct = vm::openProduct,
                        onToggleWatch = vm::toggleWatch,
                        onQuickSnapshotSync = vm::runGitHubSnapshotSync,
                    )
                    MainTab.CALC -> QuickCalcScreen(
                        ui = ui,
                        onRunQuickCheck = vm::runQuickCheck,
                        onOpenSavedProduct = vm::openProductById,
                    )
                    MainTab.SYNC -> SyncScreen(
                        ui = ui,
                        sync = sync,
                        onRunFullLiveSync = { vm.runDirectLiveSync(refreshOnly = false) },
                        onRefreshPricesOnly = { vm.runDirectLiveSync(refreshOnly = true) },
                        onRunGitHubSnapshotSync = vm::runGitHubSnapshotSync,
                        onRequestServerScrape = vm::runRemoteServerScrape,
                        onRunBulkImport = vm::runBulkImport,
                    )
                    MainTab.LEDGER -> LedgerScreen(
                        ui = ui,
                        onOpenProduct = vm::openProduct,
                        onToggleWatch = vm::toggleWatch,
                        onAddLedger = { n, b, t, q, ch -> vm.addLedgerEntry(n, b, t, q, ch) },
                        onMarkSold = vm::markLedgerSold,
                        onDeleteLedger = vm::deleteLedger,
                    )
                    MainTab.SETTINGS -> SettingsScreen(
                        ui = ui,
                        onSaveSettings = vm::saveSettingsAndRecalculate,
                        onTestConnection = vm::testScraperConnection,
                        onAllowOverride = vm::allowManualOverride,
                    )
                }
            }
        }
    }

    ui.selectedProduct?.let { prod ->
        ProductDetailModalSheet(
            product = prod,
            ui = ui,
            onDismiss = vm::closeProduct,
            onToggleWatch = { vm.toggleWatch(prod.id) },
            onAddLedger = { salePrice ->
                vm.addLedgerEntry(
                    name = prod.name,
                    buyPrice = prod.effectiveCostcoPrice,
                    targetPrice = salePrice,
                    qty = 1,
                    channel = if (ui.settings.tradeMode == "parcel") "당근 택배" else "당근 직거래",
                    productId = prod.id,
                )
            },
            onSavePrices = { offP, navP -> vm.saveCorrectedPrices(prod.id, offP, navP) },
            onCopyText = vm::copyTextWithToast,
            onSaveRefPhoto = { url, lbl -> vm.saveRemotePhotoToGallery(prod, url, lbl) },
            onTogglePhotoBadge = vm::toggleAddPhotoBadge,
            onRemovePreparedPhoto = vm::removePreparedPhoto,
            onSaveAllGallery = vm::saveAllPreparedToGallery,
            onLaunchCamera = {
                val uri = NativePhotoHelper.createCameraTempUri(context)
                pendingCameraUri = uri
                takePictureLauncher.launch(uri)
            },
            onLaunchGallery = {
                pickMediaLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onShareToDaangn = { saleP, refUrl -> vm.shareToDaangn(prod, saleP, refUrl) },
            buildKarrotPost = { saleP -> vm.buildKarrotPost(prod, saleP) },
        )
    }
}
