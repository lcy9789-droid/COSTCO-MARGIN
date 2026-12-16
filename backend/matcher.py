"""코스트코 상품 ↔ 네이버 쇼핑 최저가 정밀 매칭 엔진."""

from __future__ import annotations

import html
import re
import statistics
from dataclasses import dataclass
from difflib import SequenceMatcher
from typing import Any

# 상품명 비교 시 제거할 노이즈 키워드
NOISE_WORDS = (
    "코스트코",
    "costco",
    "코코",
    "구매대행",
    "정품",
    "공식",
    "무료배송",
    "당일발송",
    "빠른배송",
    "특가",
    "할인",
    "세일",
    "최저가",
    "신상",
    "인기",
    "국내배송",
    "국내정품",
    "대용량",
    "세트",
)

# 중고/미끼/소분 상품 차단 키워드
REJECT_NAVER_KEYWORDS = (
    "중고",
    "리퍼",
    "전시품",
    "반품",
    "스크래치",
    "빈박스",
    "공병",
    "샘플",
    "증정품",
    "사은품",
    "소분",
    "낱개",
    "체험분",
    "1회분",
    "렌탈",
    "대여",
    "케이스만",
    "부품만",
    "리필용기",
)


@dataclass
class QuantitySignature:
    volume_ml: float | None = None
    weight_g: float | None = None
    count: int | None = None
    box_count: int | None = None
    pack_mult: int = 1


def strip_html(text: str) -> str:
    no_tags = re.sub(r"<[^>]+>", "", text or "")
    return html.unescape(no_tags).strip()


def normalize_title(text: str) -> str:
    clean = strip_html(text).lower()
    clean = re.sub(r"[\[\]\(\)\{\}/·,|_+~!?\"'`]", " ", clean)
    for noise in NOISE_WORDS:
        clean = clean.replace(noise, " ")
    clean = re.sub(r"\s+", " ", clean).strip()
    return clean


def build_naver_search_query(name: str, brand: str = "") -> str:
    """네이버 쇼핑 검색 적중률을 높이기 위한 쿼리 정제."""
    clean = strip_html(name)
    clean = re.sub(r"\[[^\]]*\]", " ", clean)
    clean = re.sub(r"\([^)]*코스트코[^)]*\)", " ", clean, flags=re.IGNORECASE)
    clean = re.sub(r"(?i)코스트코|costco", " ", clean)
    clean = re.sub(r"[/,+]", " ", clean)
    clean = re.sub(r"\s+", " ", clean).strip()

    if brand and brand.lower() not in clean.lower():
        clean = f"{brand} {clean}".strip()

    # 쿼리가 너무 길면 네이버 검색 결과가 줄어드므로 핵심 6~7토큰 유지
    tokens = clean.split()
    if len(tokens) > 7:
        head = tokens[:5]
        unit_tokens = [t for t in tokens[5:] if re.search(r"\d", t)]
        tokens = head + unit_tokens[:2]
    return " ".join(tokens)


def extract_quantity_signature(text: str) -> QuantitySignature:
    """용량(ml/L), 무게(g/kg), 개수(정/캡슐/입/개/매/포/ct/일분) 및 박스·멀티팩 배수 추출."""
    lower = strip_html(text).lower().replace(",", "")
    sig = QuantitySignature()

    # 멀티팩 배수 (예: x 2, x 6개, 1+1)
    if re.search(r"\b1\s*\+\s*1\b", lower):
        sig.pack_mult = 2
    else:
        m_mult = re.search(r"[x×*]\s*(\d+)\s*(?:개|입|병|팩|통|박스|box|ct|포|정|캡슐)?\b", lower)
        if m_mult:
            val = int(m_mult.group(1))
            if val <= 20:
                sig.pack_mult = max(1, val)

    # 박스 수 (예: 2박스, 3박스, 2box)
    m_box = re.search(r"(\d+)\s*(?:박스|box|통|세트)\b", lower)
    if m_box:
        sig.box_count = int(m_box.group(1))

    # 용량 ml / L
    m_ml = re.search(r"(\d+(?:\.\d+)?)\s*ml\s*(?:[x×*]\s*(\d+))?", lower)
    m_l = re.search(r"(\d+(?:\.\d+)?)\s*(?:l|ℓ|리터)(?![a-z])\s*(?:[x×*]\s*(\d+))?", lower)
    if m_ml:
        base = float(m_ml.group(1))
        mult = int(m_ml.group(2)) if m_ml.group(2) else sig.pack_mult
        sig.volume_ml = round(base * mult, 1)
    elif m_l:
        base = float(m_l.group(1)) * 1000.0
        mult = int(m_l.group(2)) if m_l.group(2) else sig.pack_mult
        sig.volume_ml = round(base * mult, 1)

    # 무게 g / kg
    m_kg = re.search(r"(\d+(?:\.\d+)?)\s*kg\s*(?:[x×*]\s*(\d+))?", lower)
    m_g = re.search(r"(\d+(?:\.\d+)?)\s*g(?!b|hz)\s*(?:[x×*]\s*(\d+))?", lower)
    if m_kg:
        base = float(m_kg.group(1)) * 1000.0
        mult = int(m_kg.group(2)) if m_kg.group(2) else sig.pack_mult
        sig.weight_g = round(base * mult, 1)
    elif m_g:
        base = float(m_g.group(1))
        mult = int(m_g.group(2)) if m_g.group(2) else sig.pack_mult
        sig.weight_g = round(base * mult, 1)

    # 총 개수 우선 (예: "총 60일분", "총 160정", "60ct", "30개입", "6개")
    m_total_cnt = re.search(r"총\s*(\d+)\s*(?:정|캡슐|포|입|개|매|팩|병|캔|스틱|구|티백|ct|일분|일)", lower)
    if m_total_cnt:
        sig.count = int(m_total_cnt.group(1))
    else:
        m_cnt = re.search(
            r"(\d+)\s*(?:정|캡슐|포|개입|입|개|매|팩|병|캔|스틱|구|티백|ct|일분|일|t)\b\s*(?:[x×*]\s*(\d+))?",
            lower,
        )
        if m_cnt:
            base_cnt = int(m_cnt.group(1))
            mult = int(m_cnt.group(2)) if m_cnt.group(2) else 1
            if mult == 1 and sig.box_count and sig.box_count > 1:
                # "30일분 2박스" 형태면 60으로 환산
                mult = sig.box_count
            sig.count = base_cnt * mult

    return sig


def _compare_ratio(a: float | None, b: float | None) -> float | None:
    if not a or not b or a <= 0 or b <= 0:
        return None
    return max(a, b) / min(a, b)


def _tokenize(norm_text: str) -> set[str]:
    tokens = {t for t in re.split(r"\s+", norm_text) if len(t) >= 2 or t.isdigit()}
    return tokens


def score_candidate(
    costco_name: str,
    costco_brand: str,
    costco_price: int,
    naver_item: dict[str, Any],
) -> tuple[float, list[str]]:
    """네이버 후보 상품과 코스트코 상품의 일치 신뢰도(0~100) 및 근거 반환."""
    raw_title = strip_html(str(naver_item.get("title", "")))
    lower_title = raw_title.lower()
    reasons: list[str] = []

    try:
        lprice = int(naver_item.get("lprice") or 0)
    except (ValueError, TypeError):
        lprice = 0

    if lprice <= 0:
        return 0.0, ["가격 정보 없음"]

    # 중고/미끼/소분 제외
    for bad in REJECT_NAVER_KEYWORDS:
        if bad in lower_title and bad not in costco_name.lower():
            return 0.0, [f"부적합 키워드 제외({bad})"]

    norm_c = normalize_title(costco_name)
    norm_n = normalize_title(raw_title)
    tok_c = _tokenize(norm_c)
    tok_n = _tokenize(norm_n)

    # 1) 토큰 겹침률 (코스트코 핵심 토큰이 네이버 상품명에 얼마나 포함되는가)
    if not tok_c or not tok_n:
        return 0.0, ["상품명 부족"]

    overlap = tok_c & tok_n
    recall = len(overlap) / max(1, len(tok_c))
    jaccard = len(overlap) / max(1, len(tok_c | tok_n))
    seq_ratio = SequenceMatcher(None, norm_c, norm_n).ratio()

    score = (recall * 45.0) + (jaccard * 20.0) + (seq_ratio * 15.0)

    # 2) 브랜드 일치 여부
    naver_brand = str(naver_item.get("brand") or naver_item.get("maker") or "").lower()
    brand_lower = (costco_brand or "").lower().strip()
    if brand_lower:
        if brand_lower in lower_title or (naver_brand and brand_lower in naver_brand):
            score += 12.0
            reasons.append("브랜드 일치")
        else:
            score -= 8.0

    # 3) 영문/숫자 모델코드 일치 보너스 (예: 9465cc, HD15, v12 등)
    model_codes = re.findall(r"\b(?:[a-z]+\d+[a-z\d]*|\d+[a-z]+[a-z\d]*)\b", norm_c)
    model_codes = [
        mc for mc in model_codes if not re.fullmatch(r"\d+(?:ml|g|kg|l|cm|mm|t|p|ea)", mc)
    ]
    if model_codes:
        matched_codes = [mc for mc in model_codes if mc in norm_n]
        if matched_codes:
            score += 12.0
            reasons.append(f"모델코드 일치({','.join(matched_codes[:2])})")
        else:
            score -= 10.0

    # 4) 규격/용량/개수 비교 (가짜 최저가 및 묶음 뻥튀기 방지 핵심!)
    sig_c = extract_quantity_signature(costco_name)
    sig_n = extract_quantity_signature(raw_title)

    spec_checked = False
    for label, va, vb in (
        ("용량", sig_c.volume_ml, sig_n.volume_ml),
        ("중량", sig_c.weight_g, sig_n.weight_g),
        ("수량", float(sig_c.count) if sig_c.count else None, float(sig_n.count) if sig_n.count else None),
    ):
        ratio = _compare_ratio(va, vb)
        if ratio is not None:
            spec_checked = True
            if ratio <= 1.12:
                score += 14.0
                reasons.append(f"{label} 일치")
            elif ratio <= 1.35:
                score += 4.0
                reasons.append(f"{label} 유사")
            else:
                score -= 35.0
                reasons.append(f"{label} 불일치({va:g} vs {vb:g})")

    if not spec_checked and sig_c.pack_mult != sig_n.pack_mult:
        ratio = _compare_ratio(float(sig_c.pack_mult), float(sig_n.pack_mult))
        if ratio and ratio > 1.3:
            score -= 22.0
            reasons.append(f"묶음수 불일치({sig_c.pack_mult} vs {sig_n.pack_mult})")

    # 5) 가격 이상치 검증 (너무 싼 액세서리 / 과도한 뻥튀기 방어)
    if costco_price > 0:
        price_ratio = lprice / costco_price
        if price_ratio < 0.38:
            score -= 40.0
            reasons.append("이상 저가(미끼/부품 의심)")
        elif price_ratio > 3.2:
            score -= 28.0
            reasons.append("이상 고가(묶음/오매칭 의심)")

    # 네이버 카탈로그 대표상품(productType == "1") 소폭 가산
    if str(naver_item.get("productType", "")) == "1":
        score += 3.0

    clamped = round(max(0.0, min(100.0, score)), 1)
    return clamped, reasons


def match_best_naver_prices(
    costco_name: str,
    costco_brand: str,
    costco_price: int,
    candidates: list[dict[str, Any]],
    min_confidence: float = 48.0,
) -> dict[str, Any]:
    """네이버 후보군 중 신뢰도 높은 동일상품을 골라 최저가·중간가·상위 3개 몰 정보 반환."""
    scored: list[dict[str, Any]] = []
    for item in candidates:
        conf, reasons = score_candidate(costco_name, costco_brand, costco_price, item)
        if conf <= 0:
            continue
        try:
            lprice = int(item.get("lprice") or 0)
        except (ValueError, TypeError):
            continue
        if lprice <= 0:
            continue
        scored.append(
            {
                "title": strip_html(str(item.get("title", ""))),
                "lprice": lprice,
                "mall_name": str(item.get("mallName") or "네이버쇼핑"),
                "link": str(item.get("link") or ""),
                "image": str(item.get("image") or ""),
                "product_id": str(item.get("productId") or ""),
                "brand": str(item.get("brand") or ""),
                "purchase_count": int(item.get("purchaseCount") or 0),
                "review_count": int(item.get("reviewCount") or 0),
                "keep_count": int(item.get("keepCount") or 0),
                "confidence": conf,
                "reasons": reasons,
            }
        )

    if not scored:
        return {
            "matched": False,
            "naver_lowest_price": 0,
            "naver_median_price": 0,
            "match_confidence": 0.0,
            "matched_title": "",
            "matched_mall": "",
            "matched_url": "",
            "matched_image": "",
            "top_matches": [],
            "naver_purchase_count": 0,
            "naver_review_count": 0,
            "naver_keep_count": 0,
            "naver_seller_count": 0,
        }

    # 신뢰도 기준 충족 후보 우선 추출
    qualified = [s for s in scored if s["confidence"] >= min_confidence]
    if not qualified:
        scored.sort(key=lambda x: (-x["confidence"], x["lprice"]))
        qualified = scored[:3]

    # 최고 신뢰도 대비 18점 이내의 동일상품 후보군에서 최저가 선택 (오매칭 저가 방지)
    max_conf = max(s["confidence"] for s in qualified)
    tight_pool = [s for s in qualified if s["confidence"] >= max(min_confidence, max_conf - 18.0)]
    if not tight_pool:
        tight_pool = qualified

    tight_pool.sort(key=lambda x: (x["lprice"], -x["confidence"]))
    best = tight_pool[0]
    prices = [s["lprice"] for s in tight_pool]
    median_price = int(statistics.median(prices))

    # 동일 상품 풀 전체의 네이버 실제 거래량(구매·리뷰·찜·판매처 수) 합산
    total_purchase = sum(s["purchase_count"] for s in tight_pool)
    total_review = sum(s["review_count"] for s in tight_pool)
    total_keep = sum(s["keep_count"] for s in tight_pool)

    # 검증용 상위 3개 (최저가 순)
    top_matches = tight_pool[:3]

    return {
        "matched": True,
        "naver_lowest_price": best["lprice"],
        "naver_median_price": median_price,
        "match_confidence": best["confidence"],
        "matched_title": best["title"],
        "matched_mall": best["mall_name"],
        "matched_url": best["link"],
        "matched_image": best["image"],
        "top_matches": top_matches,
        "naver_purchase_count": total_purchase,
        "naver_review_count": total_review,
        "naver_keep_count": total_keep,
        "naver_seller_count": len(tight_pool),
    }
