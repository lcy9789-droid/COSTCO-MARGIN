"""C2C(당근 실매물 시세 기준 / 네이버 비율 기준) 마진 계산, 추천 등급, 당근 판매글 생성 엔진."""

from __future__ import annotations

from typing import Any


def round_to_market_price(price: float) -> int:
    """당근마켓에서 자연스러운 가격 단위(100원 또는 500원 단위)로 반올림."""
    if price <= 0:
        return 0
    if price >= 50000:
        return int(round(price / 500.0) * 500)
    return int(round(price / 100.0) * 100)


def calculate_margin(
    costco_online_price: int,
    naver_lowest_price: int,
    costco_offline_price: int | None = None,
    match_confidence: float = 80.0,
    daangn_median_price: int = 0,
    daangn_min_price: int = 0,
    daangn_listing_count: int = 0,
    settings: dict[str, Any] | None = None,
    resale_price_ratio_override: float | None = None,
    shipping_cost_override: int | None = None,
    platform_fee_rate_override: float | None = None,
    pricing_basis_override: str | None = None,
) -> dict[str, Any]:
    """코스트코 실제 매입가 vs 네이버 최저가 + 당근 실매물 시세 기반 C2C 실전 순마진 계산 (매장추정 미사용)."""
    cfg = settings or {}

    # 코스트코 기준가 결정: 확인된 실제 오프라인 매장가 최우선 (임의 추정할인 없음)
    if costco_offline_price and costco_offline_price > 0:
        effective_costco_price = int(costco_offline_price)
        price_basis = "offline_verified"
    else:
        effective_costco_price = int(costco_online_price or 0)
        price_basis = "online"

    resale_ratio = (
        float(resale_price_ratio_override)
        if resale_price_ratio_override is not None
        else float(cfg.get("resale_price_ratio", 0.90) or 0.90)
    )
    shipping_cost = (
        int(shipping_cost_override)
        if shipping_cost_override is not None
        else int(cfg.get("shipping_cost", 0) or 0)
    )
    fee_rate = (
        float(platform_fee_rate_override)
        if platform_fee_rate_override is not None
        else float(cfg.get("platform_fee_rate", 0.0) or 0.0)
    )
    pricing_basis = str(pricing_basis_override or cfg.get("pricing_basis", "daangn_real") or "daangn_real")

    has_daangn = int(daangn_median_price or 0) > 0 and int(daangn_listing_count or 0) > 0

    if effective_costco_price <= 0 or (naver_lowest_price <= 0 and not has_daangn):
        return {
            "effective_costco_price": effective_costco_price,
            "price_basis": price_basis,
            "sale_price_source": "none",
            "naver_lowest_price": naver_lowest_price,
            "daangn_median_price": int(daangn_median_price or 0),
            "daangn_min_price": int(daangn_min_price or 0),
            "resale_price_ratio": resale_ratio,
            "expected_sale_price": 0,
            "shipping_cost": shipping_cost,
            "platform_fee": 0,
            "gross_spread": 0,
            "gross_margin_rate": 0.0,
            "net_profit": 0,
            "net_margin_rate": 0.0,
            "buyer_savings": 0,
            "grade": "C",
            "grade_label": "비교불가",
            "deal_score": 0.0,
        }

    # 예상 판매가 산출: 당근 실거래 최저가·하위25% 기준 우선 (매입가 이하 경쟁매물 존재 시 자동 차단)
    if pricing_basis == "daangn_real" and has_daangn:
        d_min = int(daangn_min_price or daangn_median_price)
        d_med = int(daangn_median_price or d_min)
        if d_min <= effective_costco_price:
            # 당근에 이미 코스트코 매입가 이하의 미개봉 경쟁매물이 존재 → 최저가 그대로 적용해 역마진 숨김
            target_raw = d_min
        elif int(daangn_listing_count or 0) >= 4 and d_med > d_min:
            # 매물 4건 이상이면 하위 25%(Q25) 보수적 시세 적용
            target_raw = int(round(d_min * 0.75 + d_med * 0.25))
        else:
            # 매물 1~3건이면 가장 저렴한 경쟁 매물(당근 최저가) 기준
            target_raw = d_min
        if naver_lowest_price > 0:
            target_raw = min(target_raw, int(naver_lowest_price))
        expected_sale_price = round_to_market_price(target_raw)
        if d_min <= effective_costco_price:
            expected_sale_price = min(expected_sale_price, d_min)
        sale_price_source = "daangn_real"
    else:
        expected_sale_price = round_to_market_price(naver_lowest_price * resale_ratio)
        sale_price_source = "naver_ratio"

    platform_fee = int(round(expected_sale_price * fee_rate))
    ref_market = naver_lowest_price if naver_lowest_price > 0 else int(daangn_median_price or 0)
    gross_spread = ref_market - effective_costco_price
    gross_margin_rate = round((gross_spread / effective_costco_price) * 100.0, 1)
    net_profit = expected_sale_price - effective_costco_price - shipping_cost - platform_fee
    net_margin_rate = round((net_profit / effective_costco_price) * 100.0, 1)
    buyer_savings = max(0, naver_lowest_price - expected_sale_price) if naver_lowest_price > 0 else 0

    eff_conf = max(match_confidence, 80.0) if sale_price_source == "daangn_real" else match_confidence

    # 추천 등급 산정
    if net_profit >= 15000 and net_margin_rate >= 18.0 and eff_conf >= 65.0:
        grade = "S"
        grade_label = "초고마진 꿀매"
    elif net_profit >= 8000 and net_margin_rate >= 12.0 and eff_conf >= 55.0:
        grade = "A"
        grade_label = "추천 마진"
    elif net_profit >= 4000 and net_margin_rate >= 7.0:
        grade = "B"
        grade_label = "관심 후보"
    else:
        grade = "C"
        grade_label = "마진 낮음"

    profit_component = min(45.0, max(0.0, (net_profit / 30000.0) * 45.0))
    rate_component = min(35.0, max(0.0, (net_margin_rate / 35.0) * 35.0))
    conf_component = min(20.0, max(0.0, (eff_conf / 100.0) * 20.0))
    deal_score = round(profit_component + rate_component + conf_component, 1)

    return {
        "effective_costco_price": effective_costco_price,
        "price_basis": price_basis,
        "sale_price_source": sale_price_source,
        "naver_lowest_price": naver_lowest_price,
        "daangn_median_price": int(daangn_median_price or 0),
        "daangn_min_price": int(daangn_min_price or 0),
        "resale_price_ratio": resale_ratio,
        "expected_sale_price": expected_sale_price,
        "shipping_cost": shipping_cost,
        "platform_fee": platform_fee,
        "gross_spread": gross_spread,
        "gross_margin_rate": gross_margin_rate,
        "net_profit": net_profit,
        "net_margin_rate": net_margin_rate,
        "buyer_savings": buyer_savings,
        "grade": grade,
        "grade_label": grade_label,
        "deal_score": deal_score,
    }


def generate_karrot_post(
    product_name: str,
    expected_sale_price: int,
    naver_lowest_price: int,
    category: str = "",
    location: str = "직거래 희망 (장소 협의 가능)",
    trade_mode: str = "direct",
) -> dict[str, str]:
    """당근마켓에 바로 붙여넣을 수 있는 제목·본문 템플릿 생성."""
    savings = max(0, naver_lowest_price - expected_sale_price)
    title = f"[새상품] {product_name} (미개봉)"

    price_line = (
        f"• 판매가: {expected_sale_price:,}원"
        if expected_sale_price > 0
        else "• 판매가: 협의"
    )
    compare_line = ""
    if naver_lowest_price > expected_sale_price and savings >= 1000:
        compare_line = (
            f"• 네이버 최저가({naver_lowest_price:,}원)보다 {savings:,}원 저렴하게 내놓습니다!\n"
        )

    delivery_line = (
        f"• 거래방식: {location}\n• 비대면 문고리 거래도 가능합니다."
        if trade_mode == "direct"
        else f"• 거래방식: {location} / 택배 발송 가능 (안전하게 포장해 보내드립니다)"
    )

    body = (
        f"코스트코에서 구매한 정품 미개봉 새상품입니다.\n"
        f"필요하신 분 저렴하게 가져가세요!\n\n"
        f"{price_line}\n"
        f"{compare_line}"
        f"• 상태: 완전 미개봉 새제품 (보관 상태 깨끗함)\n"
        f"{delivery_line}\n\n"
        f"편하게 채팅 주세요 :)"
    )
    return {
        "title": title,
        "body": body,
        "full_text": f"{title}\n\n{body}",
    }
