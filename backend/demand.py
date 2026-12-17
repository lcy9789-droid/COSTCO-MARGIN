"""네이버 거래량(구매·리뷰·찜) 및 당근 거래량(전체·최근14일 활성·새상품) 0~100 수치화 엔진."""

from __future__ import annotations

import math
from typing import Any


def compute_naver_demand_score(
    purchase_count: int = 0,
    review_count: int = 0,
    keep_count: int = 0,
    seller_count: int = 0,
) -> int:
    """네이버 쇼핑 실구매·리뷰·찜 수를 0~100점 거래 지수로 수치화 (로그 스케일)."""
    p = max(0, int(purchase_count or 0))
    r = max(0, int(review_count or 0))
    k = max(0, int(keep_count or 0))
    s = max(0, int(seller_count or 0))
    if p == 0 and r == 0 and k == 0:
        return min(20, s * 4) if s > 0 else 0

    # 최근 구매건수에 가장 높은 가중치, 누적 리뷰 및 찜 수 보조 반영
    weighted = (p * 2.2) + (r * 1.0) + (k * 0.5) + (s * 12.0)
    score = math.log10(1.0 + weighted) * 23.0
    return int(round(max(1.0, min(100.0, score))))


def compute_daangn_demand_score(
    total_listings: int = 0,
    recent_14d_count: int = 0,
    new_listing_count: int = 0,
) -> int:
    """당근마켓 전체 매물·최근 14일 활성(신규/끌올)·미개봉 새상품 매물 수를 0~100점 거래 지수로 수치화."""
    tot = max(0, int(total_listings or 0))
    rec14 = max(0, int(recent_14d_count or 0))
    new_cnt = max(0, int(new_listing_count or 0))
    if tot == 0 and rec14 == 0 and new_cnt == 0:
        return 0

    # 미개봉 새상품 실매물이 0건이면 중고/일반 매물만 있는 상태이므로 상한 35점으로 제한 (상위권 왜곡 방지)
    if new_cnt == 0:
        recent_part = min(20.0, (rec14 / 12.0) * 20.0)
        total_part = min(15.0, (tot / 25.0) * 15.0)
        return int(round(max(5.0, min(35.0, recent_part + total_part))))

    # 미개봉 새상품 확인 시: 최근 14일 활성 40점(10건 만점) + 전체 매물 25점(20건 만점) + 새상품 35점(5건 만점)
    recent_part = min(40.0, (rec14 / 10.0) * 40.0)
    total_part = min(25.0, (tot / 20.0) * 25.0)
    new_part = min(35.0, (new_cnt / 5.0) * 35.0)
    score = recent_part + total_part + new_part
    return int(round(max(20.0, min(100.0, score))))


def compute_liquidity_metrics(
    naver_purchase_count: int = 0,
    naver_review_count: int = 0,
    naver_keep_count: int = 0,
    naver_seller_count: int = 0,
    daangn_total_listings: int = 0,
    daangn_recent_14d_count: int = 0,
    daangn_new_listing_count: int = 0,
) -> dict[str, Any]:
    """네이버 거래 지수, 당근 거래 지수, 종합 회전율 점수(0~100) 및 등급 반환."""
    naver_score = compute_naver_demand_score(
        purchase_count=naver_purchase_count,
        review_count=naver_review_count,
        keep_count=naver_keep_count,
        seller_count=naver_seller_count,
    )
    daangn_score = compute_daangn_demand_score(
        total_listings=daangn_total_listings,
        recent_14d_count=daangn_recent_14d_count,
        new_listing_count=daangn_new_listing_count,
    )

    if naver_score > 0 and daangn_score > 0:
        liquidity = int(round(naver_score * 0.55 + daangn_score * 0.45))
    elif naver_score > 0:
        liquidity = int(round(naver_score * 0.70))
    elif daangn_score > 0:
        liquidity = int(round(daangn_score * 0.70))
    else:
        liquidity = 0

    if liquidity >= 80:
        label = "⚡ 초고속 회전"
    elif liquidity >= 60:
        label = "🔥 빠른 회전"
    elif liquidity >= 35:
        label = "👍 보통 회전"
    elif liquidity > 0:
        label = "🐢 느린 회전"
    else:
        label = "거래량 미집계"

    return {
        "naver_purchase_count": max(0, int(naver_purchase_count or 0)),
        "naver_review_count": max(0, int(naver_review_count or 0)),
        "naver_keep_count": max(0, int(naver_keep_count or 0)),
        "naver_demand_score": naver_score,
        "daangn_total_listings": max(0, int(daangn_total_listings or 0)),
        "daangn_recent_14d_count": max(0, int(daangn_recent_14d_count or 0)),
        "daangn_demand_score": daangn_score,
        "liquidity_score": liquidity,
        "liquidity_label": label,
    }
