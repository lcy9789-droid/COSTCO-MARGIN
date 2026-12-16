"""코스트코 상품 데이터 소스 어댑터 (온라인 공개 조회, 일괄 텍스트/CSV 파서, 실전 샘플 카탈로그)."""

from __future__ import annotations

import csv
import hashlib
import io
import re
from typing import Any
from urllib.parse import quote

import requests

# 코스트코 온라인 공개 엔드포인트에서 탐색할 주요 리셀 인기 검색어 (신선·대형 제외)
COSTCO_LIVE_SEARCH_QUERIES = [
    "비타민",
    "오메가3",
    "유산균",
    "크림",
    "텀블러",
    "원두",
    "면도기",
    "블렌더",
]


def _make_sample_naver_candidates(
    title: str, brand: str, prices: list[tuple[str, int]]
) -> list[dict[str, Any]]:
    query = quote(title)
    results = []
    for idx, (mall, price) in enumerate(prices):
        results.append(
            {
                "title": title,
                "lprice": str(price),
                "mallName": mall,
                "brand": brand,
                "productType": "1" if idx == 0 else "2",
                "productId": f"sample_{abs(hash((title, mall))) % 10**9}",
                "link": f"https://search.shopping.naver.com/search/all?query={query}",
                "image": "",
            }
        )
    return results


# 한국 코스트코 인기 상품 실전 샘플 카탈로그
# (통과 고마진/중마진 상품 + 오탐 방지 검증용 상품 + 신선식품 차단 검증용 + 부피초과 차단 검증용)
SAMPLE_COSTCO_CATALOG: list[dict[str, Any]] = [
    # === 건강기능식품 (고마진/고회전 리셀 핵심 카테고리) ===
    {
        "costco_code": "KR-100101",
        "name": "센트룸 멀티구미 80정 x 2병 (총 160정)",
        "brand": "센트룸",
        "category": "건강기능식품",
        "subcategory": "종합비타민",
        "storage_type": "ambient",
        "costco_price": 27900,
        "costco_regular_price": 34900,
        "costco_discount": 7000,
        "is_on_sale": True,
        "weight_kg": 0.65,
        "dimension_sum_cm": 38,
        "description": "코스트코 주간 할인 특가 멀티비타민 구미 2병 구성",
        "sample_naver": _make_sample_naver_candidates(
            "센트룸 멀티구미 80정 2병 160정",
            "센트룸",
            [("네이버쇼핑 최저가몰", 46800), ("비타민하우스", 48900), ("헬스스토어", 51000)],
        ),
    },
    {
        "costco_code": "KR-100102",
        "name": "종근당건강 락토핏 골드 유산균 50포 x 4통 (200포)",
        "brand": "종근당건강",
        "category": "건강기능식품",
        "subcategory": "유산균",
        "storage_type": "ambient",
        "costco_price": 31900,
        "costco_regular_price": 38900,
        "costco_discount": 7000,
        "is_on_sale": True,
        "weight_kg": 0.85,
        "dimension_sum_cm": 48,
        "description": "상온 보관 대용량 200포 기획팩, 당근 인기 회전 품목",
        "sample_naver": _make_sample_naver_candidates(
            "종근당건강 락토핏 골드 유산균 50포 4통 200포",
            "종근당건강",
            [("공식스마트스토어", 49500), ("건강몰", 51900), ("마켓플러스", 53000)],
        ),
    },
    {
        "costco_code": "KR-100103",
        "name": "커클랜드 시그니처 알티지 오메가3 180캡슐",
        "brand": "커클랜드",
        "category": "건강기능식품",
        "subcategory": "오메가3",
        "storage_type": "ambient",
        "costco_price": 24990,
        "costco_regular_price": 29990,
        "costco_discount": 5000,
        "is_on_sale": True,
        "weight_kg": 0.42,
        "dimension_sum_cm": 28,
        "description": "코스트코 대표 PB 영양제, 고함량 rTG 오메가3",
        "sample_naver": _make_sample_naver_candidates(
            "커클랜드 시그니처 알티지 오메가3 180캡슐",
            "커클랜드",
            [("코코리셀몰", 38900), ("직구스토어", 41500), ("비타마켓", 42900)],
        ),
    },
    {
        "costco_code": "KR-100104",
        "name": "고려은단 비타민C 1000 이지 300정",
        "brand": "고려은단",
        "category": "건강기능식품",
        "subcategory": "비타민C",
        "storage_type": "ambient",
        "costco_price": 19900,
        "costco_regular_price": 24900,
        "costco_discount": 5000,
        "is_on_sale": True,
        "weight_kg": 0.55,
        "dimension_sum_cm": 36,
        "description": "영국산 비타민C 300정 코스트코 전용 규격",
        "sample_naver": _make_sample_naver_candidates(
            "고려은단 비타민C 1000 이지 300정",
            "고려은단",
            [("이마트몰", 31500), ("네이버 최저가", 32800), ("헬시팜", 34000)],
        ),
    },
    {
        "costco_code": "KR-100105",
        "name": "오쏘몰 이뮨 멀티비타민 미네랄 30일분 (30병)",
        "brand": "오쏘몰",
        "category": "건강기능식품",
        "subcategory": "프리미엄 비타민",
        "storage_type": "ambient",
        "costco_price": 79900,
        "costco_regular_price": 94900,
        "costco_discount": 15000,
        "is_on_sale": True,
        "weight_kg": 1.4,
        "dimension_sum_cm": 56,
        "description": "독일 정품 오쏘몰 30일분 선물/리셀 수요 매우 높음",
        "sample_naver": _make_sample_naver_candidates(
            "오쏘몰 이뮨 멀티비타민 미네랄 30일분 30병",
            "오쏘몰",
            [("동아제약공식몰", 118000), ("네이버쇼핑", 121000), ("백화점몰", 125000)],
        ),
    },
    {
        "costco_code": "KR-100106",
        "name": "나우푸드 밀크씨슬 실리마린 300mg 200캡슐",
        "brand": "나우푸드",
        "category": "건강기능식품",
        "subcategory": "간건강",
        "storage_type": "ambient",
        "costco_price": 21900,
        "costco_regular_price": 25900,
        "costco_discount": 4000,
        "is_on_sale": True,
        "weight_kg": 0.32,
        "dimension_sum_cm": 24,
        "description": "상온 보관 밀크씨슬 (유제품 오탐 방지 검증 품목)",
        "sample_naver": _make_sample_naver_candidates(
            "나우푸드 밀크씨슬 실리마린 300mg 200캡슐",
            "나우푸드",
            [("영양제몰", 33900), ("헬스플러스", 35500)],
        ),
    },
    # === 뷰티/스킨케어 (가볍고 마진 좋은 C2C 최강 카테고리) ===
    {
        "costco_code": "KR-200201",
        "name": "세타필 모이스처라이징 크림 550g x 2개",
        "brand": "세타필",
        "category": "뷰티/화장품",
        "subcategory": "바디/스킨케어",
        "storage_type": "ambient",
        "costco_price": 23990,
        "costco_regular_price": 29990,
        "costco_discount": 6000,
        "is_on_sale": True,
        "weight_kg": 1.25,
        "dimension_sum_cm": 42,
        "description": "대용량 보습크림 2개입 (유제품 크림 오탐 방지 검증 품목)",
        "sample_naver": _make_sample_naver_candidates(
            "세타필 모이스처라이징 크림 550g 2개",
            "세타필",
            [("세타필공식몰", 39800), ("뷰티마켓", 41900), ("올리브몰", 43500)],
        ),
    },
    {
        "costco_code": "KR-200202",
        "name": "에스트라 아토베리어 365 크림 100ml x 2개 기획세트",
        "brand": "에스트라",
        "category": "뷰티/화장품",
        "subcategory": "스킨케어",
        "storage_type": "ambient",
        "costco_price": 38900,
        "costco_regular_price": 46900,
        "costco_discount": 8000,
        "is_on_sale": True,
        "weight_kg": 0.35,
        "dimension_sum_cm": 30,
        "description": "피부장벽 보습 크림 대용량 2개입, 당근 초인기 품목",
        "sample_naver": _make_sample_naver_candidates(
            "에스트라 아토베리어 365 크림 100ml 2개",
            "에스트라",
            [("아모레몰", 61500), ("네이버최저가", 63000), ("뷰티스토어", 65000)],
        ),
    },
    {
        "costco_code": "KR-200203",
        "name": "리쥬란 힐러 턴오버 연어 PDRN 앰플 30ml x 2개",
        "brand": "리쥬란",
        "category": "뷰티/화장품",
        "subcategory": "앰플/세럼",
        "storage_type": "ambient",
        "costco_price": 45900,
        "costco_regular_price": 56900,
        "costco_discount": 11000,
        "is_on_sale": True,
        "weight_kg": 0.28,
        "dimension_sum_cm": 28,
        "description": "코스트코 뷰티 할인 특가 (연어 수산 오탐 방지 검증 품목)",
        "sample_naver": _make_sample_naver_candidates(
            "리쥬란 힐러 턴오버 연어 PDRN 앰플 30ml 2개",
            "리쥬란",
            [("리쥬란공식", 74000), ("코스메틱몰", 76500), ("뷰티존", 79000)],
        ),
    },
    {
        "costco_code": "KR-200204",
        "name": "닥터지 레드 블레미쉬 클리어 수딩 크림 70ml x 2개 + 30ml",
        "brand": "닥터지",
        "category": "뷰티/화장품",
        "subcategory": "스킨케어",
        "storage_type": "ambient",
        "costco_price": 26900,
        "costco_regular_price": 32900,
        "costco_discount": 6000,
        "is_on_sale": True,
        "weight_kg": 0.45,
        "dimension_sum_cm": 32,
        "description": "남녀공용 인기 수분크림 기획세트",
        "sample_naver": _make_sample_naver_candidates(
            "닥터지 레드 블레미쉬 클리어 수딩 크림 70ml 2개",
            "닥터지",
            [("닥터지스토어", 42500), ("뷰티플러스", 44800)],
        ),
    },
    {
        "costco_code": "KR-200205",
        "name": "피지오겔 DMT 페이셜 크림 150ml x 2개",
        "brand": "피지오겔",
        "category": "뷰티/화장품",
        "subcategory": "스킨케어",
        "storage_type": "ambient",
        "costco_price": 31900,
        "costco_regular_price": 38900,
        "costco_discount": 7000,
        "is_on_sale": True,
        "weight_kg": 0.42,
        "dimension_sum_cm": 30,
        "description": "겨울철/환절기 당근 급상승 보습크림",
        "sample_naver": _make_sample_naver_candidates(
            "피지오겔 DMT 페이셜 크림 150ml 2개",
            "피지오겔",
            [("LG생활건강몰", 48900), ("스킨스토어", 51000)],
        ),
    },
    {
        "costco_code": "KR-200206",
        "name": "조말론 런던 블랙베리 앤 베이 코롱 100ml",
        "brand": "조말론",
        "category": "뷰티/화장품",
        "subcategory": "향수",
        "storage_type": "ambient",
        "costco_price": 139900,
        "costco_regular_price": 159900,
        "costco_discount": 20000,
        "is_on_sale": True,
        "weight_kg": 0.45,
        "dimension_sum_cm": 32,
        "description": "코스트코 명품 향수 코너 한정입고 특가",
        "sample_naver": _make_sample_naver_candidates(
            "조말론 런던 블랙베리 앤 베이 코롱 100ml",
            "조말론",
            [("신세계백화점", 198000), ("퍼퓸갤러리", 189000), ("명품뷰티", 194000)],
        ),
    },
    # === 소형가전 / 디지털 (고단가·고순이익 핵심 품목) ===
    {
        "costco_code": "KR-300301",
        "name": "브라운 시리즈9 프로 전기면도기 9465cc (세척스테이션 포함)",
        "brand": "브라운",
        "category": "소형가전",
        "subcategory": "이미용가전",
        "storage_type": "ambient",
        "costco_price": 269900,
        "costco_regular_price": 329900,
        "costco_discount": 60000,
        "is_on_sale": True,
        "weight_kg": 1.35,
        "dimension_sum_cm": 62,
        "description": "코스트코 연말/행사 초특가 전기면도기",
        "sample_naver": _make_sample_naver_candidates(
            "브라운 시리즈9 프로 전기면도기 9465cc",
            "브라운",
            [("브라운공식스토어", 369000), ("하이마트", 379000), ("가전최저가", 362000)],
        ),
    },
    {
        "costco_code": "KR-300302",
        "name": "오랄비 iO6 전동칫솔 듀오패키지 (본체 2개 + 리필모 4개)",
        "brand": "오랄비",
        "category": "소형가전",
        "subcategory": "구강가전",
        "storage_type": "ambient",
        "costco_price": 149900,
        "costco_regular_price": 189900,
        "costco_discount": 40000,
        "is_on_sale": True,
        "weight_kg": 0.95,
        "dimension_sum_cm": 54,
        "description": "부부/커플 듀오팩 구성, 낱개 소분 판매도 인기",
        "sample_naver": _make_sample_naver_candidates(
            "오랄비 iO6 전동칫솔 듀오패키지 본체 2개",
            "오랄비",
            [("오랄비공식몰", 219000), ("디지털존", 209000), ("가전마켓", 224000)],
        ),
    },
    {
        "costco_code": "KR-300303",
        "name": "애플 에어팟 프로 2세대 USB-C (MTJV3KH/A)",
        "brand": "애플",
        "category": "소형가전",
        "subcategory": "음향기기",
        "storage_type": "ambient",
        "costco_price": 274900,
        "costco_regular_price": 299900,
        "costco_discount": 25000,
        "is_on_sale": True,
        "weight_kg": 0.25,
        "dimension_sum_cm": 26,
        "description": "초소형 고회전 상품 (사과/애플 오탐 방지 검증 품목)",
        "sample_naver": _make_sample_naver_candidates(
            "애플 에어팟 프로 2세대 USB-C MTJV3KH/A",
            "애플",
            [("애플공식리셀러", 329000), ("네이버쇼핑", 319000), ("디지털몰", 335000)],
        ),
    },
    {
        "costco_code": "KR-300304",
        "name": "필립스 소닉케어 프로텍티브클린 4300 전동칫솔 2입 세트",
        "brand": "필립스",
        "category": "소형가전",
        "subcategory": "구강가전",
        "storage_type": "ambient",
        "costco_price": 94900,
        "costco_regular_price": 119900,
        "costco_discount": 25000,
        "is_on_sale": True,
        "weight_kg": 0.8,
        "dimension_sum_cm": 48,
        "description": "2개입 세트 할인 시 마진 우수",
        "sample_naver": _make_sample_naver_candidates(
            "필립스 소닉케어 프로텍티브클린 4300 전동칫솔 2입",
            "필립스",
            [("필립스공식", 134000), ("가전플러스", 129000)],
        ),
    },
    {
        "costco_code": "KR-300305",
        "name": "닌자 블라스트 무선 휴대용 블렌더 2개입 세트",
        "brand": "닌자",
        "category": "소형가전",
        "subcategory": "주방소형가전",
        "storage_type": "ambient",
        "costco_price": 79900,
        "costco_regular_price": 99900,
        "costco_discount": 20000,
        "is_on_sale": True,
        "weight_kg": 1.6,
        "dimension_sum_cm": 58,
        "description": "SNS 품절대란 휴대용 무선 믹서기 2입",
        "sample_naver": _make_sample_naver_candidates(
            "닌자 블라스트 무선 휴대용 블렌더 2개입",
            "닌자",
            [("샤크닌자공식", 118000), ("주방가전몰", 114000)],
        ),
    },
    # === 주방/생활용품 (휴대 가능 소형/중형 품목) ===
    {
        "costco_code": "KR-400401",
        "name": "브리타 막스트라 프로 정수기 필터 6개입",
        "brand": "브리타",
        "category": "주방/생활",
        "subcategory": "정수기필터",
        "storage_type": "ambient",
        "costco_price": 34900,
        "costco_regular_price": 42900,
        "costco_discount": 8000,
        "is_on_sale": True,
        "weight_kg": 0.85,
        "dimension_sum_cm": 45,
        "description": "지속 재구매 수요 최상, 당근에서 즉시 판매되는 스테디셀러",
        "sample_naver": _make_sample_naver_candidates(
            "브리타 막스트라 프로 정수기 필터 6개입",
            "브리타",
            [("브리타공식몰", 52900), ("리빙마켓", 49800), ("홈스토어", 53500)],
        ),
    },
    {
        "costco_code": "KR-400402",
        "name": "스탠리 퀜처 H2.0 플로우스테이트 텀블러 887ml x 2개입",
        "brand": "스탠리",
        "category": "주방/생활",
        "subcategory": "텀블러",
        "storage_type": "ambient",
        "costco_price": 54900,
        "costco_regular_price": 64900,
        "costco_discount": 10000,
        "is_on_sale": True,
        "weight_kg": 1.15,
        "dimension_sum_cm": 58,
        "description": "인기 파스텔 컬러 2개입 세트",
        "sample_naver": _make_sample_naver_candidates(
            "스탠리 퀜처 H2.0 플로우스테이트 텀블러 887ml 2개입",
            "스탠리",
            [("스탠리공식", 84000), ("아웃도어몰", 79500), ("캠핑존", 82000)],
        ),
    },
    {
        "costco_code": "KR-400403",
        "name": "테팔 인덕션 티타늄 프라이팬 28cm + 궁중팬 28cm 2종 세트",
        "brand": "테팔",
        "category": "주방/생활",
        "subcategory": "조리도구",
        "storage_type": "ambient",
        "costco_price": 39900,
        "costco_regular_price": 49900,
        "costco_discount": 10000,
        "is_on_sale": True,
        "weight_kg": 2.1,
        "dimension_sum_cm": 82,
        "description": "직거래 운반 가능한 경량 주방 2종 세트",
        "sample_naver": _make_sample_naver_candidates(
            "테팔 인덕션 티타늄 프라이팬 28cm 궁중팬 28cm 2종",
            "테팔",
            [("테팔공식몰", 57900), ("키친몰", 54800)],
        ),
    },
    # === 패션/잡화 ===
    {
        "costco_code": "KR-500501",
        "name": "캘빈클라인 남성 코튼 스트레치 드로즈 5매입",
        "brand": "캘빈클라인",
        "category": "패션/잡화",
        "subcategory": "언더웨어",
        "storage_type": "ambient",
        "costco_price": 29990,
        "costco_regular_price": 36990,
        "costco_discount": 7000,
        "is_on_sale": True,
        "weight_kg": 0.45,
        "dimension_sum_cm": 35,
        "description": "코스트코 패션 베스트셀러, 미개봉 새상품 회전 빠름",
        "sample_naver": _make_sample_naver_candidates(
            "캘빈클라인 남성 코튼 스트레치 드로즈 5매입",
            "캘빈클라인",
            [("언더웨어몰", 46900), ("패션플러스", 48500)],
        ),
    },
    {
        "costco_code": "KR-500502",
        "name": "크록스 클래식 클로그 남녀공용 샌들",
        "brand": "크록스",
        "category": "패션/잡화",
        "subcategory": "신발",
        "storage_type": "ambient",
        "costco_price": 34900,
        "costco_regular_price": 39900,
        "costco_discount": 5000,
        "is_on_sale": True,
        "weight_kg": 0.55,
        "dimension_sum_cm": 56,
        "description": "인기 사이즈(240~270) 위주 당근 직거래 강세",
        "sample_naver": _make_sample_naver_candidates(
            "크록스 클래식 클로그 남녀공용 샌들",
            "크록스",
            [("크록스공식", 49900), ("슈즈마켓", 46800)],
        ),
    },
    # === 상온 가공식품 / 커피 (유통기한 넉넉하고 가벼운 인기 품목) ===
    {
        "costco_code": "KR-600601",
        "name": "스타벅스 네스프레소 호환 캡슐커피 60캡슐 버라이어티팩",
        "brand": "스타벅스",
        "category": "상온식품/커피",
        "subcategory": "캡슐커피",
        "storage_type": "ambient",
        "costco_price": 27900,
        "costco_regular_price": 33900,
        "costco_discount": 6000,
        "is_on_sale": True,
        "weight_kg": 0.65,
        "dimension_sum_cm": 44,
        "description": "상온 장기보관 캡슐커피, 당근 거래량 최상위",
        "sample_naver": _make_sample_naver_candidates(
            "스타벅스 네스프레소 호환 캡슐커피 60캡슐",
            "스타벅스",
            [("네슬레공식", 42500), ("커피창고", 41200)],
        ),
    },
    {
        "costco_code": "KR-600602",
        "name": "초즌푸드 100% 퓨어 아보카도 오일 1L",
        "brand": "초즌푸드",
        "category": "상온식품/커피",
        "subcategory": "식용유/오일",
        "storage_type": "ambient",
        "costco_price": 17990,
        "costco_regular_price": 21990,
        "costco_discount": 4000,
        "is_on_sale": True,
        "weight_kg": 1.35,
        "dimension_sum_cm": 42,
        "description": "상온 오일 (청과 아보카도 오탐 방지 검증 품목)",
        "sample_naver": _make_sample_naver_candidates(
            "초즌푸드 100% 퓨어 아보카도 오일 1L",
            "초즌푸드",
            [("수입식품몰", 27900), ("오일마켓", 29500)],
        ),
    },
    {
        "costco_code": "KR-600603",
        "name": "마누카헬스 MGO 400+ 마누카꿀 500g",
        "brand": "마누카헬스",
        "category": "상온식품/커피",
        "subcategory": "꿀/시럽",
        "storage_type": "ambient",
        "costco_price": 46900,
        "costco_regular_price": 56900,
        "costco_discount": 10000,
        "is_on_sale": True,
        "weight_kg": 0.72,
        "dimension_sum_cm": 32,
        "description": "뉴질랜드 정품 마누카꿀, 유통기한 2년 이상 상온보관",
        "sample_naver": _make_sample_naver_candidates(
            "마누카헬스 MGO 400+ 마누카꿀 500g",
            "마누카헬스",
            [("마누카공식몰", 72000), ("건강푸드", 68500)],
        ),
    },
    {
        "costco_code": "KR-600604",
        "name": "호놀룰루 쿠키 초콜릿 칩 마카다미아 454g",
        "brand": "호놀룰루쿠키",
        "category": "상온식품/커피",
        "subcategory": "과자/스낵",
        "storage_type": "ambient",
        "costco_price": 18490,
        "costco_regular_price": 18490,
        "costco_discount": 0,
        "is_on_sale": False,
        "weight_kg": 0.5,
        "dimension_sum_cm": 38,
        "description": "입고 시 빠르게 품절되는 인기 상온 쿠키 (마진 보통/비교용)",
        "sample_naver": _make_sample_naver_candidates(
            "호놀룰루 쿠키 초콜릿 칩 마카다미아 454g",
            "호놀룰루쿠키",
            [("스낵마켓", 23900), ("과자스토어", 25500)],
        ),
    },
    # === [필터 자동 제외 검증용] 신선식품 6종 (고기/생선/청과/베이커리/냉동) ===
    {
        "costco_code": "KR-900001",
        "name": "미국산 프라임 소고기 척아이롤 스테이크 (냉장) 2kg",
        "brand": "커클랜드",
        "category": "정육/축산",
        "subcategory": "소고기",
        "storage_type": "chilled",
        "costco_price": 49900,
        "costco_regular_price": 54900,
        "costco_discount": 5000,
        "is_on_sale": True,
        "weight_kg": 2.0,
        "dimension_sum_cm": 50,
        "description": "냉장 정육 상품 - 신선식품 필터 자동 제외 대상",
        "sample_naver": [],
    },
    {
        "costco_code": "KR-900002",
        "name": "노르웨이 생연어 필렛 (냉장) 1.5kg",
        "brand": "커클랜드",
        "category": "수산/해산물",
        "subcategory": "연어",
        "storage_type": "chilled",
        "costco_price": 46900,
        "costco_regular_price": 49900,
        "costco_discount": 3000,
        "is_on_sale": True,
        "weight_kg": 1.5,
        "dimension_sum_cm": 48,
        "description": "냉장 수산 생선 - 신선식품 필터 자동 제외 대상",
        "sample_naver": [],
    },
    {
        "costco_code": "KR-900003",
        "name": "코스트코 패밀리 모둠 초밥 36입",
        "brand": "커클랜드",
        "category": "델리/즉석조리",
        "subcategory": "초밥",
        "storage_type": "chilled",
        "costco_price": 25990,
        "costco_regular_price": 25990,
        "costco_discount": 0,
        "is_on_sale": False,
        "weight_kg": 1.2,
        "dimension_sum_cm": 55,
        "description": "당일 소비 델리 수산 - 신선식품 필터 자동 제외 대상",
        "sample_naver": [],
    },
    {
        "costco_code": "KR-900004",
        "name": "국내산 설향 생딸기 1kg",
        "brand": "국내산",
        "category": "청과/과일",
        "subcategory": "딸기",
        "storage_type": "fresh",
        "costco_price": 19900,
        "costco_regular_price": 22900,
        "costco_discount": 3000,
        "is_on_sale": True,
        "weight_kg": 1.0,
        "dimension_sum_cm": 40,
        "description": "신선 과일 - 신선식품 필터 자동 제외 대상",
        "sample_naver": [],
    },
    {
        "costco_code": "KR-900005",
        "name": "커클랜드 수플레 치즈케이크 1.3kg",
        "brand": "커클랜드",
        "category": "베이커리",
        "subcategory": "케이크",
        "storage_type": "chilled",
        "costco_price": 17990,
        "costco_regular_price": 17990,
        "costco_discount": 0,
        "is_on_sale": False,
        "weight_kg": 1.3,
        "dimension_sum_cm": 52,
        "description": "냉장 베이커리 - 신선식품 필터 자동 제외 대상",
        "sample_naver": [],
    },
    {
        "costco_code": "KR-900006",
        "name": "비비고 왕교자 만두 (냉동) 1.4kg x 2봉",
        "brand": "비비고",
        "category": "냉동식품",
        "subcategory": "만두",
        "storage_type": "frozen",
        "costco_price": 18990,
        "costco_regular_price": 21990,
        "costco_discount": 3000,
        "is_on_sale": True,
        "weight_kg": 2.8,
        "dimension_sum_cm": 60,
        "description": "냉동식품 - 신선/냉동 필터 자동 제외 대상",
        "sample_naver": [],
    },
    # === [필터 자동 제외 검증용] 부피/무게 초과 6종 ===
    {
        "costco_code": "KR-910001",
        "name": "삼성 65인치 QLED 4K 스마트 TV (KQ65QD60AFXKR)",
        "brand": "삼성전자",
        "category": "대형가전",
        "subcategory": "TV",
        "storage_type": "ambient",
        "costco_price": 1199000,
        "costco_regular_price": 1399000,
        "costco_discount": 200000,
        "is_on_sale": True,
        "weight_kg": 24.5,
        "dimension_sum_cm": 265,
        "description": "대형가전 - 부피/무게 필터 자동 제외 대상",
        "sample_naver": [],
    },
    {
        "costco_code": "KR-910002",
        "name": "코스트코 천연가죽 1인 전동 리클라이너 소파",
        "brand": "길만크릭",
        "category": "가구",
        "subcategory": "소파",
        "storage_type": "ambient",
        "costco_price": 599000,
        "costco_regular_price": 699000,
        "costco_discount": 100000,
        "is_on_sale": True,
        "weight_kg": 48.0,
        "dimension_sum_cm": 285,
        "description": "대형가구 - 부피/무게 필터 자동 제외 대상",
        "sample_naver": [],
    },
    {
        "costco_code": "KR-910003",
        "name": "커클랜드 시그니처 바스 티슈 3겹 두루마리 화장지 30롤",
        "brand": "커클랜드",
        "category": "주방/생활",
        "subcategory": "제지류",
        "storage_type": "ambient",
        "costco_price": 24990,
        "costco_regular_price": 27990,
        "costco_discount": 3000,
        "is_on_sale": True,
        "weight_kg": 6.5,
        "dimension_sum_cm": 145,
        "description": "부피가 매우 큰 30롤 화장지 - 부피 필터 자동 제외 대상",
        "sample_naver": [],
    },
    {
        "costco_code": "KR-910004",
        "name": "고릴라 랙 5단 중량 철제 선반 (122x46x183cm)",
        "brand": "고릴라랙",
        "category": "가구",
        "subcategory": "선반",
        "storage_type": "ambient",
        "costco_price": 89900,
        "costco_regular_price": 109900,
        "costco_discount": 20000,
        "is_on_sale": True,
        "weight_kg": 34.0,
        "dimension_sum_cm": 351,
        "description": "초중량 철제선반 - 부피/무게 필터 자동 제외 대상",
        "sample_naver": [],
    },
    {
        "costco_code": "KR-910005",
        "name": "임금님표 이천쌀 특등급 백미 20kg",
        "brand": "이천쌀",
        "category": "상온식품/커피",
        "subcategory": "곡류",
        "storage_type": "ambient",
        "costco_price": 59900,
        "costco_regular_price": 65900,
        "costco_discount": 6000,
        "is_on_sale": True,
        "weight_kg": 20.0,
        "dimension_sum_cm": 110,
        "description": "20kg 초중량 - 중량 필터 자동 제외 대상",
        "sample_naver": [],
    },
    {
        "costco_code": "KR-910006",
        "name": "커클랜드 시그니처 생수 2L x 12병 (총 24L)",
        "brand": "커클랜드",
        "category": "상온식품/커피",
        "subcategory": "음료/생수",
        "storage_type": "ambient",
        "costco_price": 7990,
        "costco_regular_price": 7990,
        "costco_discount": 0,
        "is_on_sale": False,
        "weight_kg": 24.5,
        "dimension_sum_cm": 125,
        "description": "대용량 생수 - 액체/중량 필터 자동 제외 대상",
        "sample_naver": [],
    },
]


def infer_category(name: str) -> str:
    """상품명에서 대표 카테고리 자동 추론."""
    lower = name.lower()
    mapping = [
        ("정육/축산", ("소고기", "돼지고기", "삼겹살", "목살", "한우", "갈비", "닭가슴살", "스테이크", "불고기")),
        ("수산/해산물", ("연어", "고등어", "초밥", "새우", "갈치", "전복", "랍스터", "회 ", "오징어")),
        ("청과/과일", ("딸기", "사과", "샤인머스캣", "블루베리", "체리", "바나나", "망고", "토마토")),
        ("베이커리", ("케이크", "크루아상", "머핀", "베이글", "식빵", "디너롤", "타르트")),
        ("냉동식품", ("냉동", "만두", "아이스크림", "하겐다즈", "감자튀김")),
        ("가구", ("소파", "리클라이너", "매트리스", "침대", "책상", "식탁", "선반", "철제선반", "안마의자")),
        ("대형가전", ("냉장고", "세탁기", "건조기", "스타일러", "에어컨", "qled", "oled", "스마트 tv", "식기세척기")),
        ("건강기능식품", ("비타민", "오메가", "유산균", "락토핏", "센트룸", "오쏘몰", "밀크씨슬", "루테인", "마그네슘", "프로폴리스", "콜라겐", "영양제")),
        ("뷰티/화장품", ("크림", "앰플", "세럼", "로션", "선스틱", "샴푸", "바디워시", "향수", "코롱", "세타필", "에스트라", "닥터지", "리쥬란", "피지오겔", "조말론", "가히")),
        ("소형가전", ("면도기", "전동칫솔", "에어팟", "드라이어", "에어랩", "블렌더", "믹서기", "커피머신", "청소기", "에어프라이어", "브라운", "오랄비", "필립스", "다이슨", "닌자")),
        ("주방/생활", ("브리타", "필터", "텀블러", "스탠리", "프라이팬", "테팔", "냄비", "화장지", "키친타월", "세제", "섬유유연제")),
        ("패션/잡화", ("드로즈", "팬티", "양말", "크록스", "운동화", "패딩", "자켓", "후드", "티셔츠", "캘빈클라인", "폴로", "노스페이스", "나이키", "아디다스")),
        ("상온식품/커피", ("원두", "캡슐", "커피", "올리브오일", "아보카도 오일", "마누카", "꿀", "쿠키", "초콜릿", "아몬드", "견과", "쌀", "생수", "라면", "스팸")),
    ]
    for cat, keywords in mapping:
        if any(k in lower for k in keywords):
            return cat
    return "기타"


def infer_brand(name: str) -> str:
    """상품명 첫 토큰 또는 알려진 브랜드 키워드 추출."""
    known = (
        "커클랜드", "센트룸", "종근당건강", "고려은단", "오쏘몰", "나우푸드",
        "세타필", "에스트라", "리쥬란", "닥터지", "피지오겔", "조말론",
        "브라운", "오랄비", "애플", "필립스", "닌자", "다이슨", "발뮤다",
        "브리타", "스탠리", "테팔", "캘빈클라인", "크록스", "스타벅스",
        "초즌푸드", "마누카헬스", "호놀룰루쿠키", "삼성", "LG", "비비고",
    )
    lower = name.lower()
    for b in known:
        if b.lower() in lower:
            return b
    first = re.sub(r"^\[[^\]]+\]\s*", "", name.strip()).split()
    return first[0][:20] if first else ""


def _map_costco_url_to_category(url_path: str, name: str) -> tuple[str, str]:
    """코스트코 공식 URL 경로에서 (한국어 카테고리, 보관방식) 추론."""
    lower = (url_path or "").lower()
    if any(k in lower for k in ("/frozen",)):
        return ("냉동식품", "frozen")
    if any(k in lower for k in ("/chilled", "/refrigerated", "/meat", "/seafood", "/fresh", "/bakery", "/deli", "/produce")):
        return ("신선식품", "chilled")
    if any(k in lower for k in ("/furniture", "/mattresses", "/patio", "/outdoor-living")):
        return ("가구", "ambient")
    if any(k in lower for k in ("/tires", "/automotive")):
        return ("자동차/타이어", "ambient")
    if any(k in lower for k in ("/refrigerators", "/washers", "/dryers", "/tvs", "/electric-ranges", "/gas-stoves", "/dishwashers", "/air-conditioners")):
        return ("대형가전", "ambient")
    if "/healthsupplement" in lower or "/health-beauty" in lower and any(w in name for w in ("비타민", "오메가", "유산균", "효소", "캡슐", "정")):
        return ("건강기능식품", "ambient")
    if "/beautyhouseholdpersonal-care" in lower or "/beauty" in lower or "/personal-care" in lower:
        if any(w in name.lower() for w in ("치약", "세제", "휴지", "화장지", "타월", "청소", "필터")):
            return ("주방/생활", "ambient")
        return ("뷰티/화장품", "ambient")
    if "/appliances" in lower or "/electronics" in lower or "/computers" in lower:
        return ("소형가전", "ambient")
    if "/clothingbagsaccessories" in lower or "/clothing" in lower or "/jewelry" in lower or "/shoes" in lower:
        return ("패션/잡화", "ambient")
    if "/kitchen" in lower or "/home" in lower or "/household" in lower or "/hardware" in lower:
        return ("주방/생활", "ambient")
    if "/grocery" in lower or "/food" in lower or "/beverages" in lower or "/coffee" in lower:
        return ("상온식품/커피", "ambient")
    return (infer_category(name), "ambient")


def fetch_costco_online_live(
    max_items: int = 260,
    include_categories: bool = True,
    timeout: float = 10.0,
) -> dict[str, Any]:
    """코스트코 코리아 공식 스페셜 할인(다페이지) + 주요 인기 카테고리 실시간 직접 수집."""
    headers = {
        "User-Agent": (
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        ),
        "Accept": "application/json",
        "Accept-Language": "ko-KR,ko;q=0.9",
    }
    collected: dict[str, dict[str, Any]] = {}
    url = "https://www.costco.co.kr/rest/v2/korea/products/search"

    # 1순위: 현재 스페셜 할인 상품(SpecialPriceOffers) 최대 5페이지(240개) 수집
    query_plans: list[tuple[str, int, int]] = []
    special_target = min(240, max(48, max_items))
    pages_needed = max(1, min(5, (special_target + 47) // 48))
    for page_idx in range(pages_needed):
        remaining = special_target - page_idx * 48
        if remaining <= 0:
            break
        query_plans.append((":relevance:allCategories:SpecialPriceOffers", page_idx, min(48, remaining)))

    if include_categories:
        # 뷰티, 패션, 소형가전, 건강기능식품, 주방/생활 인기 카테고리 고르게 보강
        query_plans.append((":relevance:allCategories:BeautyHouseholdPersonal-Care", 0, 24))
        query_plans.append((":relevance:allCategories:ClothingBagsAccessories", 0, 24))
        query_plans.append((":relevance:allCategories:Appliances", 0, 24))
        query_plans.append((":relevance:allCategories:HealthSupplement", 0, 24))

    total_special_available = 0

    for query_str, page_num, page_size in query_plans:
        if len(collected) >= max_items + 60:
            break
        params = {
            "query": query_str,
            "pageSize": page_size,
            "currentPage": page_num,
            "fields": "FULL",
        }
        try:
            resp = requests.get(url, headers=headers, params=params, timeout=timeout)
        except requests.RequestException as exc:
            if collected:
                break
            return {
                "ok": False,
                "status": "network_error",
                "message": f"코스트코 온라인몰 연결 실패 ({type(exc).__name__})",
                "items": [],
            }

        if resp.status_code in (401, 403, 429, 503):
            if collected:
                break
            return {
                "ok": False,
                "status": "waf_blocked",
                "message": f"코스트코 온라인몰 접근 제한 (HTTP {resp.status_code})",
                "items": [],
            }

        ctype = resp.headers.get("Content-Type", "").lower()
        if resp.status_code != 200 or "json" not in ctype:
            continue

        try:
            payload = resp.json()
        except ValueError:
            continue

        if "SpecialPriceOffers" in query_str and page_num == 0:
            total_special_available = int((payload.get("pagination") or {}).get("totalResults") or 0)

        for p in payload.get("products", []):
            code = str(p.get("code") or "").strip()
            name = str(p.get("name") or "").strip()
            price_obj = p.get("price") or {}
            price_val = int(round(float(price_obj.get("value") or 0)))
            if not code or not name or price_val <= 0:
                continue

            # 품절 상품 스킵
            stock_status = str((p.get("stock") or {}).get("stockLevelStatus") or "inStock")
            if stock_status == "outOfStock":
                continue

            base_price_obj = p.get("basePrice") or price_obj
            regular_price = int(round(float(base_price_obj.get("value") or price_val)))
            disc_obj = p.get("discountPrice") or {}
            discount = int(round(float(disc_obj.get("value") or max(0, regular_price - price_val))))

            coupon = p.get("couponDiscount") or {}
            end_date_raw = str(coupon.get("discountEndDate") or p.get("discountEndDate") or "")
            end_date_str = end_date_raw[:10] if len(end_date_raw) >= 10 else ""

            images = p.get("images") or []
            img_url = ""
            if images and isinstance(images, list):
                # thumbnail 또는 product 포맷 우선
                picked = next(
                    (im for im in images if isinstance(im, dict) and im.get("format") in ("product", "thumbnail")),
                    images[0],
                )
                raw_img = picked.get("url", "") if isinstance(picked, dict) else ""
                if raw_img:
                    img_url = (
                        raw_img
                        if raw_img.startswith("http")
                        else f"https://www.costco.co.kr{raw_img}"
                    )

            raw_url = str(p.get("url") or "")
            prod_url = (
                raw_url
                if raw_url.startswith("http")
                else (f"https://www.costco.co.kr{raw_url}" if raw_url else "")
            )

            category, storage_type = _map_costco_url_to_category(raw_url, name)
            avg_weight = p.get("averageWeight")
            weight_val = float(avg_weight) if avg_weight not in (None, "", 0, 0.0) else None
            is_tire = bool(p.get("tire"))

            desc_parts = []
            if discount > 0 and end_date_str:
                desc_parts.append(f"코스트코 공식 할인 -{discount:,}원 (~{end_date_str})")
            elif discount > 0:
                desc_parts.append(f"코스트코 공식 할인 -{discount:,}원")
            if p.get("shippingIncluded"):
                desc_parts.append("배송비포함 온라인가")

            collected[f"COSTCO-{code}"] = {
                "costco_code": f"COSTCO-{code}",
                "name": name,
                "brand": infer_brand(name),
                "category": category,
                "subcategory": "코스트코실시간",
                "storage_type": storage_type,
                "source_type": "costco_online_live",
                "costco_price": price_val,
                "costco_regular_price": max(regular_price, price_val),
                "costco_discount": discount,
                "is_on_sale": discount > 0,
                "costco_url": prod_url,
                "image_url": img_url,
                "weight_kg": weight_val,
                "is_tire": is_tire,
                "description": " · ".join(desc_parts) or "코스트코 코리아 실시간 수집 상품",
            }

    # 할인율 높은 상품을 앞쪽에 배치해 고마진 후보를 최우선 탐색
    sorted_items = sorted(
        collected.values(),
        key=lambda x: (
            (x["costco_discount"] / x["costco_regular_price"]) if x.get("costco_regular_price") else 0.0,
            x.get("costco_discount", 0),
        ),
        reverse=True,
    )

    return {
        "ok": len(sorted_items) > 0,
        "status": "success" if sorted_items else "empty",
        "total_special_available": total_special_available,
        "message": (
            f"코스트코 코리아 실시간 수집 완료 ({len(sorted_items)}개 상품"
            + (f", 전체 스페셜할인 {total_special_available:,}개 중" if total_special_available else "")
            + ")"
        ),
        "items": sorted_items,
    }


def _parse_price_str(raw: str) -> int:
    digits = re.sub(r"[^\d]", "", raw or "")
    return int(digits) if digits else 0


def parse_bulk_costco_text(raw_text: str) -> list[dict[str, Any]]:
    """사용자가 붙여넣은 CSV 또는 자유형식 할인 리스트 텍스트를 코스트코 상품 목록으로 파싱.

    지원 예시:
    - 센트룸 멀티구미 160정, 27900
    - 세타필 모이스처라이징 크림 550g x 2 | 23,990원 | 뷰티/화장품
    - 브리타 막스트라 프로 필터 6개입 34,900원
    - 상품명\t가격\t카테고리 (엑셀/구글시트 복사 붙여넣기)
    """
    items: list[dict[str, Any]] = []
    lines = [ln.strip() for ln in (raw_text or "").splitlines() if ln.strip()]
    if not lines:
        return items

    for idx, line in enumerate(lines):
        # 헤더 줄 스킵
        if idx == 0 and any(h in line for h in ("상품명", "품목명", "product", "name")) and any(
            p in line for p in ("가격", "금액", "시세", "price")
        ):
            continue

        name = ""
        price = 0
        category = ""
        brand = ""

        # 천단위 콤마(예: 27,900 / 1,199,000)를 구분자 콤마와 오인하지 않도록 먼저 제거
        normalized_line = line
        while True:
            replaced = re.sub(r"(\d),(\d{3})(?!\d)", r"\1\2", normalized_line)
            if replaced == normalized_line:
                break
            normalized_line = replaced

        # 구분자(|, \t, ,) 우선 처리
        if "|" in normalized_line:
            parts = [p.strip() for p in normalized_line.split("|")]
            name = parts[0]
            price = _parse_price_str(parts[1]) if len(parts) > 1 else 0
            category = parts[2] if len(parts) > 2 else ""
        elif "\t" in normalized_line:
            parts = [p.strip() for p in normalized_line.split("\t")]
            name = parts[0]
            price = _parse_price_str(parts[1]) if len(parts) > 1 else 0
            category = parts[2] if len(parts) > 2 else ""
        elif "," in normalized_line:
            row = next(csv.reader(io.StringIO(normalized_line)))
            if len(row) >= 2:
                possible_price = _parse_price_str(row[1])
                if possible_price >= 500:
                    name = row[0].strip()
                    price = possible_price
                    category = row[2].strip() if len(row) > 2 else ""

        # 구분자 파싱 실패 시 자유형식(문장 끝 가격: "상품명 29,900원" 또는 "상품명 29900")
        if not name or price <= 0:
            m = re.match(r"^(.+?)\s+([0-9]{3,})\s*(?:원|₩)?$", normalized_line)
            if m:
                name = m.group(1).strip(" -·•")
                price = _parse_price_str(m.group(2))

        if not name or price < 500:
            continue

        category = category or infer_category(name)
        brand = infer_brand(name)
        code_hash = hashlib.md5(name.encode("utf-8")).hexdigest()[:8].upper()
        items.append(
            {
                "costco_code": f"USER-{code_hash}",
                "name": name,
                "brand": brand,
                "category": category,
                "subcategory": "사용자등록",
                "storage_type": "ambient",
                "source_type": "user_import",
                "costco_price": price,
                "costco_regular_price": price,
                "costco_discount": 0,
                "is_on_sale": False,
                "description": "사용자 일괄 등록 상품",
            }
        )

    return items
