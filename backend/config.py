"""애플리케이션 설정 및 기본값 관리."""

from __future__ import annotations

import os
from pathlib import Path
from typing import Any

BASE_DIR = Path(__file__).resolve().parent.parent
DATA_DIR = BASE_DIR / "data"
DB_PATH = Path(os.environ.get("COSTCO_APP_DB_PATH", str(DATA_DIR / "costco_margin.db")))
FRONTEND_DIR = BASE_DIR / "frontend"

DEFAULT_SETTINGS: dict[str, Any] = {
    # 데이터 수집 & 자동 업데이트 (API 키 없이 직접 웹 검색·파싱 기본!)
    "naver_fetch_mode": "web_direct",  # "web_direct" (직접 웹 파싱, 키 불필요) | "open_api" (선택)
    "enable_daangn_fetch": True,  # 당근마켓 실제 매물 시세 파싱 활성화
    "pricing_basis": "daangn_real",  # "daangn_real" (당근 실매물 시세 우선) | "naver_ratio" (네이버 비율 추정)
    "hide_prohibited_legal": False,  # True면 법령위반(의약품·주류 등) 판매금지 품목 숨김
    "exclude_health_supplements": False,  # True면 건강기능식품(영양제·비타민 등) 탐색 목록에서 제외
    "only_verified_store": True,  # True면 실제 확인된 오프라인 매장가격 상품만 표시 (매장추정 미사용)
    "only_daangn_verified": True,  # True면 실제 당근 미개봉 거래금액이 확인된 상품만 기본 표시
    "min_liquidity_score": 40,  # 저거래 상품 숨김 기본 기준 점수 (0~100)
    "auto_update_enabled": True,
    "auto_update_interval_min": 60,  # 60분마다 코스트코+네이버 자동 갱신
    "costco_fetch_count": 260,  # 1회 동기화 시 수집할 코스트코 할인·인기 상품 수
    "exclude_oversea_naver": True,  # 네이버 해외직구 상품 제외 (국내 정품 시세 비교)
    # 선택(고급): 네이버 Open API 키 (웹 직접 파싱이 기본이므로 비워둬도 100% 동작)
    "naver_client_id": os.environ.get("NAVER_CLIENT_ID", ""),
    "naver_client_secret": os.environ.get("NAVER_CLIENT_SECRET", ""),
    "use_live_naver_api": False,
    # 코스트코 수집 설정 (매장추정 미사용: 실제 확인된 오프라인 매장가만 사용)
    "enable_costco_live_fetch": True,
    "costco_offline_discount_pct": 0.0,
    # C2C (당근 직거래 기본) 마진 계산 설정
    "trade_mode": "direct",  # "direct" (당근 직거래) | "parcel" (택배 거래)
    "resale_price_ratio": 0.90,  # 네이버 최저가 대비 예상 판매가 비율 (90%)
    "shipping_cost": 0,  # 직거래 기본 0원 (택배 모드 전환 시 3500원 권장)
    "platform_fee_rate": 0.0,  # 직거래 기본 0% (안전결제 시 3.5%)
    "min_profit_alert": 10000,  # 꿀매 알림 기준 순이익(원)
    # 필터링 기준 (신선 제외 + 부피/무게 제한)
    "size_filter_mode": "direct",  # "direct" (들고 이동 가능: 8kg/120cm) | "parcel" (택배 엄격: 5kg/100cm)
    "max_weight_kg_direct": 8.0,
    "max_weight_kg_parcel": 5.0,
    "max_dimension_sum_cm_direct": 120.0,
    "max_dimension_sum_cm_parcel": 100.0,
    "max_liquid_liters_direct": 4.5,
    "max_liquid_liters_parcel": 3.0,
    "custom_exclude_keywords": "",  # 쉼표로 구분된 사용자 추가 제외 키워드
    # 당근 판매글 템플릿 설정
    "karrot_location": "직거래 희망 (장소 협의 가능)",
}

TRADE_MODE_PRESETS: dict[str, dict[str, Any]] = {
    "direct": {
        "label": "당근 동네 직거래",
        "shipping_cost": 0,
        "platform_fee_rate": 0.0,
        "size_filter_mode": "direct",
    },
    "parcel": {
        "label": "택배 거래 (당근택배/번개)",
        "shipping_cost": 3500,
        "platform_fee_rate": 0.035,
        "size_filter_mode": "parcel",
    },
}
