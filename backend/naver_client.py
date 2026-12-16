"""네이버 최저가 실시간 직접 웹 검색·파싱 엔진 (API 키 불필요) + Open API 선택 지원."""

from __future__ import annotations

import json
import threading
import time
from typing import Any
from urllib.parse import quote

import requests

from .matcher import build_naver_search_query, match_best_naver_prices, strip_html

NAVER_MOBILE_SEARCH_URL = "https://m.search.naver.com/search.naver"
NAVER_PC_SEARCH_URL = "https://search.naver.com/search.naver"
NAVER_SHOP_API_URL = "https://openapi.naver.com/v1/search/shop.json"

MOBILE_HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) "
        "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1"
    ),
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "Accept-Language": "ko-KR,ko;q=0.9,en-US;q=0.8",
}

PC_HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    ),
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "Accept-Language": "ko-KR,ko;q=0.9,en-US;q=0.8",
}


def parse_naver_search_html(
    html_text: str,
    exclude_oversea: bool = True,
) -> list[dict[str, Any]]:
    """네이버 통합검색(모바일/PC) HTML에 내장된 네이버 쇼핑 상품 JSON 카드들을 직접 파싱."""
    if not html_text or "discountedSalePrice" not in html_text:
        return []

    decoder = json.JSONDecoder()
    marker = '"discountedSalePrice"'
    results: list[dict[str, Any]] = []
    seen_keys: set[str] = set()
    idx = 0
    text_len = len(html_text)

    while idx < text_len:
        pos = html_text.find(marker, idx)
        if pos == -1:
            break

        depth = 0
        found_obj = None
        end_pos = pos + len(marker)
        scan_limit = max(0, pos - 4500)

        for i in range(pos, scan_limit - 1, -1):
            ch = html_text[i]
            if ch == "}":
                depth += 1
            elif ch == "{":
                if depth == 0:
                    try:
                        obj, end_idx = decoder.raw_decode(html_text, i)
                        if isinstance(obj, dict) and ("productName" in obj or "title" in obj):
                            found_obj = obj
                            end_pos = end_idx
                            break
                    except ValueError:
                        pass
                else:
                    depth -= 1

        idx = max(end_pos, pos + len(marker))
        if not found_obj:
            continue

        # 해외직구 제외 옵션 적용
        if exclude_oversea and found_obj.get("isOverseaProduct") is True:
            continue

        raw_name = str(found_obj.get("productName") or found_obj.get("title") or "").strip()
        clean_name = strip_html(raw_name)
        if not clean_name:
            continue

        extra = found_obj.get("shoppingExtraInfo") or {}
        disc_price = int(found_obj.get("discountedSalePrice") or 0)
        sale_price = int(found_obj.get("salePrice") or 0)
        delivery_price = int(extra.get("deliveryPrice") or 0)

        # 소비자가 실제 결제하는 배송비 포함 최저가 우선 사용 (미끼 배송비 왜곡 방지)
        if delivery_price > 0 and (disc_price == 0 or delivery_price >= disc_price):
            lprice = delivery_price
        else:
            lprice = disc_price if disc_price > 0 else sale_price
        if lprice <= 0:
            continue

        nv_mid = str(found_obj.get("nvMid") or "").strip()
        mall_name = str(found_obj.get("mallName") or "").strip() or "네이버 가격비교"
        dedup_key = nv_mid or f"{clean_name}:{mall_name}:{lprice}"
        if dedup_key in seen_keys:
            continue
        seen_keys.add(dedup_key)

        prod_url_obj = found_obj.get("productUrl")
        link = ""
        if isinstance(prod_url_obj, dict):
            link = str(prod_url_obj.get("pcUrl") or prod_url_obj.get("mobileUrl") or "").strip()
        elif isinstance(prod_url_obj, str):
            link = prod_url_obj.strip()
        if not link and nv_mid:
            link = f"https://search.shopping.naver.com/catalog/{nv_mid}"

        image_url = ""
        images = found_obj.get("images")
        if isinstance(images, list) and images:
            first_img = images[0]
            if isinstance(first_img, dict):
                image_url = str(first_img.get("imageUrl") or "")
            elif isinstance(first_img, str):
                image_url = first_img

        # 카탈로그 대표 상품(mallName이 비어있던 가격비교 최저가)은 productType "1"로 표기
        is_catalog = not bool(found_obj.get("mallName"))
        results.append(
            {
                "title": clean_name,
                "lprice": str(lprice),
                "hprice": str(sale_price) if sale_price > lprice else "",
                "deliveryPrice": delivery_price,
                "mallName": mall_name,
                "productId": nv_mid,
                "productType": "1" if is_catalog else "2",
                "brand": str(found_obj.get("brandName") or ""),
                "maker": "",
                "link": link,
                "image": image_url,
                "purchaseCount": int(found_obj.get("purchaseCount") or 0),
                "reviewCount": int(found_obj.get("totalReviewCount") or 0),
                "keepCount": int(extra.get("keepCount") or 0),
                "reviewScore": float(found_obj.get("averageReviewScore") or 0.0),
                "isOversea": bool(found_obj.get("isOverseaProduct")),
            }
        )

    return results


class NaverWebScraper:
    """API 키 없이 네이버 검색 페이지를 직접 파싱해 실시간 쇼핑 최저가를 추출."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._last_ts = 0.0
        self._min_interval_sec = 0.25  # 서버 부하 방지 및 빠른 안정 파싱 간격
        self._session = requests.Session()

    def _throttle(self) -> None:
        with self._lock:
            now = time.monotonic()
            elapsed = now - self._last_ts
            if elapsed < self._min_interval_sec:
                time.sleep(self._min_interval_sec - elapsed)
            self._last_ts = time.monotonic()

    def search_direct(
        self,
        query: str,
        exclude_oversea: bool = True,
        timeout: float = 10.0,
    ) -> dict[str, Any]:
        """네이버 모바일 검색 → 필요 시 PC 검색 순으로 직접 페이지 파싱."""
        if not query.strip():
            return {"ok": False, "error_code": "EMPTY_QUERY", "message": "검색어가 비어 있습니다.", "items": []}

        # 1) 모바일 네이버 통합검색 (쇼핑 카드 JSON이 가장 풍부함)
        self._throttle()
        try:
            resp = self._session.get(
                NAVER_MOBILE_SEARCH_URL,
                params={"where": "m", "query": query},
                headers=MOBILE_HEADERS,
                timeout=timeout,
            )
            if resp.status_code == 200:
                items = parse_naver_search_html(resp.text, exclude_oversea=exclude_oversea)
                if items:
                    return {"ok": True, "source": "naver_web_mobile", "items": items}
            elif resp.status_code in (403, 418, 429):
                return {
                    "ok": False,
                    "error_code": f"HTTP_{resp.status_code}",
                    "message": f"네이버 웹 요청이 일시 제한되었습니다 (HTTP {resp.status_code}). 잠시 후 자동 재시도됩니다.",
                    "items": [],
                }
        except requests.RequestException as exc:
            return {
                "ok": False,
                "error_code": "NETWORK_ERROR",
                "message": f"네이버 웹 연결 실패: {exc}",
                "items": [],
            }

        # 2) 모바일 페이지에 쇼핑 카드가 없을 때 PC 검색 1회 보조 조회
        self._throttle()
        try:
            resp_pc = self._session.get(
                NAVER_PC_SEARCH_URL,
                params={"where": "nexearch", "query": query},
                headers=PC_HEADERS,
                timeout=timeout,
            )
            if resp_pc.status_code == 200:
                items_pc = parse_naver_search_html(resp_pc.text, exclude_oversea=exclude_oversea)
                if items_pc:
                    return {"ok": True, "source": "naver_web_pc", "items": items_pc}
                # 해외직구 포함 재파싱 (국내몰이 없고 직구만 있는 수입상품 대비)
                if exclude_oversea:
                    items_all = parse_naver_search_html(resp_pc.text, exclude_oversea=False)
                    if items_all:
                        return {"ok": True, "source": "naver_web_pc_all", "items": items_all}
            return {
                "ok": True,
                "source": "naver_web_empty",
                "items": [],
            }
        except requests.RequestException as exc:
            return {
                "ok": False,
                "error_code": "NETWORK_ERROR",
                "message": f"네이버 PC 웹 연결 실패: {exc}",
                "items": [],
            }

    def test_connection(self) -> dict[str, Any]:
        res = self.search_direct("오쏘몰 이뮨 멀티비타민 30일분", exclude_oversea=True)
        if res["ok"] and res["items"]:
            sample = res["items"][0]
            return {
                "ok": True,
                "message": (
                    f"네이버 실시간 웹 직접 파싱 정상 동작! "
                    f"(검색 상품 {len(res['items'])}건 수집 · 예: {sample['title'][:28]} {int(sample['lprice']):,}원)"
                ),
                "sample_count": len(res["items"]),
            }
        return {
            "ok": False,
            "error_code": res.get("error_code", "NO_ITEMS"),
            "message": res.get("message", "네이버 검색 결과에서 쇼핑 상품을 찾지 못했습니다."),
        }


# 프로세스 전역 웹 파서 인스턴스 (세션/속도제한 공유)
_SHARED_WEB_SCRAPER = NaverWebScraper()


class NaverShoppingClient:
    """기본: API 키 없는 네이버 웹 직접 파싱 / 선택: 네이버 Open API."""

    def __init__(
        self,
        client_id: str = "",
        client_secret: str = "",
        fetch_mode: str = "web_direct",
        exclude_oversea: bool = True,
    ) -> None:
        self.client_id = (client_id or "").strip()
        self.client_secret = (client_secret or "").strip()
        self.fetch_mode = fetch_mode or "web_direct"
        self.exclude_oversea = exclude_oversea
        self.scraper = _SHARED_WEB_SCRAPER
        self._rate_lock = threading.Lock()
        self._last_call_ts = 0.0
        self._min_interval_sec = 0.14

    @property
    def is_open_api_configured(self) -> bool:
        return bool(self.client_id and self.client_secret)

    @property
    def is_live_ready(self) -> bool:
        return self.fetch_mode == "web_direct" or self.is_open_api_configured

    def _throttle_api(self) -> None:
        with self._rate_lock:
            now = time.monotonic()
            elapsed = now - self._last_call_ts
            if elapsed < self._min_interval_sec:
                time.sleep(self._min_interval_sec - elapsed)
            self._last_call_ts = time.monotonic()

    def search_open_api(
        self,
        query: str,
        display: int = 25,
        sort: str = "sim",
        exclude: str = "used:rental:cbshop",
        timeout: float = 8.0,
    ) -> dict[str, Any]:
        if not self.is_open_api_configured:
            return {"ok": False, "error_code": "NOT_CONFIGURED", "message": "API 키 미설정", "items": []}

        self._throttle_api()
        headers = {
            "X-Naver-Client-Id": self.client_id,
            "X-Naver-Client-Secret": self.client_secret,
            "Accept": "application/json",
        }
        params = {
            "query": query,
            "display": max(1, min(100, int(display))),
            "start": 1,
            "sort": sort,
            "exclude": exclude,
        }
        try:
            resp = requests.get(NAVER_SHOP_API_URL, headers=headers, params=params, timeout=timeout)
            if resp.status_code == 200:
                payload = resp.json()
                return {"ok": True, "total": payload.get("total", 0), "items": payload.get("items", [])}
            return {
                "ok": False,
                "error_code": f"HTTP_{resp.status_code}",
                "message": f"네이버 API 오류 (HTTP {resp.status_code})",
                "items": [],
            }
        except requests.RequestException as exc:
            return {"ok": False, "error_code": "NETWORK_ERROR", "message": str(exc), "items": []}

    def test_connection(self) -> dict[str, Any]:
        if self.fetch_mode == "open_api" and self.is_open_api_configured:
            res = self.search_open_api("커클랜드 비타민", display=3)
            if res["ok"]:
                return {
                    "ok": True,
                    "message": f"네이버 Open API 연결 성공! (검색 결과 {res.get('total', 0):,}건)",
                    "sample_count": len(res.get("items", [])),
                }
            return res
        return self.scraper.test_connection()

    def match_product(
        self,
        costco_name: str,
        costco_brand: str,
        costco_price: int,
        sample_candidates: list[dict[str, Any]] | None = None,
        allow_live: bool = True,
    ) -> dict[str, Any]:
        """네이버 실시간 웹 직접 검색·파싱(기본) → 필요 시 Open API → 오프라인 시 샘플 폴백."""
        query = build_naver_search_query(costco_name, costco_brand)
        naver_search_url = f"https://search.shopping.naver.com/search/all?query={quote(query)}"

        if allow_live:
            # 1) Open API 명시 사용 시
            if self.fetch_mode == "open_api" and self.is_open_api_configured:
                api_res = self.search_open_api(query, display=25)
                if api_res["ok"] and api_res["items"]:
                    matched = match_best_naver_prices(
                        costco_name=costco_name,
                        costco_brand=costco_brand,
                        costco_price=costco_price,
                        candidates=api_res["items"],
                    )
                    if matched["matched"]:
                        matched["naver_source"] = "naver_api_live"
                        matched["search_query"] = query
                        matched["search_url"] = naver_search_url
                        return matched

            # 2) 기본: API 키 없는 네이버 웹 직접 검색·파싱!
            web_res = self.scraper.search_direct(query, exclude_oversea=self.exclude_oversea)
            if web_res["ok"] and web_res["items"]:
                matched = match_best_naver_prices(
                    costco_name=costco_name,
                    costco_brand=costco_brand,
                    costco_price=costco_price,
                    candidates=web_res["items"],
                )
                if matched["matched"]:
                    matched["naver_source"] = "naver_web_live"
                    matched["search_query"] = query
                    matched["search_url"] = naver_search_url
                    return matched

            # 1차 쿼리 결과 없을 때 핵심 3~4단어로 1회 재검색 (코스트코 전용 긴 이름 대응)
            short_tokens = query.split()[:4]
            short_query = " ".join(short_tokens)
            if web_res["ok"] and short_query and short_query != query:
                retry_res = self.scraper.search_direct(short_query, exclude_oversea=self.exclude_oversea)
                if retry_res["ok"] and retry_res["items"]:
                    matched = match_best_naver_prices(
                        costco_name=costco_name,
                        costco_brand=costco_brand,
                        costco_price=costco_price,
                        candidates=retry_res["items"],
                    )
                    if matched["matched"]:
                        matched["naver_source"] = "naver_web_live"
                        matched["search_query"] = short_query
                        matched["search_url"] = (
                            f"https://search.shopping.naver.com/search/all?query={quote(short_query)}"
                        )
                        return matched

        # 오프라인 테스트/폴백용 샘플 후보
        if sample_candidates:
            matched = match_best_naver_prices(
                costco_name=costco_name,
                costco_brand=costco_brand,
                costco_price=costco_price,
                candidates=sample_candidates,
            )
            matched["naver_source"] = "sample_market"
            matched["search_query"] = query
            matched["search_url"] = naver_search_url
            return matched

        return {
            "matched": False,
            "naver_lowest_price": 0,
            "naver_median_price": 0,
            "match_confidence": 0.0,
            "matched_title": "",
            "matched_mall": "",
            "matched_url": naver_search_url,
            "matched_image": "",
            "top_matches": [],
            "naver_purchase_count": 0,
            "naver_review_count": 0,
            "naver_keep_count": 0,
            "naver_seller_count": 0,
            "naver_source": "not_found",
            "search_query": query,
            "search_url": naver_search_url,
        }
