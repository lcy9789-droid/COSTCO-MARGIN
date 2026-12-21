(() => {
  "use strict";

  const state = {
    activeTab: "deals",
    summary: null,
    settings: null,
    deals: [],
    selectedCategory: "전체",
    searchQuery: "",
    sort: "daangn_margin_desc",
    minProfit: "1",
    minLiquidity: "40",
    onlyVerifiedStore: true,
    onlyDaangnVerified: true,
    onlyOnSale: false,
    hideProhibited: false,
    excludeHff: false,
    currentModalProduct: null,
    deferredInstallPrompt: null,
  };

  // ---------- Helpers ----------
  const $ = (sel) => document.querySelector(sel);
  const $$ = (sel) => Array.from(document.querySelectorAll(sel));

  function esc(str) {
    return String(str ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;")
      .replace(/'/g, "&#39;");
  }

  function won(num) {
    const n = Number(num || 0);
    return `${n.toLocaleString("ko-KR")}원`;
  }

  function signedWon(num) {
    const n = Number(num || 0);
    const sign = n > 0 ? "+" : "";
    return `${sign}${n.toLocaleString("ko-KR")}원`;
  }

  function compactNum(num) {
    const n = Math.max(0, Math.round(Number(num || 0)));
    if (n >= 10000) return `${(n / 10000).toFixed(1).replace(/\.0$/, "")}만`;
    if (n >= 1000) return `${(n / 1000).toFixed(1).replace(/\.0$/, "")}천`;
    return n.toLocaleString("ko-KR");
  }

  function buildLiquidityBadgeHtml(item) {
    const score = Number(item.liquidity_score || 0);
    if (score <= 0) return "";
    const label = item.liquidity_label || (score >= 80 ? "⚡ 초고속 회전" : score >= 60 ? "🔥 빠른 회전" : score >= 35 ? "👍 보통 회전" : "🐢 느린 회전");
    const cls =
      score >= 80
        ? "badge-liq-high"
        : score >= 60
        ? "badge-liq-fast"
        : score >= 35
        ? "badge-liq-mid"
        : "badge-liq-low";
    return `<span class="badge ${cls}" title="네이버 거래량(55%) + 당근 거래량(45%) 종합 회전율 점수">${esc(label)} ${score}점</span>`;
  }

  function buildDemandStripHtml(item) {
    const nScore = Number(item.naver_demand_score || 0);
    const dScore = Number(item.daangn_demand_score || 0);
    const nBuy = Number(item.naver_purchase_count || 0);
    const nRev = Number(item.naver_review_count || 0);
    const nKeep = Number(item.naver_keep_count || 0);
    const dTot = Number(item.daangn_total_listings || 0);
    const dRec = Number(item.daangn_recent_14d_count || 0);
    const dNew = Number(item.daangn_listing_count || 0);

    if (nScore <= 0 && dScore <= 0 && nBuy <= 0 && nRev <= 0 && dTot <= 0) {
      return "";
    }

    const naverDetail =
      nBuy > 0 && nRev > 0
        ? `구매 ${compactNum(nBuy)} · 리뷰 ${compactNum(nRev)}`
        : nRev > 0
        ? `리뷰 ${compactNum(nRev)}${nKeep > 0 ? ` · 찜 ${compactNum(nKeep)}` : ""}`
        : nBuy > 0
        ? `구매 ${compactNum(nBuy)}${nKeep > 0 ? ` · 찜 ${compactNum(nKeep)}` : ""}`
        : nScore > 0
        ? "판매처 활성 (리뷰 미표기)"
        : "거래량 미집계";

    const daangnDetail =
      dTot > 0
        ? `14일활성 ${dRec}건 · 전체 ${dTot}건${dNew > 0 ? ` (새상품 ${dNew})` : ""}`
        : "관련 매물 없음";

    return `
      <div class="demand-strip">
        <div class="demand-cell">
          <div class="demand-head">
            <span>🟢 네이버 거래</span>
            <span class="demand-score-naver">${nScore}점</span>
          </div>
          <div class="demand-mini-track">
            <div class="demand-mini-fill naver" style="width:${Math.min(100, nScore)}%"></div>
          </div>
          <span class="demand-sub">${esc(naverDetail)}</span>
        </div>
        <div class="demand-cell">
          <div class="demand-head">
            <span>🥕 당근 거래</span>
            <span class="demand-score-daangn">${dScore}점</span>
          </div>
          <div class="demand-mini-track">
            <div class="demand-mini-fill daangn" style="width:${Math.min(100, dScore)}%"></div>
          </div>
          <span class="demand-sub">${esc(daangnDetail)}</span>
        </div>
      </div>
    `;
  }

  function buildDemandModalSectionHtml(p) {
    const liqScore = Number(p.liquidity_score || 0);
    const liqLabel = p.liquidity_label || (liqScore > 0 ? "보통 회전" : "거래량 미집계");
    const nScore = Number(p.naver_demand_score || 0);
    const dScore = Number(p.daangn_demand_score || 0);
    const nBuy = Number(p.naver_purchase_count || 0);
    const nRev = Number(p.naver_review_count || 0);
    const nKeep = Number(p.naver_keep_count || 0);
    const dTot = Number(p.daangn_total_listings || 0);
    const dRec = Number(p.daangn_recent_14d_count || 0);
    const dNew = Number(p.daangn_listing_count || 0);

    return `
      <div class="detail-section">
        <div class="row-between" style="margin-bottom:8px;">
          <h4 style="margin:0;">📊 네이버 · 당근 거래량 & 회전율 분석</h4>
          ${buildLiquidityBadgeHtml(p) || `<span class="badge badge-muted">${esc(liqLabel)}</span>`}
        </div>
        <div class="compare-bar-wrap">
          <div class="compare-row">
            <div class="compare-head">
              <span>⚡ 종합 회전율 지수 (${esc(liqLabel)})</span>
              <span style="font-weight:800;">${liqScore} / 100점</span>
            </div>
            <div class="bar-track"><div class="bar-fill liquidity" style="width:${Math.min(100, liqScore)}%"></div></div>
          </div>
          <div class="compare-row">
            <div class="compare-head">
              <span>🟢 네이버 거래 지수 (구매·리뷰·찜 종합)</span>
              <span class="profit-text">${nScore} / 100점</span>
            </div>
            <div class="bar-track"><div class="bar-fill naver" style="width:${Math.min(100, nScore)}%"></div></div>
          </div>
          <div class="compare-row">
            <div class="compare-head">
              <span>🥕 당근 거래 지수 (14일 활성·전체·새상품)</span>
              <span class="accent-text">${dScore} / 100점</span>
            </div>
            <div class="bar-track"><div class="bar-fill daangn" style="width:${Math.min(100, dScore)}%"></div></div>
          </div>
        </div>
        <div class="demand-metrics-grid">
          <div class="demand-metric-box">
            <span>🟢 네이버 구매</span>
            <strong>${nBuy > 0 ? `${compactNum(nBuy)}건` : "-"}</strong>
          </div>
          <div class="demand-metric-box">
            <span>🟢 네이버 리뷰</span>
            <strong>${nRev > 0 ? `${compactNum(nRev)}건` : "-"}</strong>
          </div>
          <div class="demand-metric-box">
            <span>🟢 네이버 찜</span>
            <strong>${nKeep > 0 ? `${compactNum(nKeep)}건` : "-"}</strong>
          </div>
          <div class="demand-metric-box">
            <span>🥕 당근 14일 활성</span>
            <strong>${dRec}건</strong>
          </div>
          <div class="demand-metric-box">
            <span>🥕 당근 전체 매물</span>
            <strong>${dTot}건</strong>
          </div>
          <div class="demand-metric-box">
            <span>🥕 당근 미개봉</span>
            <strong>${dNew}건</strong>
          </div>
        </div>
        <p class="field-hint" style="margin:8px 0 0;">
          네이버(실구매·누적리뷰·찜 로그스케일 55%)와 당근(최근 14일 신규/끌올·전체·새상품 매물 45%)을 0~100점으로 수치화했습니다. 점수가 높을수록 재고가 빨리 팔립니다.
        </p>
      </div>
    `;
  }

  function roundMarketPrice(price) {
    if (!price || price <= 0) return 0;
    if (price >= 50000) return Math.round(price / 500) * 500;
    return Math.round(price / 100) * 100;
  }

  let toastTimer = null;
  function showToast(msg, duration = 2400) {
    const el = $("#toast");
    el.textContent = msg;
    el.classList.remove("hidden");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.add("hidden"), duration);
  }

  // ---------- Hybrid API (Live Backend OR GitHub Pages Static Mode) ----------
  const STATIC_LS = {
    settings: "cmh_settings_v4",
    overrides: "cmh_overrides_v1",
    customProducts: "cmh_custom_products_v1",
    ledger: "cmh_ledger_v1",
  };

  const staticRuntime = {
    enabled: false,
    loaded: false,
    snapshot: null,
    products: [],
    syncLogs: [],
    settings: null,
  };

  function lsRead(key, fallback) {
    try {
      const raw = localStorage.getItem(key);
      return raw ? JSON.parse(raw) : fallback;
    } catch (_) {
      return fallback;
    }
  }

  function lsWrite(key, val) {
    try {
      localStorage.setItem(key, JSON.stringify(val));
    } catch (_) {}
  }

  function staticDefaultSettings(snapSettings) {
    return {
      naver_fetch_mode: "web_direct",
      enable_daangn_fetch: true,
      pricing_basis: "daangn_real",
      hide_prohibited_legal: false,
      exclude_health_supplements: false,
      only_verified_store: true,
      only_daangn_verified: true,
      min_liquidity_score: 40,
      auto_update_enabled: true,
      auto_update_interval_min: 60,
      costco_fetch_count: 260,
      exclude_oversea_naver: true,
      trade_mode: "direct",
      size_filter_mode: "direct",
      resale_price_ratio: 0.9,
      shipping_cost: 0,
      platform_fee_rate: 0.0,
      costco_offline_discount_pct: 0.0,
      max_weight_kg_direct: 8.0,
      max_weight_kg_parcel: 5.0,
      custom_exclude_keywords: "",
      karrot_location: "직거래 희망 (장소 협의 가능)",
      ...(snapSettings || {}),
    };
  }

  function staticCheckLegal(name, category) {
    const low = `${name || ""} ${category || ""}`.toLowerCase();
    const medKws = ["의약품", "타이레놀", "이부프로펜", "애드빌", "아스피린", "감기약", "진통제", "해열제", "연고", "후시딘", "마데카솔", "파스", "소화제", "멜라토닌", "점안액", "안약"];
    for (const kw of medKws) {
      if (low.includes(kw)) {
        return {
          legal_warning_level: "PROHIBITED",
          legal_warning_badge: "⛔ 의약품 판매금지",
          legal_warning_law: "약사법",
          legal_warning_message: `의약품('${kw}')은 약사법상 온라인·당근마켓 개인간 거래가 전면 금지되어 있습니다.`,
        };
      }
    }
    const safeAlc = ["와인잔", "와인 잔", "와인오프너", "와인 오프너", "와인셀러", "와인 글라스", "맥주효모", "논알콜", "무알콜", "0.0%", "샴페인 잔", "위스키 잔", "하이볼 잔"];
    const alcKws = ["와인", "위스키", "샴페인", "보드카", "맥주", "소주", "사케", "막걸리", "하이볼"];
    if (!safeAlc.some((s) => low.includes(s))) {
      for (const kw of alcKws) {
        if (low.includes(kw)) {
          return {
            legal_warning_level: "PROHIBITED",
            legal_warning_badge: "⛔ 주류 판매금지",
            legal_warning_law: "주세법",
            legal_warning_message: `주류('${kw}')는 주세법상 개인간 재판매가 엄격히 금지되어 있습니다.`,
          };
        }
      }
    }
    const devKws = ["혈압계", "혈당계", "체온계", "의료기기", "콘택트렌즈", "보청기", "임신테스트기", "자가진단키트", "전자담배", "담배"];
    for (const kw of devKws) {
      if (low.includes(kw)) {
        return {
          legal_warning_level: "PROHIBITED",
          legal_warning_badge: kw.includes("담배") ? "⛔ 담배류 판매금지" : "⛔ 의료기기 판매금지",
          legal_warning_law: kw.includes("담배") ? "담배사업법" : "의료기기법",
          legal_warning_message: `해당 품목('${kw}')은 관련 법령상 개인간 판매가 금지되어 있습니다.`,
        };
      }
    }
    const hffKws = ["건강기능식품", "비타민", "오메가", "유산균", "콘드로이친", "밀크씨슬", "루테인", "마그네슘", "달맞이꽃", "홍삼", "효소", "오쏘몰", "센트룸", "락토핏", "영양제", "콜라겐"];
    if (hffKws.some((kw) => low.includes(kw))) {
      return {
        legal_warning_level: "CAUTION",
        legal_warning_badge: "⚠️ 건기식 리셀주의",
        legal_warning_law: "건강기능식품에 관한 법률",
        legal_warning_message: "건강기능식품은 자가소비 잔여분에 한해 연 10회·누적 30만원 이하(미개봉·소비기한 6개월 이상)만 개인 거래가 허용되며, 영리 목적 반복 리셀은 영업신고 없이 판매 시 법령 위반 소지가 있습니다.",
      };
    }
    if (low.includes("뷰티") || low.includes("화장품") || low.includes("크림") || low.includes("치약") || low.includes("가글")) {
      return {
        legal_warning_level: "CAUTION",
        legal_warning_badge: "⚠️ 소분·개봉 금지",
        legal_warning_law: "화장품법 / 약사법",
        legal_warning_message: "미개봉 완제품 거래는 가능하나, 대용량 세트를 뜯어 소분 판매하거나 개봉·샘플 판매 시 법령 위반 소지가 있습니다.",
      };
    }
    return { legal_warning_level: "NONE", legal_warning_badge: "", legal_warning_law: "", legal_warning_message: "" };
  }

  function staticEvalMargin(p, s) {
    // 매장추정 미사용: 확인된 실제 오프라인 매장가 최우선
    let effCostco = Number(p.costco_price || 0);
    if (p.costco_offline_price && Number(p.costco_offline_price) > 0) {
      effCostco = Number(p.costco_offline_price);
    }
    const naverLow = Number(p.naver_lowest_price || 0);
    const daangnMin = Number(p.daangn_min_price || p.daangn_median_price || 0);
    const daangnMed = Number(p.daangn_median_price || daangnMin || 0);
    const daangnCnt = Number(p.daangn_listing_count || 0);
    const hasDaangn = daangnMed > 0 && daangnCnt > 0;
    const basis = s.pricing_basis || "daangn_real";
    const ratio = Number(s.resale_price_ratio || 0.9);
    const ship = Number(s.shipping_cost || 0);
    const feeRate = Number(s.platform_fee_rate || 0);
    const conf = Number(p.naver_match_confidence || 0);
    if (effCostco <= 0 || (naverLow <= 0 && !hasDaangn)) {
      return {
        effective_costco_price: effCostco,
        sale_price_source: "none",
        expected_sale_price: 0,
        gross_spread: 0,
        net_profit: 0,
        net_margin_rate: 0,
        grade: "C",
        deal_score: 0,
      };
    }
    let expected = 0;
    let salePriceSource = "naver_ratio";
    if (basis === "daangn_real" && hasDaangn) {
      let targetRaw = daangnMin;
      if (daangnMin <= effCostco) {
        targetRaw = daangnMin;
      } else if (daangnCnt >= 4 && daangnMed > daangnMin) {
        targetRaw = Math.round(daangnMin * 0.75 + daangnMed * 0.25);
      }
      if (naverLow > 0) targetRaw = Math.min(targetRaw, naverLow);
      expected = roundMarketPrice(targetRaw);
      if (daangnMin <= effCostco) expected = Math.min(expected, daangnMin);
      salePriceSource = "daangn_real";
    } else {
      expected = roundMarketPrice(naverLow * ratio);
      salePriceSource = "naver_ratio";
    }
    const fee = Math.round(expected * feeRate);
    const refMarket = naverLow > 0 ? naverLow : daangnMed;
    const spread = refMarket - effCostco;
    const net = expected - effCostco - ship - fee;
    const roi = Number(((net / effCostco) * 100).toFixed(1));
    const effConf = salePriceSource === "daangn_real" ? Math.max(conf, 80) : conf;
    let grade = "C";
    if (net >= 15000 && roi >= 18 && effConf >= 65) grade = "S";
    else if (net >= 8000 && roi >= 12 && effConf >= 55) grade = "A";
    else if (net >= 4000 && roi >= 7) grade = "B";
    const score = Number(
      (
        Math.min(45, Math.max(0, (net / 30000) * 45)) +
        Math.min(35, Math.max(0, (roi / 35) * 35)) +
        Math.min(20, Math.max(0, (effConf / 100) * 20))
      ).toFixed(1)
    );
    return {
      effective_costco_price: effCostco,
      sale_price_source: salePriceSource,
      expected_sale_price: expected,
      gross_spread: spread,
      net_profit: net,
      net_margin_rate: roi,
      grade,
      deal_score: score,
    };
  }

  function staticCheckEligibility(name, category, weightKg, s) {
    const low = `${name} ${category || ""}`.toLowerCase();
    const customKws = String(s.custom_exclude_keywords || "")
      .split(",")
      .map((k) => k.trim().toLowerCase())
      .filter(Boolean);
    for (const kw of customKws) {
      if (low.includes(kw)) {
        return { allowed: false, status: "excluded", category_code: "CUSTOM", reason: `사용자 제외 키워드 일치: '${kw}'` };
      }
    }
    const safeHints = ["크림", "앰플", "세럼", "밀크씨슬", "오메가3", "아보카도 오일", "에어팟", "마누카"];
    const isSafe = safeHints.some((h) => low.includes(h));
    const perishKws = [
      "소고기", "한우", "삼겹살", "목살", "갈비", "닭고기", "생연어", "연어 필렛", "고등어", "초밥", "생선",
      "생딸기", "딸기", "샤인머스캣", "블루베리", "치즈케이크", "케이크", "베이커리", "냉장", "냉동", "만두", "두부", "우유", "요거트",
    ];
    if (!isSafe) {
      for (const kw of perishKws) {
        if (low.includes(kw)) {
          return { allowed: false, status: "excluded", category_code: "PERISHABLE", reason: `신선식품 제외 (${kw})` };
        }
      }
    }
    const bulkyKws = [
      "소파", "리클라이너", "매트리스", "침대", "책상", "식탁", "철제 선반", "냉장고", "세탁기", "건조기",
      "tv", "인덕션 4구", "인덕션 3구", "타이어", "화장지", "두루마리", "30롤", "생수", "20kg", "10kg", "무선 청소기", "청소기",
    ];
    for (const kw of bulkyKws) {
      if (low.includes(kw)) {
        return { allowed: false, status: "excluded", category_code: "BULKY", reason: `부피/운반불가 제외 (${kw})` };
      }
    }
    const maxW = s.size_filter_mode === "parcel" ? Number(s.max_weight_kg_parcel || 5) : Number(s.max_weight_kg_direct || 8);
    if (weightKg && Number(weightKg) > maxW) {
      return { allowed: false, status: "excluded", category_code: "BULKY", reason: `중량초과 제외 (${weightKg}kg > ${maxW}kg)` };
    }
    return { allowed: true, status: "allowed", category_code: "OK", reason: "통과 (상온/휴대 가능 규격)" };
  }

  function staticMakeKarrotPost(p, s) {
    const sale = Number(p.expected_sale_price || 0);
    const naver = Number(p.naver_lowest_price || 0);
    const save = Math.max(0, naver - sale);
    const loc = s.karrot_location || "직거래 희망 (장소 협의 가능)";
    const title = `[새상품] ${p.name} (미개봉)`;
    const compare = naver > sale && save >= 1000 ? `• 네이버 최저가(${naver.toLocaleString("ko-KR")}원)보다 ${save.toLocaleString("ko-KR")}원 저렴하게 내놓습니다!\n` : "";
    const body =
      `코스트코에서 구매한 정품 미개봉 새상품입니다.\n필요하신 분 저렴하게 가져가세요!\n\n` +
      `• 판매가: ${sale.toLocaleString("ko-KR")}원\n${compare}` +
      `• 상태: 완전 미개봉 새제품 (보관 상태 깨끗함)\n` +
      `• 거래방식: ${loc}\n• 비대면 문고리 거래도 가능합니다.\n\n편하게 채팅 주세요 :)`;
    return { title, body, full_text: `${title}\n\n${body}` };
  }

  function staticRebuildProducts() {
    const snap = staticRuntime.snapshot || { products: [], sync_logs: [] };
    const overrides = lsRead(STATIC_LS.overrides, {});
    const customs = lsRead(STATIC_LS.customProducts, []);
    const s = staticRuntime.settings;

    const merged = [...(snap.products || []), ...customs].map((raw) => {
      const ov = overrides[String(raw.id)] || {};
      const p = { ...raw, ...ov };
      // 기본 제외/통과 상태 + 사용자 커스텀 키워드/무게 재평가
      let filterStatus = p.filter_status || "allowed";
      let filterCat = p.filter_category || "OK";
      let excludeReason = p.exclude_reason || "";
      if (filterStatus === "allowed") {
        const recheck = staticCheckEligibility(p.name, p.category, p.weight_kg, s);
        if (!recheck.allowed) {
          filterStatus = "excluded";
          filterCat = recheck.category_code;
          excludeReason = recheck.reason;
        }
      }
      if (p.manual_override === "allowed" || p.manual_override === "excluded") {
        filterStatus = p.manual_override;
      }
      const m = staticEvalMargin(p, s);
      const legal = p.legal_warning_level ? {} : staticCheckLegal(p.name, p.category);
      return {
        ...p,
        ...legal,
        filter_status: filterStatus,
        filter_category: filterCat,
        exclude_reason: excludeReason,
        sale_price_source: m.sale_price_source,
        expected_sale_price: m.expected_sale_price,
        net_profit: m.net_profit,
        net_margin_rate: m.net_margin_rate,
        gross_spread: m.gross_spread,
        grade: m.grade,
        deal_score: m.deal_score,
      };
    });
    staticRuntime.products = merged;
    staticRuntime.syncLogs = snap.sync_logs || [];
  }

  async function ensureStaticLoaded(forceReload = false) {
    if (staticRuntime.loaded && !forceReload) return;
    const url = `./data/snapshot.json?t=${Date.now()}`;
    const resp = await fetch(url, { cache: "no-store" });
    if (!resp.ok) throw new Error("스냅샷 데이터를 불러올 수 없습니다.");
    staticRuntime.snapshot = await resp.json();
    const savedSettings = lsRead(STATIC_LS.settings, null);
    staticRuntime.settings = {
      ...staticDefaultSettings(staticRuntime.snapshot.default_settings),
      ...(savedSettings || {}),
    };
    staticRebuildProducts();
    staticRuntime.loaded = true;
  }

  async function handleStaticApi(path, options = {}) {
    await ensureStaticLoaded(false);
    const method = (options.method || "GET").toUpperCase();
    const parsed = new URL(path, window.location.origin);
    const pathname = parsed.pathname.replace(/\/+$/, "");
    const qs = parsed.searchParams;
    const body = options.body ? (typeof options.body === "string" ? JSON.parse(options.body) : options.body) : {};
    const s = staticRuntime.settings;

    if (pathname === "/api/summary") {
      const onlyVerified = qs.get("only_verified_store") === "1";
      const onlyDaangn = qs.get("only_daangn_verified") === "1";
      const all = staticRuntime.products;
      const allowed = all.filter(
        (p) =>
          p.filter_status === "allowed" &&
          (!onlyVerified || Number(p.costco_offline_price || 0) > 0) &&
          (!onlyDaangn || (Number(p.daangn_listing_count || 0) > 0 && Number(p.daangn_min_price || 0) > 0))
      );
      const profitable = allowed.filter((p) => p.net_profit > 0);
      const excl = all.filter((p) => p.filter_status === "excluded");
      const catCounts = {};
      profitable.forEach((p) => {
        catCounts[p.category] = (catCounts[p.category] || 0) + 1;
      });
      const categories = Object.entries(catCounts)
        .map(([name, count]) => ({ name, count }))
        .sort((a, b) => b.count - a.count);
      const genAt = (staticRuntime.snapshot && staticRuntime.snapshot.generated_at) || "";
      return {
        ok: true,
        naver_fetch_mode: "web_direct",
        naver_configured: true,
        static_mode: true,
        trade_mode: s.trade_mode,
        pricing_basis: s.pricing_basis || "daangn_real",
        costco_offline_discount_pct: 0,
        only_verified_store: true,
        only_daangn_verified: s.only_daangn_verified !== false,
        min_liquidity_score: Number(s.min_liquidity_score ?? 40),
        exclude_health_supplements: Boolean(s.exclude_health_supplements),
        resale_price_ratio: s.resale_price_ratio,
        shipping_cost: s.shipping_cost,
        platform_fee_rate: s.platform_fee_rate,
        size_filter_mode: s.size_filter_mode,
        sync_status: {
          running: false,
          stage: "done",
          auto_update_enabled: true,
          auto_update_interval_min: 60,
          next_auto_run_at: "",
          finished_at: genAt,
          live_product_count: all.length,
        },
        stats: {
          total_products: all.length,
          allowed_count: allowed.length,
          profitable_count: profitable.length,
          excluded_count: excl.length,
          excluded_perishable: excl.filter((p) => p.filter_category === "PERISHABLE").length,
          excluded_bulky: excl.filter((p) => p.filter_category === "BULKY").length,
          excluded_other: excl.filter((p) => !["PERISHABLE", "BULKY"].includes(p.filter_category)).length,
          s_grade_count: allowed.filter((p) => p.grade === "S").length,
          a_grade_count: allowed.filter((p) => p.grade === "A").length,
          watched_count: all.filter((p) => p.is_watched).length,
          top_profit: allowed.reduce((mx, p) => Math.max(mx, p.net_profit || 0), 0),
          categories,
          last_sync: staticRuntime.syncLogs[0] || null,
        },
      };
    }

    if (pathname === "/api/products") {
      const fStatus = qs.get("filter_status") || "allowed";
      const cat = qs.get("category") || "";
      const q = (qs.get("q") || "").trim().toLowerCase();
      const onlySale = qs.get("only_on_sale") === "1";
      const onlyWatch = qs.get("only_watched") === "1";
      const onlyVerified = qs.get("only_verified_store") === "1";
      const onlyDaangn = qs.get("only_daangn_verified") === "1";
      const hideProhibited = qs.get("hide_prohibited") === "1";
      const excludeHff = qs.get("exclude_hff") === "1";
      const minP = qs.get("min_profit");
      const minLiq = qs.get("min_liquidity");
      const sort = qs.get("sort") || "daangn_margin_desc";
      const limit = Number(qs.get("limit") || 120);

      let list = staticRuntime.products.slice();
      if (fStatus === "allowed" || fStatus === "excluded") list = list.filter((p) => p.filter_status === fStatus);
      if (onlyVerified && fStatus !== "excluded") {
        list = list.filter((p) => Number(p.costco_offline_price || 0) > 0);
      }
      if (onlyDaangn && fStatus !== "excluded") {
        list = list.filter((p) => Number(p.daangn_listing_count || 0) > 0 && Number(p.daangn_min_price || 0) > 0);
      }
      if (hideProhibited) list = list.filter((p) => p.legal_warning_level !== "PROHIBITED");
      if (excludeHff) {
        list = list.filter(
          (p) => p.category !== "건강기능식품" && !String(p.legal_warning_law || "").includes("건강기능식품")
        );
      }
      if (cat && cat !== "전체") list = list.filter((p) => p.category === cat);
      if (q) list = list.filter((p) => `${p.name} ${p.brand} ${p.category} ${p.naver_matched_title}`.toLowerCase().includes(q));
      if (onlySale) list = list.filter((p) => p.is_on_sale);
      if (onlyWatch) list = list.filter((p) => p.is_watched);
      if (minP !== null && minP !== "" && !Number.isNaN(Number(minP))) {
        list = list.filter((p) => Number(p.net_profit) >= Number(minP));
      }
      if (minLiq !== null && minLiq !== "" && Number(minLiq) > 0) {
        list = list.filter((p) => Number(p.liquidity_score || 0) >= Number(minLiq));
      }
      const daangnMarginScore = (p) => {
        const ds = Number(p.daangn_demand_score || 0);
        const mr = Math.max(0, Math.min(25, Number(p.net_margin_rate || 0))) / 25;
        return ds * (0.55 + 0.45 * mr);
      };
      const effStorePrice = (p) => Number(p.costco_offline_price || p.costco_price || 0);
      const sorters = {
        daangn_margin_desc: (a, b) =>
          daangnMarginScore(b) - daangnMarginScore(a) ||
          Number(b.daangn_demand_score || 0) - Number(a.daangn_demand_score || 0) ||
          b.net_margin_rate - a.net_margin_rate ||
          b.net_profit - a.net_profit,
        daangn_desc: (a, b) =>
          Number(b.daangn_demand_score || 0) - Number(a.daangn_demand_score || 0) ||
          b.net_margin_rate - a.net_margin_rate ||
          b.net_profit - a.net_profit,
        profit_desc: (a, b) => b.net_profit - a.net_profit || b.deal_score - a.deal_score,
        liquidity_desc: (a, b) => Number(b.liquidity_score || 0) - Number(a.liquidity_score || 0) || b.net_profit - a.net_profit,
        margin_desc: (a, b) => b.net_margin_rate - a.net_margin_rate || b.net_profit - a.net_profit,
        score_desc: (a, b) => b.deal_score - a.deal_score || b.net_profit - a.net_profit,
        spread_desc: (a, b) => b.gross_spread - a.gross_spread,
        price_asc: (a, b) => effStorePrice(a) - effStorePrice(b),
      };
      list.sort(sorters[sort] || sorters.daangn_margin_desc);
      return { ok: true, count: list.length, items: list.slice(0, limit) };
    }

    const mProd = pathname.match(/^\/api\/products\/(\d+)$/);
    if (mProd) {
      const pid = Number(mProd[1]);
      if (method === "GET") {
        const prod = staticRuntime.products.find((p) => Number(p.id) === pid);
        if (!prod) return { ok: false, error: "상품을 찾을 수 없습니다." };
        return { ok: true, item: { ...prod, karrot_post: staticMakeKarrotPost(prod, s) } };
      }
      if (method === "PATCH") {
        const overrides = lsRead(STATIC_LS.overrides, {});
        const prev = overrides[String(pid)] || {};
        overrides[String(pid)] = { ...prev, ...body };
        lsWrite(STATIC_LS.overrides, overrides);
        staticRebuildProducts();
        const prod = staticRuntime.products.find((p) => Number(p.id) === pid);
        return { ok: true, item: prod };
      }
    }

    if (pathname === "/api/sync/status") {
      return {
        ok: true,
        status: {
          running: false,
          stage: "done",
          auto_update_enabled: true,
          auto_update_interval_min: 60,
          message: `GitHub Actions 자동 업데이트 스냅샷 (${(staticRuntime.snapshot?.generated_at || "").slice(0, 16).replace("T", " ")})`,
        },
      };
    }

    if (pathname === "/api/sync" && method === "POST") {
      await ensureStaticLoaded(true);
      const genAt = (staticRuntime.snapshot?.generated_at || "").slice(0, 16).replace("T", " ");
      return {
        ok: true,
        started: false,
        already_running: false,
        message: `최신 자동 업데이트 스냅샷을 불러왔습니다! (갱신시각: ${genAt})`,
      };
    }

    if (pathname === "/api/sync-logs") {
      return { ok: true, items: staticRuntime.syncLogs };
    }

    if (pathname === "/api/settings") {
      if (method === "GET") {
        return { ok: true, settings: s };
      }
      if (method === "PUT") {
        const next = { ...s, ...body };
        if (body.apply_preset && body.trade_mode === "direct") {
          next.shipping_cost = 0;
          next.platform_fee_rate = 0;
          next.size_filter_mode = "direct";
        } else if (body.apply_preset && body.trade_mode === "parcel") {
          next.shipping_cost = 3500;
          next.platform_fee_rate = 0.035;
          next.size_filter_mode = "parcel";
        }
        staticRuntime.settings = next;
        lsWrite(STATIC_LS.settings, next);
        staticRebuildProducts();
        return {
          ok: true,
          settings: next,
          recalculated: {
            allowed_count: staticRuntime.products.filter((p) => p.filter_status === "allowed").length,
            excluded_count: staticRuntime.products.filter((p) => p.filter_status === "excluded").length,
          },
        };
      }
    }

    if (pathname === "/api/settings/test-naver") {
      return {
        ok: true,
        message: `GitHub Pages 자동 업데이트 연결 정상! (최근 자동 파싱: ${(staticRuntime.snapshot?.generated_at || "").slice(0, 16).replace("T", " ")})`,
      };
    }

    if (pathname === "/api/quick-check" && method === "POST") {
      const name = String(body.name || "").trim();
      const costcoPrice = Number(body.costco_price || 0);
      const naverOv = Number(body.naver_price_override || 0);
      const filter = staticCheckEligibility(name, "", null, s);
      const legal = staticCheckLegal(name, "");
      const similar = staticRuntime.products.find((p) =>
        p.name.toLowerCase().includes(name.toLowerCase().slice(0, 6))
      );
      const effNaver = naverOv > 0 ? naverOv : similar ? Number(similar.naver_lowest_price || 0) : 0;
      const daangnMed = similar ? Number(similar.daangn_median_price || 0) : 0;
      const daangnCnt = similar ? Number(similar.daangn_listing_count || 0) : 0;
      const margin = staticEvalMargin(
        {
          costco_price: costcoPrice,
          costco_offline_price: costcoPrice,
          naver_lowest_price: effNaver,
          naver_match_confidence: effNaver ? 90 : 0,
          daangn_median_price: daangnMed,
          daangn_listing_count: daangnCnt,
        },
        s
      );
      const searchUrl = `https://search.shopping.naver.com/search/all?query=${encodeURIComponent(name)}`;
      const daangnSearchUrl = `https://www.daangn.com/kr/search/buy-sell/?q=${encodeURIComponent(name)}`;
      let savedId = null;
      if (body.save_to_db) {
        const customs = lsRead(STATIC_LS.customProducts, []);
        savedId = 900000 + customs.length + 1;
        customs.push({
          id: savedId,
          name,
          brand: name.split(" ")[0] || "",
          category: "매장직접입력",
          costco_price: costcoPrice,
          costco_offline_price: costcoPrice,
          offline_price_source: "manual",
          costco_regular_price: costcoPrice,
          costco_discount: 0,
          is_on_sale: false,
          filter_status: filter.status,
          filter_category: filter.category_code,
          exclude_reason: filter.reason,
          ...legal,
          naver_lowest_price: effNaver,
          naver_match_confidence: effNaver ? 90 : 0,
          naver_matched_title: name,
          naver_matched_url: searchUrl,
          naver_top_matches: [],
          naver_source: naverOv > 0 ? "manual_override" : "naver_web_live",
          daangn_listing_count: daangnCnt,
          daangn_median_price: daangnMed,
          daangn_min_price: similar ? Number(similar.daangn_min_price || 0) : 0,
          daangn_top_listings: similar ? similar.daangn_top_listings || [] : [],
          daangn_search_url: daangnSearchUrl,
        });
        lsWrite(STATIC_LS.customProducts, customs);
        staticRebuildProducts();
      }
      return {
        ok: true,
        name,
        category: "매장현장입력",
        filter,
        legal,
        naver: {
          effective_naver_price: effNaver,
          match_confidence: effNaver ? 90 : 0,
          search_url: searchUrl,
        },
        daangn: {
          found: daangnCnt > 0,
          daangn_listing_count: daangnCnt,
          daangn_total_listings: similar ? Number(similar.daangn_total_listings || 0) : 0,
          daangn_recent_14d_count: similar ? Number(similar.daangn_recent_14d_count || 0) : 0,
          daangn_median_price: daangnMed,
          daangn_min_price: similar ? Number(similar.daangn_min_price || 0) : 0,
          daangn_search_url: daangnSearchUrl,
        },
        liquidity: similar
          ? {
              naver_purchase_count: Number(similar.naver_purchase_count || 0),
              naver_review_count: Number(similar.naver_review_count || 0),
              naver_keep_count: Number(similar.naver_keep_count || 0),
              naver_demand_score: Number(similar.naver_demand_score || 0),
              daangn_total_listings: Number(similar.daangn_total_listings || 0),
              daangn_recent_14d_count: Number(similar.daangn_recent_14d_count || 0),
              daangn_demand_score: Number(similar.daangn_demand_score || 0),
              liquidity_score: Number(similar.liquidity_score || 0),
              liquidity_label: similar.liquidity_label || "",
            }
          : null,
        margin,
        saved_product_id: savedId,
      };
    }

    if (pathname === "/api/import/bulk" && method === "POST") {
      const lines = String(body.text || "")
        .split(/\r?\n/)
        .map((l) => l.trim())
        .filter(Boolean);
      const customs = lsRead(STATIC_LS.customProducts, []);
      const results = [];
      let allowedCnt = 0;
      let excludedCnt = 0;
      lines.forEach((line) => {
        const norm = line.replace(/(\d),(\d{3})(?!\d)/g, "$1$2").replace(/(\d),(\d{3})(?!\d)/g, "$1$2");
        const m = norm.match(/^(.+?)[,|\t\s]+(\d{3,})\s*(?:원|₩)?/);
        if (!m) return;
        const name = m[1].trim();
        const price = Number(m[2]);
        const dec = staticCheckEligibility(name, "", null, s);
        const id = 900000 + customs.length + 1;
        customs.push({
          id,
          name,
          brand: name.split(" ")[0] || "",
          category: "일괄등록",
          costco_price: price,
          costco_offline_price: price,
          offline_price_source: "manual",
          costco_regular_price: price,
          costco_discount: 0,
          is_on_sale: false,
          filter_status: dec.status,
          filter_category: dec.category_code,
          exclude_reason: dec.reason,
          naver_lowest_price: 0,
          naver_match_confidence: 0,
          naver_matched_url: `https://search.shopping.naver.com/search/all?query=${encodeURIComponent(name)}`,
          naver_top_matches: [],
          naver_source: "manual_override",
        });
        if (dec.allowed) allowedCnt++;
        else excludedCnt++;
        results.push({ id, name, filter_status: dec.status, exclude_reason: dec.reason, grade: "C", net_profit: 0 });
      });
      lsWrite(STATIC_LS.customProducts, customs);
      staticRebuildProducts();
      return {
        ok: results.length > 0,
        allowed_count: allowedCnt,
        excluded_count: excludedCnt,
        message: `일괄 필터링 ${results.length}건 완료 (통과 ${allowedCnt}건 / 제외 ${excludedCnt}건 · 상세에서 네이버 링크 확인 가능)`,
        results,
      };
    }

    if (pathname === "/api/ledger") {
      let items = lsRead(STATIC_LS.ledger, []);
      if (method === "POST") {
        const entry = {
          id: Date.now(),
          product_name: body.product_name,
          buy_price: Number(body.buy_price),
          target_sell_price: Number(body.target_sell_price || 0),
          actual_sell_price: body.actual_sell_price ? Number(body.actual_sell_price) : null,
          shipping_cost: Number(body.shipping_cost || 0),
          fee_cost: Number(body.fee_cost || 0),
          quantity: Math.max(1, Number(body.quantity || 1)),
          status: body.status || "stocked",
          channel: body.channel || "당근 직거래",
          bought_at: new Date().toISOString(),
          sold_at: null,
        };
        items.unshift(entry);
        lsWrite(STATIC_LS.ledger, items);
        return { ok: true, item: entry };
      }
      let realized = 0,
        invested = 0,
        expected = 0,
        soldCnt = 0,
        stockCnt = 0;
      items = items.map((it) => {
        const qty = Math.max(1, Number(it.quantity || 1));
        const cost = (Number(it.shipping_cost || 0) + Number(it.fee_cost || 0)) * qty;
        const buyTot = Number(it.buy_price) * qty;
        if (it.status === "sold" && it.actual_sell_price) {
          const prof = Number(it.actual_sell_price) * qty - buyTot - cost;
          realized += prof;
          soldCnt += qty;
          return { ...it, profit: prof };
        }
        const prof = it.target_sell_price ? Number(it.target_sell_price) * qty - buyTot - cost : 0;
        expected += prof;
        invested += buyTot;
        stockCnt += qty;
        return { ...it, profit: prof };
      });
      return {
        ok: true,
        items,
        summary: {
          stocked_count: stockCnt,
          sold_count: soldCnt,
          inventory_invested: invested,
          realized_profit: realized,
          expected_inventory_profit: expected,
        },
      };
    }

    const mLed = pathname.match(/^\/api\/ledger\/(\d+)$/);
    if (mLed) {
      const lid = Number(mLed[1]);
      let items = lsRead(STATIC_LS.ledger, []);
      if (method === "PATCH") {
        items = items.map((it) =>
          Number(it.id) === lid
            ? { ...it, ...body, sold_at: body.status === "sold" ? new Date().toISOString() : it.sold_at }
            : it
        );
        lsWrite(STATIC_LS.ledger, items);
        return { ok: true, item: items.find((it) => Number(it.id) === lid) };
      }
      if (method === "DELETE") {
        items = items.filter((it) => Number(it.id) !== lid);
        lsWrite(STATIC_LS.ledger, items);
        return { ok: true };
      }
    }

    return { ok: false, error: `Unsupported static endpoint: ${pathname}` };
  }

  async function detectHostingMode() {
    if (window.location.hostname.endsWith("github.io") || window.location.protocol === "file:") {
      staticRuntime.enabled = true;
      await ensureStaticLoaded(false);
      return;
    }
    try {
      const r = await fetch("/api/health", { cache: "no-store" });
      if (!r.ok) {
        staticRuntime.enabled = true;
        await ensureStaticLoaded(false);
      }
    } catch (_) {
      staticRuntime.enabled = true;
      await ensureStaticLoaded(false);
    }
  }

  async function api(path, options = {}) {
    if (staticRuntime.enabled) {
      return handleStaticApi(path, options);
    }
    const opts = {
      headers: { "Content-Type": "application/json", ...(options.headers || {}) },
      ...options,
    };
    if (opts.body && typeof opts.body !== "string") {
      opts.body = JSON.stringify(opts.body);
    }
    const resp = await fetch(path, opts);
    const data = await resp.json().catch(() => ({}));
    if (!resp.ok && data.ok === undefined) {
      throw new Error(data.error || `요청 실패 (HTTP ${resp.status})`);
    }
    return data;
  }

  async function copyToClipboard(text) {
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) {
        await navigator.clipboard.writeText(text);
        return true;
      }
    } catch (_) {
      // fallback below
    }
    const ta = document.createElement("textarea");
    ta.value = text;
    ta.style.position = "fixed";
    ta.style.opacity = "0";
    document.body.appendChild(ta);
    ta.select();
    const ok = document.execCommand("copy");
    document.body.removeChild(ta);
    if (ok) return true;
    return false;
  }

  // ---------- Daangn Photo Helper (1:1 Square Prep, 1-Tap Save & Web Share) ----------
  function collectProductPhotos(p) {
    const seen = new Set();
    const out = [];
    const add = (url, label, kind) => {
      const u = String(url || "").trim();
      if (!u || !u.startsWith("http") || seen.has(u)) return;
      seen.add(u);
      out.push({ url: u, label, kind });
    };
    add(p.image_url, p.offline_price_source === "weeklycoco_store" ? "매장 대표사진" : "코스트코 사진", "main");
    add(p.naver_matched_image, "네이버 상품사진", "naver");
    (p.naver_top_matches || []).forEach((m, i) => {
      if (m && m.image) add(m.image, `네이버 참고 ${i + 1}`, "naver");
    });
    add(p.offline_price_tag_url, "매장 가격표", "pricetag");
    return out.slice(0, 5);
  }

  function sanitizeFileBase(name) {
    return (
      String(name || "costco-item")
        .replace(/[^\w가-힣-]+/g, "_")
        .replace(/_+/g, "_")
        .replace(/^_|_$/g, "")
        .slice(0, 32) || "costco_item"
    );
  }

  function makeSquareJpegFile(blobOrFile, fileName, options = {}) {
    const { fitMode = "cover", addBadge = false } = options;
    return new Promise((resolve, reject) => {
      const objUrl = URL.createObjectURL(blobOrFile);
      const img = new Image();
      img.onload = () => {
        try {
          const size = 1080;
          const canvas = document.createElement("canvas");
          canvas.width = size;
          canvas.height = size;
          const ctx = canvas.getContext("2d");
          ctx.fillStyle = "#ffffff";
          ctx.fillRect(0, 0, size, size);

          const iw = img.naturalWidth || img.width;
          const ih = img.naturalHeight || img.height;
          if (fitMode === "contain") {
            const scale = Math.min(size / iw, size / ih);
            const dw = iw * scale;
            const dh = ih * scale;
            ctx.drawImage(img, (size - dw) / 2, (size - dh) / 2, dw, dh);
          } else {
            const side = Math.min(iw, ih);
            const sx = (iw - side) / 2;
            const sy = (ih - side) / 2;
            ctx.drawImage(img, sx, sy, side, side, 0, 0, size, size);
          }

          if (addBadge) {
            ctx.save();
            ctx.fillStyle = "rgba(255, 111, 15, 0.92)";
            const bx = 36;
            const by = 36;
            const bw = 286;
            const bh = 62;
            const r = 31;
            ctx.beginPath();
            ctx.moveTo(bx + r, by);
            ctx.arcTo(bx + bw, by, bx + bw, by + bh, r);
            ctx.arcTo(bx + bw, by + bh, bx, by + bh, r);
            ctx.arcTo(bx, by + bh, bx, by, r);
            ctx.arcTo(bx, by, bx + bw, by, r);
            ctx.closePath();
            ctx.fill();
            ctx.fillStyle = "#ffffff";
            ctx.font = "bold 30px sans-serif";
            ctx.textBaseline = "middle";
            ctx.fillText("✨ 미개봉 새상품", bx + 28, by + bh / 2 + 1);
            ctx.restore();
          }

          canvas.toBlob(
            (outBlob) => {
              URL.revokeObjectURL(objUrl);
              if (!outBlob) {
                reject(new Error("이미지 변환 실패"));
                return;
              }
              resolve(new File([outBlob], fileName, { type: "image/jpeg" }));
            },
            "image/jpeg",
            0.9
          );
        } catch (err) {
          URL.revokeObjectURL(objUrl);
          reject(err);
        }
      };
      img.onerror = () => {
        URL.revokeObjectURL(objUrl);
        reject(new Error("이미지 로드 실패"));
      };
      img.src = objUrl;
    });
  }

  async function fetchRemotePhotoAsFile(rawUrl, fileName, addBadge = false) {
    const fetchUrl = staticRuntime.enabled
      ? rawUrl
      : `/api/image-proxy?url=${encodeURIComponent(rawUrl)}`;
    const resp = await fetch(fetchUrl, { mode: "cors" });
    if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
    const blob = await resp.blob();
    return makeSquareJpegFile(blob, fileName, { fitMode: "contain", addBadge });
  }

  function triggerDownloadFile(file) {
    const url = URL.createObjectURL(file);
    const a = document.createElement("a");
    a.href = url;
    a.download = file.name || "daangn_photo.jpg";
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    setTimeout(() => URL.revokeObjectURL(url), 1500);
  }

  function gradeLabel(grade) {
    return (
      {
        S: "🔥 S급 꿀매",
        A: "👍 A급 추천",
        B: "👀 B급 관심",
        C: "C급 패스",
      }[grade] || "C급"
    );
  }

  // ---------- PWA Setup ----------
  function initPwa() {
    if ("serviceWorker" in navigator) {
      navigator.serviceWorker.register("./sw.js").catch(() => {});
    }
    window.addEventListener("beforeinstallprompt", (e) => {
      e.preventDefault();
      state.deferredInstallPrompt = e;
      $("#installBanner").classList.remove("hidden");
    });
    $("#btnInstallPwa").addEventListener("click", async () => {
      if (!state.deferredInstallPrompt) return;
      state.deferredInstallPrompt.prompt();
      await state.deferredInstallPrompt.userChoice;
      state.deferredInstallPrompt = null;
      $("#installBanner").classList.add("hidden");
    });
    $("#btnDismissInstall").addEventListener("click", () => {
      $("#installBanner").classList.add("hidden");
    });
  }

  // ---------- Navigation ----------
  function switchTab(tabName) {
    state.activeTab = tabName;
    $$(".tab-panel").forEach((p) => p.classList.toggle("active", p.id === `tab-${tabName}`));
    $$(".nav-item").forEach((b) => b.classList.toggle("active", b.dataset.tab === tabName));

    if (tabName === "deals") {
      loadDeals();
    } else if (tabName === "sync") {
      loadSyncLogs();
    } else if (tabName === "ledger") {
      loadWatched();
      loadLedger();
    } else if (tabName === "settings") {
      loadSettingsForm();
      loadExcludedProducts();
    }
    window.scrollTo({ top: 0, behavior: "instant" });
  }

  // ---------- Summary & Header ----------
  async function loadSummary() {
    const sumQs = new URLSearchParams({ only_verified_store: "1" });
    if (state.onlyDaangnVerified) sumQs.set("only_daangn_verified", "1");
    const data = await api(`/api/summary?${sumQs.toString()}`);
    state.summary = data;
    const stats = data.stats;

    const modeBtn = $("#tradeModeToggle");
    if (data.trade_mode === "parcel") {
      modeBtn.textContent = "📦 택배";
      modeBtn.className = "pill-btn mode-pill parcel";
    } else {
      modeBtn.textContent = "🥕 직거래";
      modeBtn.className = "pill-btn mode-pill direct";
    }

    const naverBadge = $("#naverStatusBadge");
    const syncSt = data.sync_status || {};
    if (syncSt.running) {
      naverBadge.textContent = "파싱 중...";
      naverBadge.className = "status-dot live";
    } else if (syncSt.live_product_count > 0 || data.naver_fetch_mode === "web_direct") {
      naverBadge.textContent = "실시간 파싱";
      naverBadge.className = "status-dot live";
    } else {
      naverBadge.textContent = "실시간 대기";
      naverBadge.className = "status-dot sample";
    }

    // 자동 업데이트 안내 표시
    const autoLabel = $("#autoScheduleLabel");
    if (autoLabel) {
      if (data.static_mode) {
        const upTxt = syncSt.finished_at ? ` · 최근 ${syncSt.finished_at.slice(5, 16).replace("T", " ")}` : "";
        autoLabel.textContent = `⚡ 매시간 자동 업데이트${upTxt}`;
      } else if (syncSt.auto_update_enabled) {
        const nextTxt = syncSt.next_auto_run_at ? ` · 다음 ${syncSt.next_auto_run_at.slice(11, 16)}` : "";
        autoLabel.textContent = `⚡ ${syncSt.auto_update_interval_min || 60}분마다 자동갱신${nextTxt}`;
      } else {
        autoLabel.textContent = "수동 갱신 모드";
      }
    }

    updateLiveSyncBanner(syncSt);

    // KPI Cards
    const profitableCnt = Number(stats.profitable_count ?? 0);
    const highGrade = (stats.s_grade_count || 0) + (stats.a_grade_count || 0);
    $("#statHighGrade").textContent = `${profitableCnt}건`;
    $("#statAllowedTotal").textContent =
      highGrade > 0 ? `실제 매장가 · S·A급 ${highGrade}건` : `실제 매장가 ${stats.allowed_count}건 중 마진(+)`;
    $("#statTopProfit").textContent = signedWon(Math.max(0, stats.top_profit || 0));
    const ratioPct = Math.round((data.resale_price_ratio || 0.9) * 100);
    const basisTxt = data.pricing_basis === "naver_ratio" ? `네이버 ${ratioPct}%` : "🥕 당근실매물 우선";
    const modeTxt = data.trade_mode === "parcel" ? "택배" : "직거래";
    $("#statMarginBasis").textContent = `${basisTxt} · ${modeTxt}`;

    $("#statExcludedTotal").textContent = `${stats.excluded_count}건`;
    $("#statExcludedBreakdown").textContent = `신선 ${stats.excluded_perishable} · 부피 ${stats.excluded_bulky}`;
    $("#watchedTabCount").textContent = String(stats.watched_count || 0);

    // 건기식 제외, 당근실거래 전용 및 저거래 숨김 설정 동기화
    state.excludeHff = Boolean(data.exclude_health_supplements);
    if ($("#chkExcludeHff")) {
      $("#chkExcludeHff").checked = state.excludeHff;
    }
    if (data.only_daangn_verified !== undefined && data.only_daangn_verified !== null) {
      state.onlyDaangnVerified = Boolean(data.only_daangn_verified);
      if ($("#chkOnlyDaangn")) {
        $("#chkOnlyDaangn").checked = state.onlyDaangnVerified;
      }
    }
    if (data.min_liquidity_score !== undefined && data.min_liquidity_score !== null) {
      const mlVal = Number(data.min_liquidity_score) > 0 ? String(Number(data.min_liquidity_score)) : "";
      state.minLiquidity = mlVal;
      if ($("#minLiquiditySelect")) {
        $("#minLiquiditySelect").value = mlVal;
      }
    }

    // Category Chips (플러스 마진 기준 카운트, 건기식 제외 시 해당 칩 숨김)
    let catList = stats.categories || [];
    let totalChipCount = profitableCnt;
    if (state.excludeHff) {
      const hffCat = catList.find((c) => c.name === "건강기능식품");
      if (hffCat) totalChipCount = Math.max(0, totalChipCount - hffCat.count);
      catList = catList.filter((c) => c.name !== "건강기능식품");
      if (state.selectedCategory === "건강기능식품") state.selectedCategory = "전체";
    }
    renderCategoryChips(catList, totalChipCount);
  }

  function renderCategoryChips(categories, totalAllowed) {
    const wrap = $("#categoryChips");
    const list = [{ name: "전체", count: totalAllowed }, ...categories];
    wrap.innerHTML = list
      .map((c) => {
        const active = state.selectedCategory === c.name ? "active" : "";
        return `<button class="cat-chip ${active}" data-cat="${esc(c.name)}">${esc(c.name)} (${c.count})</button>`;
      })
      .join("");
    wrap.querySelectorAll(".cat-chip").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.selectedCategory = btn.dataset.cat;
        renderCategoryChips(categories, totalAllowed);
        loadDeals();
      });
    });
  }

  // ---------- Deals List ----------
  async function loadDeals(allowFallback = true) {
    const params = new URLSearchParams({
      filter_status: "allowed",
      only_verified_store: "1",
      sort: state.sort,
      limit: "120",
    });
    if (state.selectedCategory && state.selectedCategory !== "전체") {
      params.set("category", state.selectedCategory);
    }
    if (state.searchQuery.trim()) {
      params.set("q", state.searchQuery.trim());
    }
    if (state.minProfit) {
      params.set("min_profit", state.minProfit);
    }
    if (state.minLiquidity) {
      params.set("min_liquidity", state.minLiquidity);
    }
    if (state.onlyDaangnVerified) {
      params.set("only_daangn_verified", "1");
    }
    if (state.onlyOnSale) {
      params.set("only_on_sale", "1");
    }
    if (state.hideProhibited) {
      params.set("hide_prohibited", "1");
    }
    if (state.excludeHff) {
      params.set("exclude_hff", "1");
    }

    const res = await api(`/api/products?${params.toString()}`);
    state.deals = res.items || [];
    if (
      allowFallback &&
      state.deals.length === 0 &&
      state.onlyDaangnVerified &&
      !state.searchQuery.trim() &&
      state.selectedCategory === "전체"
    ) {
      state.onlyDaangnVerified = false;
      if ($("#chkOnlyDaangn")) $("#chkOnlyDaangn").checked = false;
      showToast("당근 실거래 매물이 없어 실제매장가·네이버 수익 상품으로 자동 전환했습니다");
      await loadSummary();
      return loadDeals(false);
    }
    const scopeTxt = state.onlyDaangnVerified ? "당근실거래·실제매장가" : "실제매장가";
    const labelPrefix = state.minProfit === "1" ? `${scopeTxt} 꿀매` : state.minProfit ? `${won(state.minProfit)} 이상 ${scopeTxt}` : `${scopeTxt} 상품`;
    const liqSuffix = state.minLiquidity ? ` (거래 ${state.minLiquidity}점↑)` : "";
    $("#dealsCountLabel").textContent = `${labelPrefix} ${state.deals.length}건${liqSuffix}`;
    renderDealsList(
      $("#dealsList"),
      state.deals,
      "현재 조건에 맞는 안전 마진 상품이 없습니다. [🥕 당근실거래만]이나 최소 거래점수 조건을 조정해 보세요."
    );
  }

  function renderDealsList(container, items, emptyMessage) {
    if (!items.length) {
      container.innerHTML = `
        <div class="empty-state">
          <span class="empty-icon">🔎</span>
          <div>${esc(emptyMessage)}</div>
        </div>
      `;
      return;
    }

    container.innerHTML = items.map((p) => buildDealCardHtml(p)).join("");

    container.querySelectorAll(".deal-card").forEach((card) => {
      const pid = Number(card.dataset.id);
      card.addEventListener("click", () => openProductModal(pid));
    });

    container.querySelectorAll(".star-btn").forEach((btn) => {
      btn.addEventListener("click", async (e) => {
        e.stopPropagation();
        const pid = Number(btn.dataset.id);
        const nextVal = btn.dataset.watched !== "1";
        await api(`/api/products/${pid}`, {
          method: "PATCH",
          body: { is_watched: nextVal },
        });
        showToast(nextVal ? "⭐ 찜 목록에 추가했습니다" : "찜 목록에서 해제했습니다");
        await loadSummary();
        if (state.activeTab === "deals") loadDeals();
        if (state.activeTab === "ledger") loadWatched();
      });
    });
  }

  function buildLegalBadgeHtml(p) {
    const lvl = p.legal_warning_level || "NONE";
    if (lvl === "PROHIBITED") {
      return `<span class="badge badge-legal-prohibited" title="${esc(p.legal_warning_message || "")}">${esc(p.legal_warning_badge || "⛔ 법령판매금지")}</span>`;
    }
    if (lvl === "CAUTION") {
      return `<span class="badge badge-legal-caution" title="${esc(p.legal_warning_message || "")}">${esc(p.legal_warning_badge || "⚠️ 리셀주의")}</span>`;
    }
    return "";
  }

  function buildLegalAlertBoxHtml(obj) {
    const lvl = (obj && obj.legal_warning_level) || "NONE";
    if (lvl !== "PROHIBITED" && lvl !== "CAUTION") return "";
    const cls = lvl === "PROHIBITED" ? "prohibited" : "caution";
    const titlePrefix = lvl === "PROHIBITED" ? "⛔ 당근 거래 법령위반 경고" : "⚠️ C2C 리셀 법령 주의";
    return `
      <div class="legal-alert-box ${cls}">
        <strong>${titlePrefix} · ${esc(obj.legal_warning_badge || "")} (${esc(obj.legal_warning_law || "관련 법령")})</strong>
        <span>${esc(obj.legal_warning_message || "")}</span>
      </div>
    `;
  }

  function buildDealCardHtml(p) {
    const hasOfflinePrice = Boolean(p.costco_offline_price && Number(p.costco_offline_price) > 0);
    const isVerifiedStore = hasOfflinePrice && p.offline_price_source === "weeklycoco_store";
    const isManualStore = hasOfflinePrice && !isVerifiedStore;
    const effectiveCostco = hasOfflinePrice ? Number(p.costco_offline_price) : Number(p.costco_price || 0);
    const costcoLabel = isVerifiedStore
      ? "🏷️ 실제 매장가"
      : isManualStore
      ? "✏️ 입력 매장가"
      : "코스트코 가격";
    const costcoSub = isVerifiedStore
      ? p.source_type === "costco_offline_live"
        ? p.offline_price_date
          ? `매장전용 · ${p.offline_price_date}`
          : "매장전용 특가"
        : p.costco_price > effectiveCostco
        ? `온라인 ${won(p.costco_price)}`
        : p.offline_price_date
        ? `가격표 ${p.offline_price_date}`
        : "매장 가격표 확인"
      : isManualStore
      ? "매장 현장 입력"
      : p.costco_regular_price > p.costco_price
      ? `정가 ${won(p.costco_regular_price)}`
      : "확인된 가격";
    const profitCls = p.net_profit > 0 ? "profit-pos" : "profit-neg";
    const saleBadge =
      p.is_on_sale && p.costco_discount > 0
        ? `<span class="badge badge-sale">-${won(p.costco_discount)} 할인</span>`
        : "";
    const offlineBadge = isVerifiedStore
      ? `<span class="badge badge-store-verified">🏷️ 실제 매장가</span>`
      : isManualStore
      ? `<span class="badge badge-B">✏️ 매장가 입력</span>`
      : "";
    const legalBadge = buildLegalBadgeHtml(p);
    const liqBadge = buildLiquidityBadgeHtml(p);
    const demandStripHtml = buildDemandStripHtml(p);
    const cardExtraCls = p.legal_warning_level === "PROHIBITED" ? "legal-prohibited" : "";
    const weightTxt = p.weight_kg ? `${Number(p.weight_kg).toFixed(1)}kg` : "상온";
    const confTxt = p.naver_match_confidence ? `매칭 ${Math.round(p.naver_match_confidence)}%` : "미매칭";
    const thumbHtml = p.image_url
      ? `<img src="${esc(p.image_url)}" alt="" class="deal-thumb" loading="lazy" onerror="this.style.display='none'" />`
      : "";

    const hasDaangn = Number(p.daangn_listing_count || 0) > 0 && Number(p.daangn_median_price || 0) > 0;
    const usedExclCnt = Number(p.daangn_excluded_used_count || 0);
    const usedExclTxt = usedExclCnt > 0 ? ` · 중고 ${usedExclCnt}건 제외` : "";
    const daangnStripHtml = hasDaangn
      ? `<div class="daangn-strip">
           <span>🥕 당근 새상품 ${p.daangn_listing_count}건${usedExclTxt}</span>
           <span>최저 ${won(p.daangn_min_price)} · 중간 ${won(p.daangn_median_price)}</span>
         </div>`
      : `<div class="daangn-strip empty">
           <span>🥕 당근 새상품 매물 없음${usedExclTxt}</span>
           <span>네이버 비율 추정 (${won(p.expected_sale_price)})</span>
         </div>`;

    const basisSub =
      p.sale_price_source === "daangn_real"
        ? Number(p.daangn_listing_count || 0) >= 4
          ? "🥕 당근하위25%"
          : "🥕 당근최저기준"
        : `네이버추정`;

    return `
      <article class="deal-card ${cardExtraCls}" data-id="${p.id}">
        <div class="deal-top">
          <div class="badge-row">
            <span class="badge badge-${esc(p.grade)}">${gradeLabel(p.grade)}</span>
            <span class="badge badge-muted">${esc(p.category)}</span>
            ${liqBadge}
            ${legalBadge}
            ${saleBadge}
            ${offlineBadge}
          </div>
          <button class="star-btn ${p.is_watched ? "active" : ""}" data-id="${p.id}" data-watched="${p.is_watched ? "1" : "0"}" aria-label="찜하기">
            ${p.is_watched ? "★" : "☆"}
          </button>
        </div>

        <div class="deal-head-row">
          ${thumbHtml}
          <div class="deal-title-col">
            <h3 class="deal-title">${esc(p.name)}</h3>
            <div class="deal-meta-row">
              <span class="meta-pill">📦 ${esc(weightTxt)}</span>
              <span class="meta-pill">🎯 ${esc(confTxt)}</span>
              <span class="meta-pill">${p.sale_price_source === "daangn_real" ? "🥕 당근기준" : "🟢 네이버기준"}</span>
            </div>
          </div>
        </div>

        ${daangnStripHtml}
        ${demandStripHtml}

        <div class="price-strip">
          <div class="price-col">
            <span class="price-label">${esc(costcoLabel)}</span>
            <span class="price-val">${won(effectiveCostco)}</span>
            <span class="price-sub">${esc(costcoSub)}</span>
          </div>
          <div class="price-col">
            <span class="price-label">네이버 실구매가</span>
            <span class="price-val naver">${p.naver_lowest_price > 0 ? won(p.naver_lowest_price) : "미조회"}</span>
            <span class="price-sub">추천가 ${won(p.expected_sale_price)}</span>
          </div>
          <div class="price-col right">
            <span class="price-label">당근 예상순익</span>
            <span class="price-val ${profitCls}">${signedWon(p.net_profit)}</span>
            <span class="price-sub">${esc(basisSub)} (${Number(p.net_margin_rate || 0).toFixed(1)}%)</span>
          </div>
        </div>
      </article>
    `;
  }

  // ---------- Product Detail Modal ----------
  async function openProductModal(productId) {
    const res = await api(`/api/products/${productId}`);
    if (!res.ok || !res.item) return;
    const p = res.item;
    state.currentModalProduct = p;

    $("#modalHeaderBadges").innerHTML = `
      <span class="badge badge-${esc(p.grade)}">${gradeLabel(p.grade)}</span>
      <span class="badge badge-muted">${esc(p.category)}</span>
      ${buildLegalBadgeHtml(p)}
      ${p.is_on_sale && p.costco_discount > 0 ? `<span class="badge badge-sale">-${won(p.costco_discount)}</span>` : ""}
    `;

    const summary = state.summary || {};
    const defaultRatio = Math.round((summary.resale_price_ratio || 0.9) * 100);
    const shipping = Number(summary.shipping_cost || 0);
    const feeRate = Number(summary.platform_fee_rate || 0);
    const hasOfflineP = Boolean(p.costco_offline_price && Number(p.costco_offline_price) > 0);
    const isVerifiedOff = hasOfflineP && p.offline_price_source === "weeklycoco_store";
    const effectiveCostco = hasOfflineP ? Number(p.costco_offline_price) : Number(p.costco_price || 0);
    const costcoModalLabel = isVerifiedOff
      ? `(🏷️ 실제 매장 가격표${p.offline_price_date ? ` · ${p.offline_price_date}` : ""})`
      : hasOfflineP
      ? "(✏️ 직접입력 매장가)"
      : "(코스트코 확인가)";
    const naverLow = p.naver_lowest_price || 0;
    const daangnMed = Number(p.daangn_median_price || 0);
    const daangnMin = Number(p.daangn_min_price || 0);
    const daangnCnt = Number(p.daangn_listing_count || 0);
    const daangnUsedExcl = Number(p.daangn_excluded_used_count || 0);
    const maxPrice = Math.max(effectiveCostco, naverLow, daangnMed, p.expected_sale_price || 0, 1);

    const naverSearchUrl =
      p.naver_matched_url ||
      `https://search.shopping.naver.com/search/all?query=${encodeURIComponent(p.name)}`;
    const daangnSearchUrl =
      p.daangn_search_url ||
      `https://www.daangn.com/kr/search/buy-sell/?q=${encodeURIComponent(p.name)}`;

    const daangnListHtml = (p.daangn_top_listings || []).length
      ? p.daangn_top_listings
          .map(
            (d) => `
          <a class="match-link-item" href="${esc(d.url || daangnSearchUrl)}" target="_blank" rel="noopener">
            <div>
              <div class="match-title">${d.is_unopened ? "✨[미개봉] " : ""}${esc(d.title)}</div>
              <div class="match-mall">📍 ${esc(d.region || "전국")} · ${esc(d.created_at || "판매중")} · 일치 ${Math.round(d.confidence || 0)}%</div>
            </div>
            <div class="match-price" style="color:var(--primary);">${won(d.price)} ↗</div>
          </a>
        `
          )
          .join("")
      : `<a class="match-link-item" href="${esc(daangnSearchUrl)}" target="_blank" rel="noopener">
          <div>
            <div class="match-title">현재 동일 규격 당근 실매물이 없습니다</div>
            <div class="match-mall">당근마켓에서 직접 검색해 경쟁 매물 확인하기</div>
          </div>
          <div class="match-price" style="color:var(--primary);">검색 ↗</div>
        </a>`;

    const matchesHtml = (p.naver_top_matches || []).length
      ? p.naver_top_matches
          .map(
            (m) => `
          <a class="match-link-item" href="${esc(m.link || naverSearchUrl)}" target="_blank" rel="noopener">
            <div>
              <div class="match-title">${esc(m.title)}</div>
              <div class="match-mall">${esc(m.mall_name)} · 일치도 ${Math.round(m.confidence || 0)}%</div>
            </div>
            <div class="match-price">${won(m.lprice)} ↗</div>
          </a>
        `
          )
          .join("")
      : `<a class="match-link-item" href="${esc(naverSearchUrl)}" target="_blank" rel="noopener">
          <div>
            <div class="match-title">네이버 쇼핑에서 직접 최저가 확인하기</div>
            <div class="match-mall">새 창에서 검색 결과 열기</div>
          </div>
          <div class="match-price">검색 ↗</div>
        </a>`;

    const costcoLinkHtml = p.costco_url
      ? `<a href="${esc(p.costco_url)}" target="_blank" rel="noopener" class="meta-pill" style="color:var(--costco-blue);font-weight:700;text-decoration:none;">🛒 코스트코 페이지 ↗</a>`
      : "";
    const priceTagLinkHtml = p.offline_price_tag_url
      ? `<a href="${esc(p.offline_price_tag_url)}" target="_blank" rel="noopener" class="meta-pill" style="background:rgba(0,93,170,0.12);color:var(--costco-blue);font-weight:700;text-decoration:none;">🏷️ 실제 매장 가격표 사진 ↗</a>`
      : "";
    const weeklyCocoLinkHtml = p.offline_source_url
      ? `<a href="${esc(p.offline_source_url)}" target="_blank" rel="noopener" class="meta-pill" style="color:var(--text);font-weight:700;text-decoration:none;">📊 주간코코 매장가 이력 ↗</a>`
      : "";

    const legalAlertHtml = buildLegalAlertBoxHtml(p);
    const daangnCompareBarHtml =
      daangnCnt > 0 && daangnMin > 0
        ? `<div class="compare-row">
             <div class="compare-head">
               <span>🥕 당근 새상품 최저가 (${daangnCnt}건 · 중간 ${won(daangnMed)})</span>
               <span class="accent-text">${won(daangnMin)}</span>
             </div>
             <div class="bar-track"><div class="bar-fill daangn" style="width:${Math.min(100, Math.round((daangnMin / maxPrice) * 100))}%"></div></div>
           </div>`
        : "";

    const productPhotos = collectProductPhotos(p);
    const photoCardsHtml = productPhotos.length
      ? `<div class="photo-helper-scroll" id="modalPhotoGallery">
          ${productPhotos
            .map(
              (ph, idx) => `
            <div class="photo-ref-card ${idx === 0 ? "selected" : ""}" data-photo-idx="${idx}" data-photo-url="${esc(ph.url)}">
              <img src="${esc(ph.url)}" alt="${esc(ph.label)}" class="photo-ref-thumb" loading="lazy" />
              <span class="photo-ref-tag">${esc(ph.label)}</span>
              <button type="button" class="photo-ref-save" data-save-url="${esc(ph.url)}" data-save-idx="${idx}">📥 저장</button>
            </div>
          `
            )
            .join("")}
        </div>`
      : `<p class="field-hint" style="margin:0;">수집된 참고 사진이 없습니다. 아래 카메라 버튼으로 실물 사진을 바로 촬영하세요.</p>`;

    const initialSalePrice = Number(p.expected_sale_price || 0);
    const initialTitle = `[새상품] ${p.name} (미개봉)`;

    $("#modalBody").innerHTML = `
      ${legalAlertHtml}

      <div>
        <h2 style="margin:0 0 6px;font-size:17px;line-height:1.35;">${esc(p.name)}</h2>
        ${p.description ? `<p class="subtext" style="margin-bottom:6px;">${esc(p.description)}</p>` : ""}
        <div class="deal-meta-row">
          <span class="meta-pill">✅ ${esc(p.exclude_reason || "상온/휴대 가능")}</span>
          ${p.weight_kg ? `<span class="meta-pill">⚖️ ${Number(p.weight_kg).toFixed(2)}kg</span>` : ""}
          ${p.dimension_sum_cm ? `<span class="meta-pill">📐 세변합 ${Math.round(p.dimension_sum_cm)}cm</span>` : ""}
          ${priceTagLinkHtml}
          ${weeklyCocoLinkHtml}
          ${costcoLinkHtml}
        </div>
      </div>

      <!-- 가격 비교 시각화 (코스트코 vs 당근 실매물 vs 네이버 최저가) -->
      <div class="detail-section">
        <h4>💰 3단 가격 비교 (코스트코 · 당근 · 네이버)</h4>
        <div class="compare-bar-wrap">
          <div class="compare-row">
            <div class="compare-head">
              <span>코스트코 매입가 ${esc(costcoModalLabel)}</span>
              <span>${won(effectiveCostco)}</span>
            </div>
            <div class="bar-track"><div class="bar-fill costco" style="width:${Math.min(100, Math.round((effectiveCostco / maxPrice) * 100))}%"></div></div>
          </div>
          ${daangnCompareBarHtml}
          <div class="compare-row">
            <div class="compare-head">
              <span>당근 추천 판매가 (${p.sale_price_source === "daangn_real" ? "실매물기준" : `<span id="simRatioText">${defaultRatio}</span>%`})</span>
              <span class="accent-text" id="simSalePrice">${won(p.expected_sale_price)}</span>
            </div>
            <div class="bar-track"><div class="bar-fill karrot" id="simKarrotBar" style="width:${Math.min(100, Math.round(((p.expected_sale_price || 0) / maxPrice) * 100))}%"></div></div>
          </div>
          <div class="compare-row">
            <div class="compare-head">
              <span>네이버 최저가</span>
              <span class="profit-text">${naverLow > 0 ? won(naverLow) : "미조회"}</span>
            </div>
            <div class="bar-track"><div class="bar-fill naver" style="width:${Math.min(100, Math.round((naverLow / maxPrice) * 100))}%"></div></div>
          </div>
        </div>
      </div>

      ${buildDemandModalSectionHtml(p)}

      <!-- 당근 실제 새상품 경쟁 매물 TOP 3 (중고 제외) -->
      <div class="detail-section">
        <div class="row-between" style="margin-bottom:8px;">
          <h4 style="margin:0;">🥕 당근 새상품(미개봉) 매물 (${daangnCnt}건${daangnUsedExcl > 0 ? ` · 중고 ${daangnUsedExcl}건 제외` : ""})</h4>
          <a href="${esc(daangnSearchUrl)}" target="_blank" rel="noopener" style="font-size:12px;font-weight:700;color:var(--primary);text-decoration:none;">당근에서 보기 ↗</a>
        </div>
        ${daangnListHtml}
      </div>

      <!-- 실시간 당근 판매가 시뮬레이터 -->
      <div class="detail-section">
        <div class="row-between">
          <h4>🎚️ 당근 판매가 시뮬레이터</h4>
          <strong class="profit-text" id="simNetProfit">${signedWon(p.net_profit)} (${Number(p.net_margin_rate || 0).toFixed(1)}%)</strong>
        </div>
        <input type="range" id="simRatioSlider" min="75" max="100" step="1" value="${defaultRatio}" />
        <div class="row-between" style="font-size:12px;color:var(--text-muted);margin-top:4px;">
          <span>구매자 절약: <strong id="simBuyerSave">${won(Math.max(0, naverLow - (p.expected_sale_price || 0)))}</strong></span>
          <span>비용(배송+수수료): <strong id="simCosts">${won(shipping + Math.round((p.expected_sale_price || 0) * feeRate))}</strong></span>
        </div>
      </div>

      <!-- 오프라인 매장가 수정 -->
      <div class="detail-section">
        <h4>🏪 코스트코 오프라인 매장가 / 최저가 보정</h4>
        <div class="form-row-2">
          <div class="form-group">
            <label for="modalOfflinePrice">실제 매장가 (원)</label>
            <input type="number" id="modalOfflinePrice" value="${p.costco_offline_price || ""}" placeholder="${p.costco_price}" />
          </div>
          <div class="form-group">
            <label for="modalNaverPrice">네이버 최저가 보정</label>
            <input type="number" id="modalNaverPrice" value="${p.naver_lowest_price || ""}" placeholder="직접 수정 가능" />
          </div>
        </div>
        <button id="btnSaveModalPrices" class="btn btn-secondary btn-block" style="margin-top:8px;">
          💾 수정 가격 반영 및 순이익 재계산
        </button>
      </div>

      <!-- 네이버 매칭 검증 링크 -->
      <div class="detail-section">
        <div class="row-between" style="margin-bottom:8px;">
          <h4 style="margin:0;">🟢 네이버 최저가 매칭 검증</h4>
          <a href="${esc(naverSearchUrl)}" target="_blank" rel="noopener" style="font-size:12px;font-weight:700;color:var(--naver-green);text-decoration:none;">네이버에서 보기 ↗</a>
        </div>
        ${matchesHtml}
      </div>

      <!-- 당근마켓 사진 & 판매글 초고속 등록 도우미 -->
      <div class="detail-section">
        <div class="row-between" style="margin-bottom:8px;">
          <h4 style="margin:0;">📸 당근 사진 · 판매글 초고속 등록</h4>
          <span class="badge badge-muted">1:1 자동정리</span>
        </div>

        ${photoCardsHtml}

        <div class="camera-action-row">
          <button type="button" id="btnDaangnCamera" class="btn btn-secondary">📸 실물 사진 찍기</button>
          <button type="button" id="btnDaangnGallery" class="btn btn-secondary">🖼️ 갤러리 선택</button>
          <input type="file" id="daangnCameraInput" accept="image/*" capture="environment" multiple class="hidden" />
          <input type="file" id="daangnGalleryInput" accept="image/*" multiple class="hidden" />
        </div>

        <label class="checkbox-row" style="margin-top:8px;font-size:12px;">
          <input type="checkbox" id="chkPhotoBadge" />
          <span>사진 좌상단에 '✨ 미개봉 새상품' 배지 넣기</span>
        </label>

        <div id="takenPhotosWrap" class="taken-photos-wrap hidden"></div>

        <div class="karrot-quick-chips">
          <button type="button" id="btnCopyKarrotTitle" class="btn btn-outline">📋 제목 복사</button>
          <button type="button" id="btnCopyKarrotPrice" class="btn btn-outline">💰 가격 복사</button>
          <button type="button" id="btnCopyKarrotInline" class="btn btn-outline">📝 본문 복사</button>
        </div>

        <div id="karrotPostPreview" class="karrot-preview">${esc(p.karrot_post ? p.karrot_post.full_text : "")}</div>

        <div class="action-grid" style="margin-top:8px;">
          <button type="button" id="btnSharePhotoAndText" class="btn btn-secondary">📤 사진+글 저장·공유</button>
          <button type="button" id="btnOpenDaangnPost" class="btn btn-primary">🥕 글복사 + 당근열기 ↗</button>
        </div>
        <p class="field-hint" style="margin:7px 0 0;">
          💡 당근 정책상 실물 사진 1장 이상 첨부를 권장합니다. 위 [실물 사진 찍기]로 찍으면 1:1 정사각형으로 자동 정리되어 바로 저장·공유할 수 있습니다.
        </p>
      </div>

      <!-- 하단 원클릭 액션 -->
      <div class="sticky-sheet-actions">
        <button id="btnModalWatch" class="btn btn-secondary">${p.is_watched ? "★ 찜해제" : "☆ 찜하기"}</button>
        <button id="btnModalAddLedger" class="btn btn-secondary">📒 매입기록</button>
        <button id="btnModalCopyKarrot" class="btn btn-primary">🥕 글복사·당근</button>
      </div>
    `;

    // 슬라이더 실시간 시뮬레이션
    const slider = $("#simRatioSlider");
    let currentSalePrice = initialSalePrice;
    slider.addEventListener("input", () => {
      const pct = Number(slider.value);
      const salePrice = roundMarketPrice(naverLow * (pct / 100));
      currentSalePrice = salePrice;
      const fee = Math.round(salePrice * feeRate);
      const net = salePrice - effectiveCostco - shipping - fee;
      const roi = effectiveCostco > 0 ? (net / effectiveCostco) * 100 : 0;
      const save = Math.max(0, naverLow - salePrice);

      const ratioEl = $("#simRatioText");
      if (ratioEl) ratioEl.textContent = String(pct);
      $("#simSalePrice").textContent = won(salePrice);
      $("#simKarrotBar").style.width = `${Math.min(100, Math.round((salePrice / maxPrice) * 100))}%`;
      $("#simNetProfit").textContent = `${signedWon(net)} (${roi.toFixed(1)}%)`;
      $("#simBuyerSave").textContent = won(save);
      $("#simCosts").textContent = won(shipping + fee);

      // 당근 판매글 가격도 즉시 갱신
      const loc = (state.settings && state.settings.karrot_location) || "직거래 희망 (장소 협의 가능)";
      const compareLine =
        naverLow > salePrice && save >= 1000
          ? `• 네이버 최저가(${naverLow.toLocaleString("ko-KR")}원)보다 ${save.toLocaleString("ko-KR")}원 저렴하게 내놓습니다!\n`
          : "";
      $("#karrotPostPreview").textContent =
        `[새상품] ${p.name} (미개봉)\n\n` +
        `코스트코에서 구매한 정품 미개봉 새상품입니다.\n필요하신 분 저렴하게 가져가세요!\n\n` +
        `• 판매가: ${salePrice.toLocaleString("ko-KR")}원\n` +
        compareLine +
        `• 상태: 완전 미개봉 새제품 (보관 상태 깨끗함)\n` +
        `• 거래방식: ${loc}\n• 비대면 문고리 거래도 가능합니다.\n\n편하게 채팅 주세요 :)`;
    });

    // 가격 보정 저장
    $("#btnSaveModalPrices").addEventListener("click", async () => {
      const offVal = $("#modalOfflinePrice").value.trim();
      const navVal = $("#modalNaverPrice").value.trim();
      const payload = {
        costco_offline_price: offVal ? Number(offVal) : null,
        offline_price_source: offVal ? "manual" : "",
      };
      if (navVal && Number(navVal) > 0) {
        payload.naver_lowest_price = Number(navVal);
      }
      await api(`/api/products/${p.id}`, { method: "PATCH", body: payload });
      showToast("가격이 반영되어 순이익이 재계산되었습니다");
      await loadSummary();
      if (
        state.onlyDaangnVerified &&
        Number(state.summary?.stats?.allowed_count || 0) === 0 &&
        Number(state.summary?.stats?.total_products || 0) > 0
      ) {
        state.onlyDaangnVerified = false;
        if ($("#chkOnlyDaangn")) $("#chkOnlyDaangn").checked = false;
        await loadSummary();
        showToast("당근 실거래 매물이 없어 실제매장가·네이버 수익 상품을 자동 표시합니다");
      }
      await loadDeals();
      openProductModal(p.id);
    });

    // 당근 사진 도우미 (참고사진 1탭 저장 + 카메라 실물 1:1 자동정리 + 모바일 공유)
    const fileBase = sanitizeFileBase(p.name);
    let selectedPhotoUrl = productPhotos.length ? productPhotos[0].url : "";
    let takenPhotos = []; // { file, previewUrl }

    const renderTakenPhotos = () => {
      const wrap = $("#takenPhotosWrap");
      if (!wrap) return;
      if (!takenPhotos.length) {
        wrap.classList.add("hidden");
        wrap.innerHTML = "";
        return;
      }
      wrap.classList.remove("hidden");
      wrap.innerHTML = takenPhotos
        .map(
          (tp, idx) => `
          <div class="taken-photo-item">
            <img src="${tp.previewUrl}" alt="실물사진 ${idx + 1}" />
            <button type="button" class="taken-photo-del" data-del-idx="${idx}" aria-label="삭제">✕</button>
          </div>
        `
        )
        .join("");
      wrap.querySelectorAll(".taken-photo-del").forEach((btn) => {
        btn.addEventListener("click", () => {
          const i = Number(btn.dataset.delIdx);
          const removed = takenPhotos.splice(i, 1)[0];
          if (removed) URL.revokeObjectURL(removed.previewUrl);
          renderTakenPhotos();
        });
      });
    };

    const handlePickedFiles = async (fileList) => {
      const rawFiles = Array.from(fileList || []).filter((f) => f.type.startsWith("image/"));
      if (!rawFiles.length) return;
      const addBadge = Boolean($("#chkPhotoBadge") && $("#chkPhotoBadge").checked);
      showToast(`📸 사진 ${rawFiles.length}장 당근용 1:1 정리 중...`);
      for (let i = 0; i < rawFiles.length; i++) {
        try {
          const sqFile = await makeSquareJpegFile(
            rawFiles[i],
            `${fileBase}_real_${takenPhotos.length + 1}.jpg`,
            { fitMode: "cover", addBadge }
          );
          takenPhotos.push({ file: sqFile, previewUrl: URL.createObjectURL(sqFile) });
        } catch (_) {}
      }
      renderTakenPhotos();
      showToast(`✅ 당근용 1:1 실물 사진 ${takenPhotos.length}장 준비 완료!`);
    };

    $("#btnDaangnCamera").addEventListener("click", () => $("#daangnCameraInput").click());
    $("#btnDaangnGallery").addEventListener("click", () => $("#daangnGalleryInput").click());
    $("#daangnCameraInput").addEventListener("change", (e) => {
      handlePickedFiles(e.target.files);
      e.target.value = "";
    });
    $("#daangnGalleryInput").addEventListener("change", (e) => {
      handlePickedFiles(e.target.files);
      e.target.value = "";
    });

    const saveRefPhoto = async (url, idx) => {
      const addBadge = Boolean($("#chkPhotoBadge") && $("#chkPhotoBadge").checked);
      try {
        const f = await fetchRemotePhotoAsFile(url, `${fileBase}_${idx + 1}.jpg`, addBadge);
        triggerDownloadFile(f);
        showToast("📥 1:1 당근용 사진이 저장되었습니다!");
      } catch (_) {
        window.open(url, "_blank", "noopener");
        showToast("📱 새 창에서 사진을 길게 눌러 저장하세요!");
      }
    };

    const galleryEl = $("#modalPhotoGallery");
    if (galleryEl) {
      galleryEl.querySelectorAll(".photo-ref-card").forEach((card) => {
        const thumb = card.querySelector(".photo-ref-thumb");
        if (thumb) {
          thumb.addEventListener("click", () => {
            galleryEl.querySelectorAll(".photo-ref-card").forEach((c) => c.classList.remove("selected"));
            card.classList.add("selected");
            selectedPhotoUrl = card.dataset.photoUrl || "";
          });
        }
        const saveBtn = card.querySelector(".photo-ref-save");
        if (saveBtn) {
          saveBtn.addEventListener("click", (e) => {
            e.stopPropagation();
            saveRefPhoto(saveBtn.dataset.saveUrl, Number(saveBtn.dataset.saveIdx || 0));
          });
        }
      });
    }

    // 당근글 항목별 복사 (제목 / 가격 / 본문)
    const getKarrotBodyOnly = () => {
      const full = $("#karrotPostPreview").textContent || "";
      const parts = full.split(/\n\n/);
      return parts.length > 1 ? parts.slice(1).join("\n\n") : full;
    };

    $("#btnCopyKarrotTitle").addEventListener("click", async () => {
      const ok = await copyToClipboard(initialTitle);
      showToast(ok ? "📋 당근 제목이 복사되었습니다!" : "복사에 실패했습니다");
    });

    $("#btnCopyKarrotPrice").addEventListener("click", async () => {
      const priceStr = String(currentSalePrice || initialSalePrice || 0);
      const ok = await copyToClipboard(priceStr);
      showToast(ok ? `💰 판매가(${Number(priceStr).toLocaleString("ko-KR")})가 복사되었습니다!` : "복사에 실패했습니다");
    });

    const doCopy = async () => {
      const txt = getKarrotBodyOnly();
      const ok = await copyToClipboard(txt);
      showToast(ok ? "📝 당근 판매 본문이 복사되었습니다!" : "복사에 실패했습니다");
    };
    $("#btnCopyKarrotInline").addEventListener("click", doCopy);

    // 사진 + 글 한 번에 저장/공유
    $("#btnSharePhotoAndText").addEventListener("click", async () => {
      const fullText = $("#karrotPostPreview").textContent || "";
      await copyToClipboard(fullText);
      const addBadge = Boolean($("#chkPhotoBadge") && $("#chkPhotoBadge").checked);

      let filesToUse = takenPhotos.map((tp) => tp.file);
      if (!filesToUse.length && selectedPhotoUrl) {
        try {
          const refFile = await fetchRemotePhotoAsFile(selectedPhotoUrl, `${fileBase}_1.jpg`, addBadge);
          filesToUse = [refFile];
        } catch (_) {
          window.open(selectedPhotoUrl, "_blank", "noopener");
          showToast("📋 글 복사 완료! 새 창 사진을 길게 눌러 저장하세요");
          return;
        }
      }

      if (!filesToUse.length) {
        showToast("📋 판매글은 복사했습니다! [실물 사진 찍기]로 사진을 추가해 보세요");
        return;
      }

      if (navigator.canShare && navigator.canShare({ files: filesToUse })) {
        try {
          await navigator.share({
            files: filesToUse,
            title: initialTitle,
            text: fullText,
          });
          showToast("✅ 사진+글 공유 완료! (판매글도 클립보드에 복사됨)");
          return;
        } catch (err) {
          if (err && err.name === "AbortError") return;
        }
      }

      filesToUse.forEach((f) => triggerDownloadFile(f));
      showToast(`📥 사진 ${filesToUse.length}장 저장 + 판매글 복사 완료!`);
    });

    // 글 복사 후 당근 열기
    const openDaangnWithCopy = async () => {
      const txt = $("#karrotPostPreview").textContent || "";
      await copyToClipboard(txt);
      showToast("🥕 판매글 복사 완료! 당근에서 사진 첨부 후 붙여넣기 하세요");
      window.open("https://www.daangn.com/kr/buy-sell/", "_blank", "noopener");
    };
    $("#btnOpenDaangnPost").addEventListener("click", openDaangnWithCopy);
    $("#btnModalCopyKarrot").addEventListener("click", openDaangnWithCopy);

    // 찜하기
    $("#btnModalWatch").addEventListener("click", async () => {
      const next = !p.is_watched;
      await api(`/api/products/${p.id}`, { method: "PATCH", body: { is_watched: next } });
      showToast(next ? "⭐ 찜 목록에 추가했습니다" : "찜 해제했습니다");
      await loadSummary();
      if (
        state.onlyDaangnVerified &&
        Number(state.summary?.stats?.allowed_count || 0) === 0 &&
        Number(state.summary?.stats?.total_products || 0) > 0
      ) {
        state.onlyDaangnVerified = false;
        if ($("#chkOnlyDaangn")) $("#chkOnlyDaangn").checked = false;
        await loadSummary();
        showToast("당근 실거래 매물이 없어 실제매장가·네이버 수익 상품을 자동 표시합니다");
      }
      await loadDeals();
      openProductModal(p.id);
    });

    // 매입 장부 등록
    $("#btnModalAddLedger").addEventListener("click", async () => {
      const pct = Number(slider.value);
      const targetPrice = roundMarketPrice(naverLow * (pct / 100)) || p.expected_sale_price;
      await api("/api/ledger", {
        method: "POST",
        body: {
          product_id: p.id,
          product_name: p.name,
          buy_price: effectiveCostco,
          target_sell_price: targetPrice,
          shipping_cost: shipping,
          quantity: 1,
          channel: summary.trade_mode === "parcel" ? "당근 택배" : "당근 직거래",
        },
      });
      showToast("📒 매입·판매 장부에 등록되었습니다!");
    });

    $("#detailModal").classList.remove("hidden");
  }

  function closeModal() {
    $("#detailModal").classList.add("hidden");
    state.currentModalProduct = null;
  }

  // ---------- Quick Store Calculator ----------
  function initQuickCalc() {
    $$("[data-calc-sample]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const [name, price] = btn.dataset.calcSample.split("|");
        $("#calcName").value = name;
        $("#calcCostcoPrice").value = price;
        $("#calcNaverOverride").value = "";
        $("#quickCalcForm").requestSubmit();
      });
    });

    $("#quickCalcForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      const btn = $("#btnRunCalc");
      btn.disabled = true;
      btn.textContent = "분석 중...";
      try {
        const res = await api("/api/quick-check", {
          method: "POST",
          body: {
            name: $("#calcName").value.trim(),
            costco_price: Number($("#calcCostcoPrice").value),
            naver_price_override: $("#calcNaverOverride").value ? Number($("#calcNaverOverride").value) : null,
            save_to_db: $("#calcSaveDb").checked,
          },
        });
        renderCalcResult(res);
        if (res.saved_product_id) {
          await loadSummary();
        }
      } catch (err) {
        showToast(err.message || "분석 중 오류가 발생했습니다");
      } finally {
        btn.disabled = false;
        btn.textContent = "⚡ 필터 검사 & 네이버 최저가 즉시 계산";
      }
    });
  }

  function renderCalcResult(res) {
    const area = $("#calcResultArea");
    area.classList.remove("hidden");

    const f = res.filter;
    const legal = res.legal || {};
    const n = res.naver || {};
    const d = res.daangn || {};
    const m = res.margin;
    const legalBoxHtml = buildLegalAlertBoxHtml(legal);

    if (!f.allowed) {
      area.innerHTML = `
        <div class="card" style="border-color:rgba(224,49,49,0.45);background:var(--danger-soft);">
          ${legalBoxHtml ? `<div style="margin-bottom:10px;">${legalBoxHtml}</div>` : ""}
          <div class="badge-row" style="margin-bottom:8px;">
            <span class="badge badge-danger">⛔ 리셀 제외 대상 (${esc(f.category_code)})</span>
            <span class="badge badge-muted">${esc(res.category)}</span>
          </div>
          <h3 style="margin:0 0 6px;">${esc(res.name)}</h3>
          <p class="danger-text" style="margin:0;font-weight:700;">제외 사유: ${esc(f.reason)}</p>
          <p class="subtext" style="margin-top:8px;">신선식품(고기·생선·청과·냉장/냉동) 또는 운반이 어려운 대형·고중량 상품은 자동으로 걸러집니다.</p>
        </div>
      `;
      return;
    }

    const naverPrice = n.effective_naver_price || 0;
    const daangnCnt = Number(d.daangn_listing_count || 0);
    const daangnMed = Number(d.daangn_median_price || 0);
    const daangnMin = Number(d.daangn_min_price || 0);
    const daangnUrl = d.daangn_search_url || `https://www.daangn.com/kr/search/buy-sell/?q=${encodeURIComponent(res.name)}`;
    const daangnStrip =
      daangnCnt > 0 && daangnMed > 0
        ? `<div class="daangn-strip" style="margin-bottom:10px;"><span>🥕 당근 실매물 ${daangnCnt}건</span><span>중간 ${won(daangnMed)} · 최저 ${won(daangnMin)}</span></div>`
        : `<div class="daangn-strip empty" style="margin-bottom:10px;"><span>🥕 당근 동일매물 없음</span><span>네이버 비율로 추정</span></div>`;

    const liq = res.liquidity
      ? { ...res.liquidity, daangn_listing_count: daangnCnt }
      : null;
    const calcDemandHtml = liq ? `<div style="margin-bottom:10px;">${buildDemandStripHtml(liq)}</div>` : "";

    area.innerHTML = `
      <div class="card">
        ${legalBoxHtml ? `<div style="margin-bottom:10px;">${legalBoxHtml}</div>` : ""}
        <div class="badge-row" style="margin-bottom:8px;">
          <span class="badge badge-${esc(m.grade)}">${gradeLabel(m.grade)}</span>
          <span class="badge badge-A">✅ 신선·부피 통과</span>
          ${liq ? buildLiquidityBadgeHtml(liq) : ""}
          ${buildLegalBadgeHtml(legal)}
        </div>
        <h3 style="margin:0 0 6px;">${esc(res.name)}</h3>
        <div class="deal-meta-row" style="margin-bottom:10px;">
          <span class="meta-pill">카테고리: ${esc(res.category)}</span>
          <span class="meta-pill">${esc(f.reason)}</span>
        </div>
        ${daangnStrip}
        ${calcDemandHtml}
        <div class="price-strip" style="margin-bottom:12px;">
          <div class="price-col">
            <span class="price-label">코스트코가</span>
            <span class="price-val">${won(m.effective_costco_price)}</span>
          </div>
          <div class="price-col">
            <span class="price-label">네이버 최저가</span>
            <span class="price-val naver">${naverPrice > 0 ? won(naverPrice) : "직접확인"}</span>
          </div>
          <div class="price-col right">
            <span class="price-label">당근 예상순익</span>
            <span class="price-val ${m.net_profit > 0 ? "profit-pos" : "profit-neg"}">${m.expected_sale_price > 0 ? signedWon(m.net_profit) : "-"}</span>
            <span class="price-sub">${m.expected_sale_price > 0 ? `추천판매 ${won(m.expected_sale_price)}` : ""}</span>
          </div>
        </div>
        <div class="action-grid">
          <a href="${esc(n.search_url || "#")}" target="_blank" rel="noopener" class="btn btn-secondary" style="text-decoration:none;">
            🟢 네이버 열기 ↗
          </a>
          <a href="${esc(daangnUrl)}" target="_blank" rel="noopener" class="btn btn-secondary" style="text-decoration:none;">
            🥕 당근 실매물 ↗
          </a>
        </div>
        ${
          res.saved_product_id
            ? `<button class="btn btn-primary btn-block" id="btnCalcOpenDetail" style="margin-top:8px;">🔍 상세 · 당근 판매글 생성</button>`
            : ""
        }
      </div>
    `;

    const detailBtn = $("#btnCalcOpenDetail");
    if (detailBtn && res.saved_product_id) {
      detailBtn.addEventListener("click", () => openProductModal(res.saved_product_id));
    }
  }

  // ---------- Sync, Live Progress Polling & Bulk Import ----------
  let syncPollTimer = null;
  let lastSyncWasRunning = false;

  function updateLiveSyncBanner(st) {
    const banner = $("#liveSyncBanner");
    if (!banner || !st) return;
    if (st.running) {
      banner.classList.remove("hidden");
      const total = Number(st.total || 0);
      const curr = Number(st.current || 0);
      const pct = total > 0 ? Math.min(100, Math.round((curr / total) * 100)) : 12;
      const itemTxt = st.current_item_name ? ` · ${st.current_item_name}` : "";
      $("#liveSyncText").textContent = `🔄 ${st.stage === "fetching_costco" ? "코스트코 할인 상품 수집 중..." : `네이버 최저가 실시간 파싱 중${itemTxt}`}`;
      $("#liveSyncCounter").textContent = total > 0 ? `${curr}/${total} (${pct}%)` : "수집 중";
      $("#liveSyncProgressFill").style.width = `${pct}%`;
      startSyncPolling();
    } else {
      banner.classList.add("hidden");
      if (lastSyncWasRunning) {
        lastSyncWasRunning = false;
        showToast("✅ 실시간 코스트코·네이버 자동 업데이트 완료!");
        loadSummary();
        if (state.activeTab === "deals") loadDeals();
        if (state.activeTab === "sync") loadSyncLogs();
        if (state.activeTab === "settings") loadExcludedProducts();
      }
    }
    lastSyncWasRunning = Boolean(st.running);
  }

  function startSyncPolling() {
    if (syncPollTimer) return;
    syncPollTimer = setInterval(async () => {
      try {
        const res = await api("/api/sync/status");
        const st = res.status;
        updateLiveSyncBanner(st);
        const box = $("#syncResultBox");
        if (box && !box.classList.contains("hidden") && st) {
          if (st.running) {
            box.classList.remove("ok", "err");
            box.textContent = `⏳ 실시간 파싱 중 (${st.current}/${st.total}) · ${st.current_item_name || st.message}`;
          } else {
            box.classList.add(st.stage === "error" ? "err" : "ok");
            box.textContent = `${st.stage === "error" ? "❌" : "✅"} ${st.message || "업데이트 완료"}`;
          }
        }
        if (st && st.running && state.activeTab === "deals" && st.current > 0 && st.current % 6 === 0) {
          loadDeals();
        }
        if (!st || !st.running) {
          clearInterval(syncPollTimer);
          syncPollTimer = null;
        }
      } catch (_) {
        clearInterval(syncPollTimer);
        syncPollTimer = null;
      }
    }, 1800);
  }

  async function triggerSync(mode) {
    const box = $("#syncResultBox");
    if (box) {
      box.classList.remove("hidden", "ok", "err");
      box.textContent = "⏳ 코스트코 시세 및 네이버 최저가를 실시간 직접 파싱 중입니다...";
    }
    try {
      const res = await api("/api/sync", { method: "POST", body: { mode, async: true } });
      if (staticRuntime.enabled) {
        if (box) {
          box.classList.add("ok");
          box.textContent = `✅ ${res.message}`;
        }
        showToast(res.message || "최신 데이터를 불러왔습니다!");
        await loadSummary();
        await loadDeals();
        return;
      }
      showToast(res.already_running ? "이미 자동 업데이트가 진행 중입니다" : "⚡ 실시간 코스트코·네이버 파싱 시작!");
      if (res.status) {
        updateLiveSyncBanner(res.status);
      }
      startSyncPolling();
    } catch (err) {
      if (box) {
        box.classList.add("err");
        box.textContent = `❌ ${err.message}`;
      }
    }
  }

  async function loadSyncLogs() {
    const res = await api("/api/sync-logs");
    const list = $("#syncLogsList");
    const items = res.items || [];
    if (!items.length) {
      list.innerHTML = `<p class="subtext">아직 동기화 기록이 없습니다.</p>`;
      return;
    }
    list.innerHTML = items
      .map(
        (lg) => `
      <div class="log-item">
        <div class="row-between">
          <span class="badge badge-muted">${esc(lg.source)}</span>
          <span class="log-time">${esc((lg.finished_at || "").replace("T", " ").slice(0, 19))}</span>
        </div>
        <div style="font-size:13px;font-weight:600;">${esc(lg.message)}</div>
      </div>
    `
      )
      .join("");
  }

  function initSyncTab() {
    $("#btnSyncAuto").addEventListener("click", () => triggerSync("auto"));
    $("#btnSyncNaver").addEventListener("click", () => triggerSync("refresh_naver"));

    $("#btnFillBulkExample").addEventListener("click", () => {
      $("#bulkText").value = [
        "브리타 막스트라 프로 정수기 필터 6개입, 33900",
        "에스트라 아토베리어 365 크림 100ml x 2개 37,900원",
        "종근당건강 락토핏 골드 유산균 200포 | 30900 | 건강기능식품",
        "미국산 프라임 소고기 척아이롤 스테이크 49,900원",
        "노르웨이 생연어 필렛 1.5kg 45,900원",
        "커클랜드 바스 티슈 30롤 화장지 24,990원",
        "삼성 65인치 QLED 4K 스마트 TV 1,199,000원",
      ].join("\n");
    });

    $("#btnBulkImport").addEventListener("click", async () => {
      const txt = $("#bulkText").value.trim();
      if (!txt) {
        showToast("등록할 상품 목록을 입력하세요");
        return;
      }
      const btn = $("#btnBulkImport");
      btn.disabled = true;
      btn.textContent = "⏳ 일괄 필터링 & 매칭 중...";
      try {
        const res = await api("/api/import/bulk", { method: "POST", body: { text: txt } });
        const area = $("#bulkResultArea");
        area.classList.remove("hidden");
        if (!res.ok) {
          area.innerHTML = `<div class="notice-box err">${esc(res.message)}</div>`;
          return;
        }
        const rowsHtml = (res.results || [])
          .map((r) => {
            const isOk = r.filter_status === "allowed";
            return `
              <div class="excluded-item">
                <div class="row-between">
                  <strong style="font-size:13.5px;">${esc(r.name)}</strong>
                  ${
                    isOk
                      ? `<span class="badge badge-${esc(r.grade)}">${gradeLabel(r.grade)} · ${signedWon(r.net_profit)}</span>`
                      : `<span class="badge badge-danger">제외됨</span>`
                  }
                </div>
                <div class="${isOk ? "subtext" : "excluded-reason"}">${esc(r.exclude_reason)}</div>
              </div>
            `;
          })
          .join("");
        area.innerHTML = `
          <div class="notice-box ok">${esc(res.message)}</div>
          <div class="excluded-list">${rowsHtml}</div>
        `;
        showToast("일괄 등록 및 매칭이 완료되었습니다!");
        await loadSummary();
        await loadSyncLogs();
      } catch (err) {
        showToast(err.message || "일괄 등록 오류");
      } finally {
        btn.disabled = false;
        btn.textContent = "🚀 일괄 필터링 & 네이버 자동 매칭 실행";
      }
    });
  }

  // ---------- Watched & Trade Ledger ----------
  async function loadWatched() {
    const res = await api("/api/products?filter_status=allowed&only_watched=1&sort=profit_desc");
    const items = res.items || [];
    $("#watchedTabCount").textContent = String(items.length);
    renderDealsList($("#watchedList"), items, "아직 찜한 상품이 없습니다. 꿀매 탐색에서 ★ 버튼을 눌러 저장해보세요.");
  }

  async function loadLedger() {
    const data = await api("/api/ledger");
    const s = data.summary || {};
    $("#ledgerRealized").textContent = signedWon(s.realized_profit || 0);
    $("#ledgerSoldCount").textContent = `판매완료 ${s.sold_count || 0}건`;
    $("#ledgerInvested").textContent = won(s.inventory_invested || 0);
    $("#ledgerStockCount").textContent = `보유재고 ${s.stocked_count || 0}건`;
    $("#ledgerExpected").textContent = signedWon(s.expected_inventory_profit || 0);

    const list = $("#ledgerList");
    const items = data.items || [];
    if (!items.length) {
      list.innerHTML = `
        <div class="empty-state">
          <span class="empty-icon">📒</span>
          <div>아직 기록된 매입·판매 내역이 없습니다.<br/>상품 상세에서 [매입기록]을 누르거나 위에서 직접 추가하세요.</div>
        </div>
      `;
      return;
    }

    list.innerHTML = items
      .map((it) => {
        const isSold = it.status === "sold";
        return `
          <div class="ledger-item" data-lid="${it.id}">
            <div class="row-between">
              <div class="badge-row">
                <span class="badge ${isSold ? "badge-A" : "badge-B"}">${isSold ? "판매완료" : "재고보유"}</span>
                <span class="badge badge-muted">${esc(it.channel)} · ${it.quantity}개</span>
              </div>
              <strong class="${it.profit >= 0 ? "profit-text" : "danger-text"}">${signedWon(it.profit)}</strong>
            </div>
            <div style="font-weight:700;font-size:14px;">${esc(it.product_name)}</div>
            <div class="row-between" style="font-size:12.5px;color:var(--text-sub);">
              <span>매입 ${won(it.buy_price)}</span>
              <span>${isSold ? `실판매 ${won(it.actual_sell_price)}` : `목표가 ${won(it.target_sell_price)}`}</span>
            </div>
            <div class="row-between" style="margin-top:4px;">
              ${
                !isSold
                  ? `<button class="btn btn-primary btn-xs btn-mark-sold" data-id="${it.id}" data-target="${it.target_sell_price || it.buy_price}">✅ 판매완료 처리</button>`
                  : `<span class="log-time">판매일: ${esc((it.sold_at || "").slice(0, 10))}</span>`
              }
              <button class="btn btn-danger btn-xs btn-del-ledger" data-id="${it.id}">삭제</button>
            </div>
          </div>
        `;
      })
      .join("");

    list.querySelectorAll(".btn-mark-sold").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const defaultPrice = btn.dataset.target || "";
        const input = window.prompt("실제 판매된 금액(원)을 입력하세요:", defaultPrice);
        if (!input) return;
        const val = Number(input.replace(/[^\d]/g, ""));
        if (!val || val <= 0) {
          showToast("올바른 금액을 입력하세요");
          return;
        }
        await api(`/api/ledger/${btn.dataset.id}`, {
          method: "PATCH",
          body: { status: "sold", actual_sell_price: val },
        });
        showToast("🎉 판매 완료 및 실현 수익이 반영되었습니다!");
        loadLedger();
      });
    });

    list.querySelectorAll(".btn-del-ledger").forEach((btn) => {
      btn.addEventListener("click", async () => {
        await api(`/api/ledger/${btn.dataset.id}`, { method: "DELETE" });
        showToast("장부 항목을 삭제했습니다");
        loadLedger();
      });
    });
  }

  function initLedgerTab() {
    $$(".subtab-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        const target = btn.dataset.subtab;
        $$(".subtab-btn").forEach((b) => b.classList.toggle("active", b === btn));
        $$(".subtab-content").forEach((c) => c.classList.toggle("active", c.id === `subtab-${target}`));
      });
    });

    $("#btnToggleLedgerForm").addEventListener("click", () => {
      $("#ledgerAddForm").classList.toggle("hidden");
    });

    $("#ledgerAddForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      await api("/api/ledger", {
        method: "POST",
        body: {
          product_name: $("#ledgerName").value.trim(),
          buy_price: Number($("#ledgerBuy").value),
          target_sell_price: Number($("#ledgerTarget").value || 0),
          quantity: Number($("#ledgerQty").value || 1),
          channel: $("#ledgerChannel").value,
        },
      });
      $("#ledgerAddForm").reset();
      $("#ledgerAddForm").classList.add("hidden");
      showToast("📒 장부에 매입 내역을 기록했습니다");
      loadLedger();
    });
  }

  // ---------- Settings & Excluded Products Review ----------
  async function loadSettingsForm() {
    const res = await api("/api/settings");
    const s = res.settings;
    state.settings = s;

    $("#setAutoUpdateEnabled").checked = s.auto_update_enabled !== false;
    $("#setAutoInterval").value = String(s.auto_update_interval_min || 60);
    $("#setCostcoCount").value = String(s.costco_fetch_count || 120);
    $("#setExcludeOversea").checked = s.exclude_oversea_naver !== false;

    $("#setNaverId").value = s.naver_client_id || "";
    $("#setNaverSecret").value = s.naver_client_secret || "";

    const modeVal = s.trade_mode || "direct";
    $$('input[name="trade_mode"]').forEach((r) => {
      r.checked = r.value === modeVal;
    });
    if ($("#setPricingBasis")) {
      $("#setPricingBasis").value = s.pricing_basis || "daangn_real";
    }

    const ratioPct = Math.round((s.resale_price_ratio || 0.9) * 100);
    $("#setResaleRatio").value = String(ratioPct);
    $("#resaleRatioLabel").textContent = `${ratioPct}%`;
    $("#setShippingCost").value = String(s.shipping_cost ?? 0);
    $("#setFeeRate").value = String(Number(((s.platform_fee_rate || 0) * 100).toFixed(1)));
    if ($("#setMinLiquidity")) {
      $("#setMinLiquidity").value = String(Number(s.min_liquidity_score ?? 40));
    }
    $("#setMaxWeightDirect").value = String(s.max_weight_kg_direct ?? 8);
    $("#setCustomExclude").value = s.custom_exclude_keywords || "";
    if ($("#setExcludeHff")) {
      $("#setExcludeHff").checked = Boolean(s.exclude_health_supplements);
    }
    $("#setKarrotLocation").value = s.karrot_location || "";
  }

  async function loadExcludedProducts() {
    const res = await api("/api/products?filter_status=excluded&limit=100");
    const items = res.items || [];
    $("#excludedBadgeCount").textContent = `${items.length}건`;

    const list = $("#excludedList");
    if (!items.length) {
      list.innerHTML = `<p class="subtext">현재 제외된 상품이 없습니다.</p>`;
      return;
    }

    list.innerHTML = items
      .map((p) => {
        const tag =
          p.filter_category === "PERISHABLE"
            ? `<span class="badge badge-danger">🥩 신선식품 제외</span>`
            : p.filter_category === "BULKY"
            ? `<span class="badge badge-danger">📦 부피/무게 제외</span>`
            : `<span class="badge badge-muted">사용자 제외</span>`;
        return `
          <div class="excluded-item">
            <div class="row-between">
              <div class="badge-row">
                ${tag}
                <span class="badge badge-muted">${esc(p.category)}</span>
              </div>
              <button class="btn btn-outline btn-xs btn-allow-override" data-id="${p.id}">수동 허용</button>
            </div>
            <strong style="font-size:13.5px;">${esc(p.name)}</strong>
            <div class="excluded-reason">${esc(p.exclude_reason)}</div>
          </div>
        `;
      })
      .join("");

    list.querySelectorAll(".btn-allow-override").forEach((btn) => {
      btn.addEventListener("click", async () => {
        await api(`/api/products/${btn.dataset.id}`, {
          method: "PATCH",
          body: { manual_override: "allowed" },
        });
        showToast("해당 상품을 수동으로 허용 목록에 추가했습니다");
        await loadSummary();
        await loadExcludedProducts();
      });
    });
  }

  function initSettingsTab() {
    $("#setResaleRatio").addEventListener("input", (e) => {
      $("#resaleRatioLabel").textContent = `${e.target.value}%`;
    });

    $$('input[name="trade_mode"]').forEach((radio) => {
      radio.addEventListener("change", () => {
        if (radio.value === "direct") {
          $("#setShippingCost").value = "0";
          $("#setFeeRate").value = "0";
        } else {
          $("#setShippingCost").value = "3500";
          $("#setFeeRate").value = "3.5";
        }
      });
    });

    $("#btnTestNaver").addEventListener("click", async () => {
      const box = $("#naverTestMsg");
      box.classList.remove("hidden", "ok", "err");
      box.textContent = "⏳ 네이버 실시간 웹 직접 파싱을 테스트 중...";
      const res = await api("/api/settings/test-naver", {
        method: "POST",
        body: { naver_fetch_mode: "web_direct" },
      });
      box.classList.add(res.ok ? "ok" : "err");
      box.textContent = (res.ok ? "✅ " : "❌ ") + (res.message || "테스트 결과 없음");
    });

    $("#btnSaveAutoSync").addEventListener("click", async () => {
      await api("/api/settings", {
        method: "PUT",
        body: {
          naver_fetch_mode: "web_direct",
          auto_update_enabled: $("#setAutoUpdateEnabled").checked,
          auto_update_interval_min: Number($("#setAutoInterval").value || 60),
          costco_fetch_count: Number($("#setCostcoCount").value || 48),
          exclude_oversea_naver: $("#setExcludeOversea").checked,
        },
      });
      showToast("✅ 자동 업데이트 스케줄 설정이 저장되었습니다!");
      await loadSummary();
    });

    $("#btnSaveNaver").addEventListener("click", async () => {
      const cid = $("#setNaverId").value.trim();
      const csec = $("#setNaverSecret").value.trim();
      await api("/api/settings", {
        method: "PUT",
        body: {
          naver_client_id: cid,
          naver_client_secret: csec,
          naver_fetch_mode: cid && csec ? "open_api" : "web_direct",
        },
      });
      showToast(cid && csec ? "네이버 Open API 키 저장 완료" : "기본 웹 직접 파싱 모드로 설정됨");
      await loadSummary();
    });

    $("#settingsForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      const mode = $('input[name="trade_mode"]:checked').value;
      const res = await api("/api/settings", {
        method: "PUT",
        body: {
          trade_mode: mode,
          size_filter_mode: mode,
          pricing_basis: $("#setPricingBasis") ? $("#setPricingBasis").value : "daangn_real",
          resale_price_ratio: Number($("#setResaleRatio").value) / 100,
          shipping_cost: Number($("#setShippingCost").value || 0),
          platform_fee_rate: Number($("#setFeeRate").value || 0) / 100,
          costco_offline_discount_pct: 0,
          min_liquidity_score: $("#setMinLiquidity") ? Number($("#setMinLiquidity").value || 0) : 40,
          max_weight_kg_direct: Number($("#setMaxWeightDirect").value || 8),
          custom_exclude_keywords: $("#setCustomExclude").value.trim(),
          exclude_health_supplements: $("#setExcludeHff") ? $("#setExcludeHff").checked : false,
          karrot_location: $("#setKarrotLocation").value.trim(),
        },
      });
      const rec = res.recalculated || {};
      showToast(`✅ 설정 저장 완료! (통과 ${rec.allowed_count ?? 0} · 제외 ${rec.excluded_count ?? 0})`);
      await loadSummary();
      await loadExcludedProducts();
    });
  }

  // ---------- Global Wiring & Boot ----------
  function initEventListeners() {
    $$(".nav-item").forEach((btn) => {
      btn.addEventListener("click", () => switchTab(btn.dataset.tab));
    });

    // 상단 거래모드 원터치 토글
    $("#tradeModeToggle").addEventListener("click", async () => {
      const current = (state.summary && state.summary.trade_mode) || "direct";
      const next = current === "direct" ? "parcel" : "direct";
      await api("/api/settings", {
        method: "PUT",
        body: { trade_mode: next, apply_preset: true },
      });
      showToast(
        next === "direct"
          ? "🥕 당근 직거래 모드 (배송비 0원 · 8kg 기준)"
          : "📦 택배 거래 모드 (배송비 3,500원 · 5kg 엄격 기준)"
      );
      await loadSummary();
      if (state.activeTab === "deals") loadDeals();
      if (state.activeTab === "settings") {
        loadSettingsForm();
        loadExcludedProducts();
      }
    });

    // 제외됨 KPI 카드 → 설정 탭 검수 섹션으로 이동
    $("#btnOpenExcluded").addEventListener("click", async () => {
      switchTab("settings");
      setTimeout(() => {
        const el = $("#excludedReviewCard");
        if (el) el.scrollIntoView({ behavior: "smooth", block: "start" });
      }, 120);
    });

    // 검색 & 필터
    let searchTimer = null;
    $("#searchInput").addEventListener("input", (e) => {
      state.searchQuery = e.target.value;
      $("#btnClearSearch").classList.toggle("hidden", !state.searchQuery);
      clearTimeout(searchTimer);
      searchTimer = setTimeout(loadDeals, 220);
    });
    $("#btnClearSearch").addEventListener("click", () => {
      $("#searchInput").value = "";
      state.searchQuery = "";
      $("#btnClearSearch").classList.add("hidden");
      loadDeals();
    });
    $("#sortSelect").addEventListener("change", (e) => {
      state.sort = e.target.value;
      loadDeals();
    });
    $("#minLiquiditySelect").addEventListener("change", async (e) => {
      const val = e.target.value;
      state.minLiquidity = val;
      await api("/api/settings", {
        method: "PUT",
        body: { min_liquidity_score: val ? Number(val) : 0 },
      });
      loadDeals();
    });
    $("#minProfitSelect").addEventListener("change", (e) => {
      state.minProfit = e.target.value;
      loadDeals();
    });
    $("#chkOnlyDaangn").addEventListener("change", async (e) => {
      const checked = e.target.checked;
      state.onlyDaangnVerified = checked;
      await api("/api/settings", {
        method: "PUT",
        body: { only_daangn_verified: checked },
      });
      showToast(checked ? "🥕 실제 당근 거래금액 확인 상품만 표시합니다" : "당근 매물 없는 네이버 추정 상품도 함께 표시합니다");
      await loadSummary();
      if (
        state.onlyDaangnVerified &&
        Number(state.summary?.stats?.allowed_count || 0) === 0 &&
        Number(state.summary?.stats?.total_products || 0) > 0
      ) {
        state.onlyDaangnVerified = false;
        if ($("#chkOnlyDaangn")) $("#chkOnlyDaangn").checked = false;
        await loadSummary();
        showToast("당근 실거래 매물이 없어 실제매장가·네이버 수익 상품을 자동 표시합니다");
      }
      await loadDeals();
    });
    $("#chkOnlySale").addEventListener("change", (e) => {
      state.onlyOnSale = e.target.checked;
      loadDeals();
    });
    $("#chkHideProhibited").addEventListener("change", (e) => {
      state.hideProhibited = e.target.checked;
      loadDeals();
    });
    $("#chkExcludeHff").addEventListener("change", async (e) => {
      const checked = e.target.checked;
      state.excludeHff = checked;
      await api("/api/settings", {
        method: "PUT",
        body: { exclude_health_supplements: checked },
      });
      showToast(checked ? "💊 건강기능식품 제외가 적용되었습니다" : "건강기능식품이 다시 표시됩니다");
      await loadSummary();
      if (
        state.onlyDaangnVerified &&
        Number(state.summary?.stats?.allowed_count || 0) === 0 &&
        Number(state.summary?.stats?.total_products || 0) > 0
      ) {
        state.onlyDaangnVerified = false;
        if ($("#chkOnlyDaangn")) $("#chkOnlyDaangn").checked = false;
        await loadSummary();
        showToast("당근 실거래 매물이 없어 실제매장가·네이버 수익 상품을 자동 표시합니다");
      }
      await loadDeals();
    });

    $("#btnQuickSync").addEventListener("click", async () => {
      await triggerSync("auto");
    });

    // Modal close
    $("#btnCloseModal").addEventListener("click", closeModal);
    $("#detailModal").addEventListener("click", (e) => {
      if (e.target.id === "detailModal") closeModal();
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape") closeModal();
    });
  }

  async function boot() {
    initPwa();
    initEventListeners();
    initQuickCalc();
    initSyncTab();
    initLedgerTab();
    initSettingsTab();

    try {
      await detectHostingMode();
      const setRes = await api("/api/settings");
      state.settings = setRes.settings;
      if (state.settings && state.settings.only_daangn_verified !== undefined) {
        state.onlyDaangnVerified = Boolean(state.settings.only_daangn_verified);
      }
      await loadSummary();
      if (
        state.onlyDaangnVerified &&
        Number(state.summary?.stats?.allowed_count || 0) === 0 &&
        Number(state.summary?.stats?.total_products || 0) > 0
      ) {
        state.onlyDaangnVerified = false;
        if ($("#chkOnlyDaangn")) $("#chkOnlyDaangn").checked = false;
        await loadSummary();
        showToast("당근 실거래 매물이 없어 실제매장가·네이버 수익 상품을 자동 표시합니다");
      }
      await loadDeals();
    } catch (err) {
      showToast("초기 데이터를 불러오는 중 오류가 발생했습니다");
      console.error(err);
    }
  }

  document.addEventListener("DOMContentLoaded", boot);
})();
