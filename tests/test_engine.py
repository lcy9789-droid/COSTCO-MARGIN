"""코스트코 마진 헌터 - 필터링, 네이버 매칭, 마진 계산 및 HTTP API 통합 테스트."""

from __future__ import annotations

import os
import sys
import tempfile
import threading
import unittest
from pathlib import Path

import requests

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from app import create_server  # noqa: E402
from backend.compliance import evaluate_legal_compliance  # noqa: E402
from backend.costco_sources import SAMPLE_COSTCO_CATALOG, parse_bulk_costco_text  # noqa: E402
from backend.daangn_client import match_daangn_market_prices, parse_daangn_search_html  # noqa: E402
from backend.demand import (  # noqa: E402
    compute_daangn_demand_score,
    compute_liquidity_metrics,
    compute_naver_demand_score,
)
from backend.filters import evaluate_product_eligibility  # noqa: E402
from backend.margin import calculate_margin, generate_karrot_post  # noqa: E402
from backend.matcher import match_best_naver_prices  # noqa: E402
from backend.naver_client import parse_naver_search_html  # noqa: E402
from backend.offline_price_client import enrich_item_with_offline_price, parse_weeklycoco_html  # noqa: E402


class TestFilterEngine(unittest.TestCase):
    def test_perishable_products_are_excluded(self) -> None:
        perishables = [
            ("미국산 프라임 소고기 척아이롤 스테이크 2kg", "정육/축산", "chilled"),
            ("노르웨이 생연어 필렛 1.5kg", "수산/해산물", "chilled"),
            ("코스트코 패밀리 모둠 초밥 36입", "델리", "ambient"),
            ("국내산 설향 생딸기 1kg", "청과/과일", "fresh"),
            ("커클랜드 수플레 치즈케이크 1.3kg", "베이커리", "ambient"),
            ("비비고 왕교자 만두 (냉동) 1.4kg", "식품", "frozen"),
            ("국내산 삼겹살 구이용 1.8kg", "식품", "ambient"),
            ("손질 고등어 자반 1.2kg", "식품", "ambient"),
        ]
        for name, cat, storage in perishables:
            dec = evaluate_product_eligibility(name=name, category=cat, storage_type=storage)
            self.assertFalse(dec.allowed, f"신선식품이 통과함: {name}")
            self.assertEqual(dec.category_code, "PERISHABLE", f"분류 오류: {name} -> {dec}")

    def test_non_food_false_positives_are_allowed(self) -> None:
        safe_items = [
            ("세타필 모이스처라이징 크림 550g x 2개", "뷰티/화장품"),
            ("리쥬란 힐러 턴오버 연어 PDRN 앰플 30ml x 2개", "뷰티/화장품"),
            ("나우푸드 밀크씨슬 실리마린 300mg 200캡슐", "건강기능식품"),
            ("애플 에어팟 프로 2세대 USB-C", "소형가전"),
            ("초즌푸드 100% 퓨어 아보카도 오일 1L", "상온식품/커피"),
            ("커클랜드 알티지 오메가3 180캡슐", "건강기능식품"),
            ("마누카헬스 MGO 400+ 마누카꿀 500g", "상온식품/커피"),
        ]
        for name, cat in safe_items:
            dec = evaluate_product_eligibility(name=name, category=cat)
            self.assertTrue(dec.allowed, f"정상 상품이 오탐 차단됨: {name} ({dec.reason})")

    def test_bulky_and_heavy_products_are_excluded(self) -> None:
        bulky_items = [
            ("삼성 65인치 QLED 4K 스마트 TV", "대형가전", None, None),
            ("코스트코 천연가죽 1인 전동 리클라이너 소파", "가구", None, None),
            ("커클랜드 시그니처 바스 티슈 두루마리 화장지 30롤", "주방/생활", None, None),
            ("고릴라 랙 5단 중량 철제 선반 (122x46x183cm)", "가구", None, None),
            ("임금님표 이천쌀 특등급 백미 20kg", "상온식품/커피", None, None),
            ("커클랜드 시그니처 생수 2L x 12병", "상온식품/커피", None, None),
            ("대용량 세탁세제 3.5L x 2개", "주방/생활", None, None),
        ]
        for name, cat, wt, dim in bulky_items:
            dec = evaluate_product_eligibility(
                name=name, category=cat, weight_kg=wt, dimension_sum_cm=dim
            )
            self.assertFalse(dec.allowed, f"부피초과 상품이 통과함: {name}")
            self.assertEqual(dec.category_code, "BULKY", f"분류 오류: {name} -> {dec}")

    def test_direct_vs_parcel_weight_threshold(self) -> None:
        # 6.5kg 상품: 직거래(8kg 한도) 통과, 택배(5kg 한도) 제외
        dec_direct = evaluate_product_eligibility(
            name="프리미엄 커피머신 세트 6.5kg",
            category="소형가전",
            settings={"size_filter_mode": "direct"},
        )
        dec_parcel = evaluate_product_eligibility(
            name="프리미엄 커피머신 세트 6.5kg",
            category="소형가전",
            settings={"size_filter_mode": "parcel"},
        )
        self.assertTrue(dec_direct.allowed)
        self.assertFalse(dec_parcel.allowed)
        self.assertEqual(dec_parcel.category_code, "BULKY")

    def test_sample_catalog_filter_counts(self) -> None:
        allowed = 0
        perishable = 0
        bulky = 0
        for item in SAMPLE_COSTCO_CATALOG:
            dec = evaluate_product_eligibility(
                name=item["name"],
                category=item["category"],
                subcategory=item.get("subcategory", ""),
                storage_type=item.get("storage_type", "ambient"),
                weight_kg=item.get("weight_kg"),
                dimension_sum_cm=item.get("dimension_sum_cm"),
            )
            if dec.allowed:
                allowed += 1
            elif dec.category_code == "PERISHABLE":
                perishable += 1
            elif dec.category_code == "BULKY":
                bulky += 1
        self.assertEqual(perishable, 6)
        self.assertEqual(bulky, 6)
        self.assertEqual(allowed, len(SAMPLE_COSTCO_CATALOG) - 12)


class TestMatcherAndMargin(unittest.TestCase):
    def test_matcher_rejects_mismatched_quantity_and_used_items(self) -> None:
        candidates = [
            {
                "title": "<b>커클랜드</b> 알티지 오메가3 60캡슐 소분",
                "lprice": "14900",
                "mallName": "소분몰",
                "brand": "커클랜드",
                "productType": "2",
            },
            {
                "title": "[중고] <b>커클랜드</b> 알티지 오메가3 180캡슐",
                "lprice": "19000",
                "mallName": "중고몰",
                "brand": "커클랜드",
                "productType": "2",
            },
            {
                "title": "<b>커클랜드</b> 시그니처 알티지 오메가3 180캡슐",
                "lprice": "38900",
                "mallName": "정품최저가몰",
                "brand": "커클랜드",
                "productType": "1",
            },
            {
                "title": "<b>커클랜드</b> 시그니처 알티지 오메가3 180캡슐 3병 묶음",
                "lprice": "114000",
                "mallName": "대량몰",
                "brand": "커클랜드",
                "productType": "2",
            },
        ]
        res = match_best_naver_prices(
            costco_name="커클랜드 시그니처 알티지 오메가3 180캡슐",
            costco_brand="커클랜드",
            costco_price=24990,
            candidates=candidates,
        )
        self.assertTrue(res["matched"])
        self.assertEqual(res["naver_lowest_price"], 38900)
        self.assertEqual(res["matched_mall"], "정품최저가몰")
        self.assertGreaterEqual(res["match_confidence"], 75.0)

    def test_margin_calculation_direct_and_parcel(self) -> None:
        m_direct = calculate_margin(
            costco_online_price=79900,
            naver_lowest_price=118000,
            match_confidence=92.0,
            settings={"resale_price_ratio": 0.90, "shipping_cost": 0, "platform_fee_rate": 0.0},
        )
        # 118,000 * 0.9 = 106,200 -> 500원 단위 반올림 -> 106,000
        self.assertEqual(m_direct["expected_sale_price"], 106000)
        self.assertEqual(m_direct["net_profit"], 26100)
        self.assertEqual(m_direct["grade"], "S")

        # 오프라인 매장가가 더 쌀 때 우선 적용 확인
        m_offline = calculate_margin(
            costco_online_price=79900,
            costco_offline_price=74900,
            naver_lowest_price=118000,
            match_confidence=92.0,
            settings={"resale_price_ratio": 0.90, "shipping_cost": 0, "platform_fee_rate": 0.0},
        )
        self.assertEqual(m_offline["net_profit"], 31100)

        # 택배 모드 비용 반영 확인
        m_parcel = calculate_margin(
            costco_online_price=79900,
            naver_lowest_price=118000,
            match_confidence=92.0,
            settings={"resale_price_ratio": 0.90, "shipping_cost": 3500, "platform_fee_rate": 0.035},
        )
        self.assertLess(m_parcel["net_profit"], m_direct["net_profit"])

    def test_karrot_post_generation(self) -> None:
        post = generate_karrot_post(
            product_name="브리타 막스트라 프로 필터 6개입",
            expected_sale_price=44800,
            naver_lowest_price=49800,
            location="강남역 직거래",
        )
        self.assertIn("브리타 막스트라 프로 필터 6개입", post["title"])
        self.assertIn("44,800원", post["body"])
        self.assertIn("5,000원 저렴", post["body"])
        self.assertIn("강남역 직거래", post["body"])

    def test_costco_url_and_tire_filtering(self) -> None:
        dec_range = evaluate_product_eligibility(
            name="틸만 인덕션 4구",
            costco_url="https://www.costco.co.kr/Appliances/Kitchen-Miscellaneous/Electric-RangesGas-Stoves/p/641407",
        )
        self.assertFalse(dec_range.allowed)
        self.assertEqual(dec_range.category_code, "BULKY")

        dec_tire = evaluate_product_eligibility(name="미쉐린 올시즌 235/55R19", is_tire=True)
        self.assertFalse(dec_tire.allowed)
        self.assertEqual(dec_tire.category_code, "BULKY")

        dec_fresh = evaluate_product_eligibility(
            name="신선 모둠팩",
            costco_url="https://www.costco.co.kr/Grocery/Seafood/p/12345",
        )
        self.assertFalse(dec_fresh.allowed)
        self.assertEqual(dec_fresh.category_code, "PERISHABLE")

    def test_naver_web_html_parser(self) -> None:
        fake_html = '''
        <script>
        var data = [
            {"nvMid": 111, "productName": "<mark>오쏘몰 이뮨</mark> 30일분", "mallName": "동아제약",
             "salePrice": 129000, "discountedSalePrice": 74900, "isOverseaProduct": false,
             "productUrl": {"pcUrl": "https://smartstore.naver.com/main/products/111"},
             "images": [{"imageUrl": "https://img.example.com/111.jpg"}],
             "shoppingExtraInfo": {"deliveryPrice": 74900}},
            {"nvMid": 222, "productName": "[독일직구] <mark>오쏘몰 이뮨</mark> 30일분", "mallName": "해외몰",
             "salePrice": 70000, "discountedSalePrice": 68000, "isOverseaProduct": true,
             "productUrl": {"pcUrl": "https://example.com/222"},
             "shoppingExtraInfo": {"deliveryPrice": 78000}}
        ];
        </script>
        '''
        domestic_only = parse_naver_search_html(fake_html, exclude_oversea=True)
        self.assertEqual(len(domestic_only), 1)
        self.assertEqual(domestic_only[0]["lprice"], "74900")
        self.assertEqual(domestic_only[0]["mallName"], "동아제약")
        self.assertEqual(domestic_only[0]["image"], "https://img.example.com/111.jpg")

        all_items = parse_naver_search_html(fake_html, exclude_oversea=False)
        self.assertEqual(len(all_items), 2)

    def test_legal_compliance_warnings(self) -> None:
        self.assertEqual(evaluate_legal_compliance("타이레놀 500mg 일반의약품").level, "PROHIBITED")
        self.assertEqual(evaluate_legal_compliance("커클랜드 나파밸리 레드와인 750ml").level, "PROHIBITED")
        self.assertEqual(evaluate_legal_compliance("오므론 자동 혈압계").level, "PROHIBITED")
        # 주류 오탐 방지
        self.assertNotEqual(evaluate_legal_compliance("리델 레드와인 잔 4개입", "주방/생활").level, "PROHIBITED")
        self.assertNotEqual(evaluate_legal_compliance("스카치브라이트 옥수수 그물망사수세미 10개", "주방/생활").level, "PROHIBITED")
        self.assertNotEqual(evaluate_legal_compliance("하이네켄 논알콜 0.0% 맥주", "상온식품/커피").level, "PROHIBITED")
        # 건강기능식품 리셀 주의
        hff = evaluate_legal_compliance("오쏘몰 이뮨 멀티비타민 30일분", "건강기능식품")
        self.assertEqual(hff.level, "CAUTION")
        self.assertIn("건강기능식품", hff.law)
        # 일반 공산품은 경고 없음
        self.assertEqual(evaluate_legal_compliance("스탠리 퀜처 텀블러 887ml", "주방/생활").level, "NONE")

    def test_daangn_parser_and_real_margin_basis(self) -> None:
        fake_daangn = '''
        <script>
        window.__remixContext = {"state":{"loaderData":{"routes/_buy-sell-shell":{"buySellArticles":[
            {"id":"1","title":"오쏘몰 이뮨 멀티비타민 30개입 미개봉 새상품","price":"76000","status":"Ongoing","region":{"name":"방배2동"},"content":"미개봉 새상품입니다","createdAt":"2026-12-10T00:00:00Z","href":"/kr/buy-sell/1/"},
            {"id":"2","title":"오쏘몰 이뮨 멀티비타민 7개입 미개봉","price":"25000","status":"Ongoing","region":{"name":"반포동"},"content":"7개입","createdAt":"2026-12-11T00:00:00Z","href":"/kr/buy-sell/2/"},
            {"id":"3","title":"오쏘몰 이뮨 멀티비타민 30개입 개봉 3병먹음","price":"40000","status":"Ongoing","region":{"name":"역삼동"},"content":"개봉해서 몇번 먹었습니다","createdAt":"2026-12-12T00:00:00Z","href":"/kr/buy-sell/3/"},
            {"id":"4","title":"오쏘몰 이뮨 멀티비타민 30개입 코스트코 구매","price":"55000","status":"Ongoing","region":{"name":"서초동"},"content":"상태 좋아요","createdAt":"2026-12-12T00:00:00Z","href":"/kr/buy-sell/4/"},
            {"id":"5","title":"오쏘몰 이뮨 멀티비타민 30개입 중고","price":"48000","status":"Ongoing","region":{"name":"대치동"},"content":"1회 시착 수준 중고","createdAt":"2026-12-12T00:00:00Z","href":"/kr/buy-sell/5/"}
        ]}}}};
        </script>
        '''
        arts = parse_daangn_search_html(fake_daangn)
        self.assertEqual(len(arts), 5)

        matched = match_daangn_market_prices(
            costco_name="오쏘몰 이뮨 멀티비타민 미네랄 30개입",
            costco_brand="오쏘몰",
            costco_price=79900,
            articles=arts,
        )
        self.assertTrue(matched["found"])
        # 미개봉 새상품(id=1)만 채택되고, 개봉(id=3), 미표기/중고의심(id=4), 중고(id=5)는 전부 제외!
        self.assertEqual(matched["daangn_listing_count"], 1)
        self.assertEqual(matched["daangn_excluded_used_count"], 3)
        self.assertEqual(matched["daangn_total_listings"], 5)
        self.assertGreaterEqual(matched["daangn_recent_14d_count"], 0)
        self.assertEqual(matched["daangn_median_price"], 76000)

        # 당근 실매물이 네이버보다 싸게 풀린 함정 상품 검증 (예: 한미양행 콘드로이친 사례)
        m_real = calculate_margin(
            costco_online_price=24990,
            naver_lowest_price=33760,
            daangn_median_price=23000,
            daangn_min_price=23000,
            daangn_listing_count=2,
            settings={"pricing_basis": "daangn_real", "resale_price_ratio": 0.90, "shipping_cost": 0, "platform_fee_rate": 0.0},
        )
        self.assertEqual(m_real["sale_price_source"], "daangn_real")
        self.assertEqual(m_real["expected_sale_price"], 23000)
        self.assertLess(m_real["net_profit"], 0)

        # 당근 최저가 <= 매장가 < 당근 중간가 함정 차단 (예: 호텔그랜드 싱글 매장 94,990 vs 당근최저 80,000 / 중간 129,000)
        m_trap = calculate_margin(
            costco_online_price=99990,
            costco_offline_price=94990,
            naver_lowest_price=112140,
            daangn_min_price=80000,
            daangn_median_price=129000,
            daangn_listing_count=10,
            settings={"pricing_basis": "daangn_real", "shipping_cost": 0, "platform_fee_rate": 0.0},
        )
        self.assertEqual(m_trap["expected_sale_price"], 80000)
        self.assertLess(m_trap["net_profit"], 0)

        # 반올림 엣지케이스: 당근최저 == 매장가(25,990원)일 때 26,000원으로 올려 플러스 마진 오탐 금지
        m_eq = calculate_margin(
            costco_online_price=25990,
            costco_offline_price=25990,
            naver_lowest_price=33000,
            daangn_min_price=25990,
            daangn_median_price=32000,
            daangn_listing_count=3,
            settings={"pricing_basis": "daangn_real", "shipping_cost": 0, "platform_fee_rate": 0.0},
        )
        self.assertLessEqual(m_eq["net_profit"], 0)

        # 매물 1~3건은 당근 최저가 기준, 4건 이상은 하위 25%(Q25) 기준 적용 검증
        m_few = calculate_margin(
            costco_online_price=20000,
            costco_offline_price=20000,
            naver_lowest_price=35000,
            daangn_min_price=26000,
            daangn_median_price=34000,
            daangn_listing_count=2,
            settings={"pricing_basis": "daangn_real", "shipping_cost": 0, "platform_fee_rate": 0.0},
        )
        self.assertEqual(m_few["expected_sale_price"], 26000)

        m_many = calculate_margin(
            costco_online_price=20000,
            costco_offline_price=20000,
            naver_lowest_price=35000,
            daangn_min_price=26000,
            daangn_median_price=34000,
            daangn_listing_count=6,
            settings={"pricing_basis": "daangn_real", "shipping_cost": 0, "platform_fee_rate": 0.0},
        )
        self.assertEqual(m_many["expected_sale_price"], 28000)

        # 당근 오매칭 엄격 차단 (침구 사이즈, 의류 품목, 박스 묶음, 낱개 판매, 타 브랜드)
        bad_size = match_daangn_market_prices(
            "호텔그랜드 화이트 다운 이불- 싱글",
            "호텔그랜드",
            94990,
            [{"id": "q1", "title": "호텔그랜드 화이트 다운 이불 퀸 새상품", "price": 150000, "content": "미개봉"}],
        )
        self.assertFalse(bad_size["found"])

        bad_type = match_daangn_market_prices(
            "코데즈컴바인 여성 와이드 팬츠",
            "코데즈컴바인",
            17990,
            [{"id": "t1", "title": "코데즈컴바인 여성 코듀로이 후드 집업 새상품", "price": 23000, "content": "미개봉"}],
        )
        self.assertFalse(bad_type["found"])

        bad_bundle = match_daangn_market_prices(
            "그레인온 카무트 브랜드밀 효소 3g x 60포",
            "그레인온",
            21590,
            [{"id": "b1", "title": "그레인온 카무트 브랜드밀 효소 6박스 미개봉 새상품", "price": 53800, "content": "미개봉"}],
        )
        self.assertFalse(bad_bundle["found"])

        bad_single = match_daangn_market_prices(
            "헤라 선메이트 프로텍터 50ml x 2",
            "헤라",
            31990,
            [{"id": "s1", "title": "헤라 선메이트 프로텍터 50ml 1개 단품 미개봉 새상품", "price": 24000, "content": "미개봉"}],
        )
        self.assertFalse(bad_single["found"])

        bad_brand = match_daangn_market_prices(
            "에델코첸 통5중 웍팬 28CM",
            "에델코첸",
            23990,
            [{"id": "br1", "title": "쿠치나레 써렉스 통5중 웍팬 28cm 새상품", "price": 30000, "content": "미개봉"}],
        )
        self.assertFalse(bad_brand["found"])

        # 미개봉 매물 0건이면 당근 거래점수 상한 35점 제한
        self.assertLessEqual(compute_daangn_demand_score(total_listings=40, recent_14d_count=30, new_listing_count=0), 35)

        m_naver = calculate_margin(
            costco_online_price=24990,
            naver_lowest_price=33760,
            daangn_median_price=23000,
            daangn_min_price=23000,
            daangn_listing_count=2,
            settings={"pricing_basis": "naver_ratio", "resale_price_ratio": 0.90, "shipping_cost": 0, "platform_fee_rate": 0.0},
        )
        self.assertEqual(m_naver["sale_price_source"], "naver_ratio")
        self.assertGreater(m_naver["net_profit"], 5000)

    def test_weeklycoco_offline_price_parser_and_enrich(self) -> None:
        fake_rsc = (
            'self.__next_f.push([1,"[{\\"id\\":\\"abc-1\\",\\"name\\":\\"그레인온 카무트 효소\\",'
            '\\"product_code\\":\\"670174\\",\\"last_price\\":21590,\\"original_price\\":26990,'
            '\\"discount_price\\":5400,\\"source_type\\":\\"store\\",\\"is_online_only\\":false,'
            '\\"image_url\\":\\"https://weeklycoco.kr/storage/v1/object/public/price-tags/tag1.webp\\",'
            '\\"updated_at\\":\\"2026-12-15T01:00:00Z\\"},'
            '{\\"id\\":\\"abc-2\\",\\"name\\":\\"온라인전용상품\\",\\"product_code\\":\\"999999\\",'
            '\\"last_price\\":19900,\\"source_type\\":\\"online\\",\\"is_online_only\\":true}]"])'
        )
        smap = parse_weeklycoco_html(fake_rsc)
        self.assertIn("670174", smap)
        self.assertNotIn("999999", smap)
        self.assertEqual(smap["670174"]["store_price"], 21590)
        self.assertTrue(smap["670174"]["is_verified_store"])

        # 온라인가(23,590원)보다 저렴한 실제 매장가(21,590원) 정상 결합
        enriched = enrich_item_with_offline_price(
            {"costco_code": "COSTCO-670174", "name": "그레인온 카무트", "costco_price": 23590},
            smap,
        )
        self.assertEqual(enriched["costco_offline_price"], 21590)
        self.assertEqual(enriched["offline_price_source"], "weeklycoco_store")

        # 오래된 비싼 과거가(21,590원 > 현재 온라인 추가할인가 19,000원)는 안전하게 무시
        skipped = enrich_item_with_offline_price(
            {"costco_code": "COSTCO-670174", "name": "그레인온 카무트", "costco_price": 19000},
            smap,
        )
        self.assertIsNone(skipped.get("costco_offline_price"))

    def test_demand_volume_and_liquidity_scoring(self) -> None:
        # 1) 네이버 HTML에서 구매·리뷰·찜 수 추출 및 집계 검증
        fake_naver = (
            '{"nvMid":"12345","productName":"오쏘몰 이뮨 멀티비타민 30개입",'
            '"discountedSalePrice":74900,"salePrice":80000,"mallName":"공식몰",'
            '"purchaseCount":37145,"totalReviewCount":102091,"averageReviewScore":4.9,'
            '"isOverseaProduct":false,"shoppingExtraInfo":{"deliveryPrice":74900,"keepCount":8377},'
            '"productUrl":{"pcUrl":"https://smartstore.naver.com/test/1"}}'
        )
        parsed = parse_naver_search_html(fake_naver)
        self.assertEqual(len(parsed), 1)
        self.assertEqual(parsed[0]["purchaseCount"], 37145)
        self.assertEqual(parsed[0]["reviewCount"], 102091)
        self.assertEqual(parsed[0]["keepCount"], 8377)

        matched = match_best_naver_prices(
            costco_name="오쏘몰 이뮨 멀티비타민 30개입",
            costco_brand="오쏘몰",
            costco_price=72900,
            candidates=parsed,
        )
        self.assertTrue(matched["matched"])
        self.assertEqual(matched["naver_purchase_count"], 37145)
        self.assertEqual(matched["naver_review_count"], 102091)
        self.assertEqual(matched["naver_keep_count"], 8377)

        # 2) 점수 산출 단조성 및 라벨 검증
        hot = compute_liquidity_metrics(
            naver_purchase_count=15000,
            naver_review_count=40000,
            naver_keep_count=5000,
            naver_seller_count=5,
            daangn_total_listings=24,
            daangn_recent_14d_count=14,
            daangn_new_listing_count=4,
        )
        self.assertGreaterEqual(hot["naver_demand_score"], 85)
        self.assertGreaterEqual(hot["daangn_demand_score"], 90)
        self.assertGreaterEqual(hot["liquidity_score"], 85)
        self.assertIn("초고속", hot["liquidity_label"])

        slow = compute_liquidity_metrics(
            naver_purchase_count=0,
            naver_review_count=3,
            naver_keep_count=1,
            naver_seller_count=1,
            daangn_total_listings=0,
            daangn_recent_14d_count=0,
            daangn_new_listing_count=0,
        )
        self.assertLess(slow["liquidity_score"], hot["liquidity_score"])
        self.assertEqual(compute_naver_demand_score(0, 0, 0, 0), 0)
        self.assertEqual(compute_daangn_demand_score(0, 0, 0), 0)

        # 3) 당근 무관 매물 노이즈 제외 검증
        noisy_articles = [
            {"id": "1", "title": "스탠리 퀜처 텀블러 887ml 미개봉 새상품", "price": 39000, "content": "새상품", "created_at": "2099-01-01", "boosted_at": "2099-01-01"},
            {"id": "2", "title": "스탠리 퀜처 텀블러 887ml 중고", "price": 25000, "content": "사용감 있음", "created_at": "2099-01-01", "boosted_at": "2099-01-01"},
            {"id": "3", "title": "전혀 무관한 자전거 헬멧 팝니다", "price": 30000, "content": "직거래", "created_at": "2099-01-01", "boosted_at": "2099-01-01"},
        ]
        d_res = match_daangn_market_prices("스탠리 퀜처 텀블러 887ml", "스탠리", 34900, noisy_articles)
        self.assertEqual(d_res["daangn_total_listings"], 2)
        self.assertEqual(d_res["daangn_recent_14d_count"], 2)
        self.assertEqual(d_res["daangn_listing_count"], 1)

    def test_bulk_text_parser(self) -> None:
        sample_txt = """
        상품명, 가격, 카테고리
        브리타 필터 6개입, 34,900원, 주방/생활
        세타필 크림 550g x 2 | 23,990원 | 뷰티/화장품
        스타벅스 캡슐 60개입\t27900
        센트룸 멀티구미 160정 27,900원
        삼성 65인치 QLED TV 1,199,000원
        """
        items = parse_bulk_costco_text(sample_txt)
        self.assertEqual(len(items), 5)
        self.assertEqual(items[0]["costco_price"], 34900)
        self.assertEqual(items[0]["category"], "주방/생활")
        self.assertEqual(items[1]["costco_price"], 23990)
        self.assertEqual(items[2]["costco_price"], 27900)
        self.assertEqual(items[3]["costco_price"], 27900)
        self.assertEqual(items[4]["costco_price"], 1199000)


class TestHttpServerIntegration(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        os.environ["COSTCO_APP_QUIET"] = "1"
        os.environ["COSTCO_APP_DISABLE_SCHEDULER"] = "1"
        os.environ["COSTCO_APP_OFFLINE_TEST"] = "1"
        cls.tmpdir = tempfile.TemporaryDirectory()
        db_file = Path(cls.tmpdir.name) / "test.db"
        cls.server, cls.ctx = create_server(
            host="127.0.0.1", port=0, db_path=db_file, start_scheduler=False
        )
        cls.port = cls.server.server_address[1]
        cls.base_url = f"http://127.0.0.1:{cls.port}"
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.shutdown()
        cls.server.server_close()
        cls.tmpdir.cleanup()

    def test_static_pwa_assets(self) -> None:
        for path, expected_sub in [
            ("/", "코스트코 마진 헌터"),
            ("/manifest.json", "standalone"),
            ("/sw.js", "CACHE_NAME"),
            ("/css/styles.css", "--primary"),
            ("/js/app.js", "loadDeals"),
            ("/icons/icon-192.svg", "<svg"),
        ]:
            r = requests.get(f"{self.base_url}{path}", timeout=5)
            self.assertEqual(r.status_code, 200, f"Asset failed: {path}")
            self.assertIn(expected_sub, r.text)

    def test_full_api_workflow(self) -> None:
        # 1) Summary & Seeded products & Sync Status
        r_sum = requests.get(f"{self.base_url}/api/summary", timeout=5)
        self.assertEqual(r_sum.status_code, 200)
        stats = r_sum.json()["stats"]
        self.assertGreaterEqual(stats["allowed_count"], 20)
        self.assertEqual(stats["excluded_perishable"], 6)
        self.assertEqual(stats["excluded_bulky"], 6)

        r_st = requests.get(f"{self.base_url}/api/sync/status", timeout=5)
        self.assertEqual(r_st.status_code, 200)
        self.assertTrue(r_st.json()["status"]["auto_update_enabled"])

        # 2) Allowed products list sorted by profit & positive-only & exclude_hff filter
        r_list = requests.get(f"{self.base_url}/api/products?filter_status=allowed&min_profit=1&sort=profit_desc", timeout=5)
        items = r_list.json()["items"]
        self.assertGreaterEqual(len(items), 15)
        self.assertTrue(all(it["net_profit"] > 0 for it in items))
        self.assertGreaterEqual(items[0]["net_profit"], items[-1]["net_profit"])
        first_id = items[0]["id"]

        r_no_hff = requests.get(
            f"{self.base_url}/api/products?filter_status=allowed&exclude_hff=1", timeout=5
        )
        no_hff_items = r_no_hff.json()["items"]
        self.assertTrue(all(it["category"] != "건강기능식품" for it in no_hff_items))
        self.assertTrue(all("건강기능식품" not in (it.get("legal_warning_law") or "") for it in no_hff_items))
        self.assertLess(len(no_hff_items), len(items) + 5)

        r_liq = requests.get(
            f"{self.base_url}/api/products?filter_status=allowed&sort=liquidity_desc", timeout=5
        )
        self.assertEqual(r_liq.status_code, 200)
        liq_items = r_liq.json()["items"]
        self.assertGreater(len(liq_items), 0)
        self.assertIn("liquidity_score", liq_items[0])
        self.assertIn("naver_demand_score", liq_items[0])
        self.assertIn("daangn_demand_score", liq_items[0])
        self.assertGreaterEqual(liq_items[0]["liquidity_score"], liq_items[-1]["liquidity_score"])

        # 2-b) 실제 매장가 전용 필터, 저거래 숨김 필터, 당근거래×마진율 복합 정렬 검증
        self.assertGreaterEqual(len(items), 4)
        p_high_both = items[1]["id"]
        p_low_margin = items[2]["id"]
        p_zero_daangn = items[3]["id"]
        # p_high_both: 실제 매장가 + 당근 실매물 있음, 당근 90점, 마진율 25%, 종합 75점
        self.ctx.db.update_product_fields(
            p_high_both,
            {
                "costco_offline_price": 25000,
                "offline_price_source": "weeklycoco_store",
                "daangn_listing_count": 3,
                "daangn_min_price": 31500,
                "daangn_median_price": 33000,
                "daangn_demand_score": 90,
                "liquidity_score": 75,
                "net_margin_rate": 25.0,
                "net_profit": 6500,
            },
        )
        # p_low_margin: 실제 매장가 있음, 당근 100점이지만 마진율 1%, 종합 80점
        self.ctx.db.update_product_fields(
            p_low_margin,
            {
                "costco_offline_price": 30000,
                "offline_price_source": "weeklycoco_store",
                "daangn_demand_score": 100,
                "liquidity_score": 80,
                "net_margin_rate": 1.0,
                "net_profit": 300,
            },
        )
        # p_zero_daangn: 실제 매장가 있음, 당근 0점, 마진율 30%, 종합 25점 (저거래)
        self.ctx.db.update_product_fields(
            p_zero_daangn,
            {
                "costco_offline_price": 20000,
                "offline_price_source": "weeklycoco_store",
                "daangn_demand_score": 0,
                "liquidity_score": 25,
                "net_margin_rate": 30.0,
                "net_profit": 6000,
            },
        )
        # 실제 매장가만 조회 시 오프라인가 확인된 상품만 반환
        r_store = requests.get(
            f"{self.base_url}/api/products?filter_status=allowed&only_verified_store=1&sort=daangn_margin_desc",
            timeout=5,
        )
        store_items = r_store.json()["items"]
        self.assertTrue(all((it.get("costco_offline_price") or 0) > 0 for it in store_items))
        store_ids = [it["id"] for it in store_items]
        # 당근거래×마진율순: (당근90+마진25%) > (당근100+마진1%) > (당근0+마진30%)
        self.assertLess(store_ids.index(p_high_both), store_ids.index(p_low_margin))
        self.assertLess(store_ids.index(p_low_margin), store_ids.index(p_zero_daangn))

        # 저거래 숨김 필터 (min_liquidity=50) 시 25점 상품 제외
        r_minliq = requests.get(
            f"{self.base_url}/api/products?filter_status=allowed&only_verified_store=1&min_liquidity=50",
            timeout=5,
        )
        minliq_ids = [it["id"] for it in r_minliq.json()["items"]]
        self.assertIn(p_high_both, minliq_ids)
        self.assertIn(p_low_margin, minliq_ids)
        self.assertNotIn(p_zero_daangn, minliq_ids)

        # 당근 실거래 확인 전용 필터 (only_daangn_verified=1)
        r_donly = requests.get(
            f"{self.base_url}/api/products?filter_status=allowed&only_verified_store=1&only_daangn_verified=1",
            timeout=5,
        )
        donly_ids = [it["id"] for it in r_donly.json()["items"]]
        self.assertIn(p_high_both, donly_ids)
        self.assertNotIn(p_zero_daangn, donly_ids)

        # 매장추정 미사용 확인 (costco_offline_discount_pct 설정해도 임의 할인 추정 안 함)
        m_no_est = calculate_margin(
            costco_online_price=50000,
            naver_lowest_price=60000,
            costco_offline_price=None,
            settings={"costco_offline_discount_pct": 10.0, "pricing_basis": "naver_ratio", "resale_price_ratio": 0.90},
        )
        self.assertEqual(m_no_est["effective_costco_price"], 50000)
        self.assertEqual(m_no_est["price_basis"], "online")

        # 이미지 프록시 SSRF 차단 검증 (허용되지 않은 도메인/http 차단)
        for bad_url in (
            "http://127.0.0.1:8080/api/health",
            "https://evil.example.com/a.jpg",
            "https://costco.co.kr.evil.com/a.jpg",
        ):
            r_bad = requests.get(f"{self.base_url}/api/image-proxy", params={"url": bad_url}, timeout=5)
            self.assertEqual(r_bad.status_code, 400, f"SSRF 미차단: {bad_url}")

        # 3) Product detail & offline price patch
        r_det = requests.get(f"{self.base_url}/api/products/{first_id}", timeout=5)
        self.assertEqual(r_det.status_code, 200)
        det_item = r_det.json()["item"]
        manual_offline = det_item["costco_price"] - 5000

        r_patch = requests.patch(
            f"{self.base_url}/api/products/{first_id}",
            json={"costco_offline_price": manual_offline, "is_watched": True},
            timeout=5,
        )
        self.assertEqual(r_patch.status_code, 200)
        self.assertEqual(
            r_patch.json()["item"]["net_profit"],
            det_item["expected_sale_price"] - manual_offline,
        )
        self.assertTrue(r_patch.json()["item"]["is_watched"])

        # 4) Quick check: perishable blocked, bulky blocked, valid allowed
        r_q1 = requests.post(
            f"{self.base_url}/api/quick-check",
            json={"name": "노르웨이 생연어 필렛 1.5kg", "costco_price": 46900},
            timeout=5,
        )
        self.assertFalse(r_q1.json()["filter"]["allowed"])
        self.assertEqual(r_q1.json()["filter"]["category_code"], "PERISHABLE")

        r_q2 = requests.post(
            f"{self.base_url}/api/quick-check",
            json={"name": "삼성 65인치 QLED TV", "costco_price": 1190000},
            timeout=5,
        )
        self.assertFalse(r_q2.json()["filter"]["allowed"])
        self.assertEqual(r_q2.json()["filter"]["category_code"], "BULKY")

        r_q3 = requests.post(
            f"{self.base_url}/api/quick-check",
            json={
                "name": "다이슨 슈퍼소닉 헤어드라이어 HD15",
                "costco_price": 399000,
                "naver_price_override": 519000,
                "save_to_db": True,
            },
            timeout=5,
        )
        self.assertTrue(r_q3.json()["filter"]["allowed"])
        self.assertGreater(r_q3.json()["margin"]["net_profit"], 50000)
        self.assertIsNotNone(r_q3.json()["saved_product_id"])

        # 5) Bulk import
        r_bulk = requests.post(
            f"{self.base_url}/api/import/bulk",
            json={
                "text": "브리타 막스트라 프로 필터 6개입, 33900\n미국산 소고기 등심 55000원\n시몬스 킹 매트리스 990000원"
            },
            timeout=5,
        )
        self.assertEqual(r_bulk.status_code, 200)
        self.assertEqual(r_bulk.json()["allowed_count"], 1)
        self.assertEqual(r_bulk.json()["excluded_count"], 2)

        # 6) Settings switch to parcel mode & verify recalculation
        r_set = requests.put(
            f"{self.base_url}/api/settings",
            json={"trade_mode": "parcel", "apply_preset": True},
            timeout=5,
        )
        self.assertEqual(r_set.status_code, 200)
        self.assertEqual(r_set.json()["settings"]["shipping_cost"], 3500)

        # Switch back to direct
        requests.put(
            f"{self.base_url}/api/settings",
            json={"trade_mode": "direct", "apply_preset": True},
            timeout=5,
        )

        # 7) Trade ledger CRUD
        r_ladd = requests.post(
            f"{self.base_url}/api/ledger",
            json={
                "product_name": "오쏘몰 이뮨 30일분",
                "buy_price": 79900,
                "target_sell_price": 105000,
                "quantity": 2,
            },
            timeout=5,
        )
        self.assertEqual(r_ladd.status_code, 201)
        lid = r_ladd.json()["item"]["id"]

        r_lsold = requests.patch(
            f"{self.base_url}/api/ledger/{lid}",
            json={"status": "sold", "actual_sell_price": 106000},
            timeout=5,
        )
        self.assertEqual(r_lsold.status_code, 200)

        r_lget = requests.get(f"{self.base_url}/api/ledger", timeout=5)
        self.assertEqual(r_lget.json()["summary"]["realized_profit"], (106000 - 79900) * 2)

        r_ldel = requests.delete(f"{self.base_url}/api/ledger/{lid}", timeout=5)
        self.assertTrue(r_ldel.json()["ok"])

        # 8) /api/snapshot endpoint + CORS header
        r_snap = requests.get(f"{self.base_url}/api/snapshot", timeout=5)
        self.assertEqual(r_snap.status_code, 200)
        self.assertEqual(r_snap.headers.get("Access-Control-Allow-Origin"), "*")
        snap_body = r_snap.json()
        self.assertTrue(snap_body["ok"])
        self.assertIn("products", snap_body)
        self.assertGreater(len(snap_body["products"]), 0)

    def test_snapshot_preserves_daangn_when_blocked(self) -> None:
        from backend.config import DEFAULT_SETTINGS
        from scripts.export_static_site import _evaluate_one_item

        class _StubNaver:
            def match_product(self, **_kw):
                return {
                    "matched": True,
                    "naver_lowest_price": 45000,
                    "naver_median_price": 47000,
                    "match_confidence": 85.0,
                    "matched_title": "테스트 상품",
                    "matched_mall": "테스트몰",
                    "matched_url": "https://example.com",
                    "matched_image": "",
                    "top_matches": [],
                    "naver_source": "stub",
                    "naver_purchase_count": 100,
                    "naver_review_count": 50,
                    "naver_keep_count": 20,
                    "naver_seller_count": 3,
                    "search_url": "",
                }

        class _BlockedDaangn:
            def match_product(self, **_kw):
                return {
                    "found": False,
                    "daangn_fetch_ok": False,
                    "daangn_listing_count": 0,
                    "daangn_excluded_used_count": 0,
                    "daangn_total_listings": 0,
                    "daangn_recent_14d_count": 0,
                    "daangn_min_price": 0,
                    "daangn_median_price": 0,
                    "daangn_avg_price": 0,
                    "daangn_top_listings": [],
                    "daangn_search_url": "",
                }

        tl = threading.local()
        tl.naver = _StubNaver()
        tl.daangn = _BlockedDaangn()
        raw = {
            "costco_code": "COSTCO-999999",
            "name": "세타필 크림 550g x 2",
            "category": "뷰티/화장품",
            "costco_price": 24990,
            "costco_offline_price": 21990,
            "offline_price_source": "weeklycoco_store",
        }
        prev = {
            "costco_code": "COSTCO-999999",
            "daangn_listing_count": 4,
            "daangn_min_price": 32000,
            "daangn_median_price": 36000,
            "daangn_avg_price": 35000,
            "daangn_total_listings": 12,
            "daangn_recent_14d_count": 6,
            "daangn_top_listings": [{"title": "세타필 크림 미개봉", "price": 32000}],
            "daangn_search_url": "https://www.daangn.com/kr/search/buy-sell/?q=test",
        }
        rec = _evaluate_one_item(1, raw, dict(DEFAULT_SETTINGS), tl, prev_rec=prev)
        self.assertEqual(rec["daangn_listing_count"], 4)
        self.assertEqual(rec["daangn_min_price"], 32000)
        self.assertGreater(rec["net_profit"], 0)
        self.assertGreaterEqual(rec["liquidity_score"], 40)


if __name__ == "__main__":
    unittest.main(verbosity=2)
