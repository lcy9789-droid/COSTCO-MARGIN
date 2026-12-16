"""당근마켓(daangn.com) 실제 매물 시세 직접 검색·파싱 및 동일 규격 매칭 엔진."""

from __future__ import annotations

import json
import re
import statistics
import threading
import time
from difflib import SequenceMatcher
from typing import Any
from urllib.parse import quote

import requests

from .matcher import (
    build_naver_search_query,
    extract_quantity_signature,
    normalize_title,
)

DAANGN_SEARCH_URL = "https://www.daangn.com/kr/search/buy-sell/"

DAANGN_HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    ),
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "Accept-Language": "ko-KR,ko;q=0.9,en-US;q=0.8",
}

# 중고/개봉/일부사용 매물 제외 키워드 ('미개봉' 선제거 후 검사)
USED_OR_OPENED_KEYWORDS = (
    "개봉",
    "뜯은",
    "먹다남은",
    "쓰다남은",
    "반쯤",
    "몇번",
    "사용감",
    "빈통",
    "빈병",
    "공병",
    "빈박스",
    "소분",
    "나눔",
    "무료나눔",
    "유통기한 지남",
    "소비기한 지남",
    "부품용",
    "고장",
)

UNOPENED_HINTS = ("미개봉", "새상품", "새제품", "미사용", "신품", "코스트코")


def _parse_int_price(raw: Any) -> int:
    if isinstance(raw, (int, float)):
        return int(round(raw))
    digits = re.sub(r"[^\d]", "", str(raw or ""))
    return int(digits) if digits else 0


def parse_daangn_search_html(html_text: str) -> list[dict[str, Any]]:
    """당근마켓 검색 결과 HTML에서 __remixContext (또는 JSON-LD) 매물 목록 파싱."""
    if not html_text:
        return []

    articles: list[dict[str, Any]] = []
    seen: set[str] = set()

    # 1순위: window.__remixContext JSON 파싱 (동네, 상태, 본문, 등록일 등 풍부한 정보 포함)
    m_remix = re.search(r"window\.__remixContext\s*=\s*(\{.*?\});\s*</script>", html_text, re.S)
    if m_remix:
        try:
            ctx = json.loads(m_remix.group(1))
            loader_data = (ctx.get("state") or {}).get("loaderData") or {}
            raw_list = []
            for val in loader_data.values():
                if isinstance(val, dict) and isinstance(val.get("buySellArticles"), list):
                    raw_list = val["buySellArticles"]
                    break
            for a in raw_list:
                if not isinstance(a, dict):
                    continue
                title = str(a.get("title") or "").strip()
                price = _parse_int_price(a.get("price"))
                if not title or price <= 0:
                    continue
                href = str(a.get("href") or "").strip()
                full_url = (
                    href
                    if href.startswith("http")
                    else (f"https://www.daangn.com{href}" if href else "")
                )
                aid = str(a.get("id") or full_url or f"{title}:{price}")
                if aid in seen:
                    continue
                seen.add(aid)

                region_obj = a.get("region")
                region_name = (
                    str(region_obj.get("name") or "")
                    if isinstance(region_obj, dict)
                    else str(region_obj or "")
                )
                content = str(a.get("content") or "")
                status = str(a.get("status") or "Ongoing")
                created_at = str(a.get("createdAt") or a.get("boostedAt") or "")[:10]
                articles.append(
                    {
                        "id": aid,
                        "title": title,
                        "price": price,
                        "status": status,
                        "region": region_name,
                        "content": content[:300],
                        "created_at": created_at,
                        "url": full_url,
                        "thumbnail": str(a.get("thumbnail") or ""),
                    }
                )
        except Exception:
            pass

    if articles:
        return articles

    # 2순위 폴백: schema.org JSON-LD ItemList
    for blk in re.findall(r'<script[^>]*type="application/ld\+json"[^>]*>(.*?)</script>', html_text, re.S):
        try:
            obj = json.loads(blk)
        except ValueError:
            continue
        if isinstance(obj, dict) and obj.get("@type") == "ItemList":
            for el in obj.get("itemListElement", []):
                prod = el.get("item") if isinstance(el, dict) else None
                if not isinstance(prod, dict):
                    continue
                title = str(prod.get("name") or "").strip()
                offers = prod.get("offers") or {}
                price = _parse_int_price(offers.get("price"))
                url = str(prod.get("url") or "")
                if not title or price <= 0:
                    continue
                dedup = url or f"{title}:{price}"
                if dedup in seen:
                    continue
                seen.add(dedup)
                articles.append(
                    {
                        "id": dedup,
                        "title": title,
                        "price": price,
                        "status": "Ongoing",
                        "region": "",
                        "content": str(prod.get("description") or "")[:200],
                        "created_at": "",
                        "url": url,
                        "thumbnail": "",
                    }
                )

    return articles


def _compare_ratio(a: float | None, b: float | None) -> float | None:
    if not a or not b or a <= 0 or b <= 0:
        return None
    return max(a, b) / min(a, b)


def _tokenize(text: str) -> set[str]:
    return {t for t in re.split(r"\s+", text) if len(t) >= 2 or t.isdigit()}


def _score_daangn_article(
    costco_name: str,
    costco_brand: str,
    costco_price: int,
    article: dict[str, Any],
) -> tuple[float, bool]:
    """당근 매물이 코스트코 상품과 동일 규격(새상품 기준)인지 신뢰도 점수(0~100) 산출."""
    title = str(article.get("title") or "")
    content = str(article.get("content") or "")
    price = int(article.get("price") or 0)
    if not title or price <= 0:
        return 0.0, False

    combined_lower = f"{title} {content}".lower()
    is_unopened = any(h in combined_lower for h in UNOPENED_HINTS)

    # '미개봉' 제거 후 개봉/사용감/소분 체크
    sanitized = combined_lower.replace("미개봉", " ").replace("미사용", " ")
    for bad in USED_OR_OPENED_KEYWORDS:
        if bad in sanitized and bad not in costco_name.lower():
            return 0.0, False

    norm_c = normalize_title(costco_name)
    norm_d = normalize_title(title)
    tok_c = _tokenize(norm_c)
    tok_d = _tokenize(norm_d)
    if not tok_c or not tok_d:
        return 0.0, is_unopened

    overlap = tok_c & tok_d
    recall = len(overlap) / max(1, len(tok_c))
    jaccard = len(overlap) / max(1, len(tok_c | tok_d))
    seq_ratio = SequenceMatcher(None, norm_c, norm_d).ratio()

    # 핵심 단어 최소 1~2개 일치 요구 (당근 검색 결과에 엉뚱한 유사 상품이 섞이는 것 방어)
    if len(overlap) == 0 or (len(tok_c) >= 3 and recall < 0.25):
        return 0.0, is_unopened

    score = (recall * 48.0) + (jaccard * 20.0) + (seq_ratio * 15.0)

    brand_lower = (costco_brand or "").lower().strip()
    if brand_lower:
        if brand_lower in combined_lower:
            score += 12.0
        else:
            score -= 12.0

    # 규격/용량/개수 정밀 비교 (예: 오쏘몰 30개입 vs 7개입 완벽 구분!)
    sig_c = extract_quantity_signature(costco_name)
    sig_d = extract_quantity_signature(f"{title} {content[:120]}")
    for va, vb in (
        (sig_c.volume_ml, sig_d.volume_ml),
        (sig_c.weight_g, sig_d.weight_g),
        (float(sig_c.count) if sig_c.count else None, float(sig_d.count) if sig_d.count else None),
    ):
        ratio = _compare_ratio(va, vb)
        if ratio is not None:
            if ratio <= 1.15:
                score += 16.0
            elif ratio <= 1.35:
                score += 4.0
            else:
                # 7개입 vs 30개입 등 규격 불일치 강력 배제
                score -= 42.0

    # 미개봉 새상품 보너스
    if is_unopened:
        score += 8.0

    # 가격 이상치 방어 (소분/일부판매 저가 또는 다량 묶음 고가)
    if costco_price > 0:
        p_ratio = price / costco_price
        if p_ratio < 0.35 or p_ratio > 2.8:
            score -= 35.0

    return round(max(0.0, min(100.0, score)), 1), is_unopened


def match_daangn_market_prices(
    costco_name: str,
    costco_brand: str,
    costco_price: int,
    articles: list[dict[str, Any]],
    search_url: str = "",
    min_confidence: float = 52.0,
) -> dict[str, Any]:
    """당근 매물 목록에서 동일 규격 매물만 추려 중간가·최저가·평균가·TOP 3 링크 산출."""
    scored: list[dict[str, Any]] = []
    for art in articles:
        conf, is_unopened = _score_daangn_article(costco_name, costco_brand, costco_price, art)
        if conf >= min_confidence:
            scored.append(
                {
                    "title": art["title"],
                    "price": int(art["price"]),
                    "region": art.get("region", ""),
                    "status": art.get("status", "Ongoing"),
                    "created_at": art.get("created_at", ""),
                    "url": art.get("url", ""),
                    "is_unopened": is_unopened,
                    "confidence": conf,
                }
            )

    if not scored:
        return {
            "found": False,
            "daangn_listing_count": 0,
            "daangn_min_price": 0,
            "daangn_median_price": 0,
            "daangn_avg_price": 0,
            "daangn_top_listings": [],
            "daangn_search_url": search_url,
        }

    # 신뢰도 높은 동일 규격 풀 (최고 신뢰도 대비 22점 이내)
    max_conf = max(s["confidence"] for s in scored)
    tight = [s for s in scored if s["confidence"] >= max(min_confidence, max_conf - 22.0)]
    if not tight:
        tight = scored

    # 미개봉 매물이 2개 이상이면 미개봉 기준 시세 우선 산출
    unopened_pool = [s for s in tight if s["is_unopened"]]
    price_pool = unopened_pool if len(unopened_pool) >= 2 else tight

    prices = sorted(s["price"] for s in price_pool)
    min_p = prices[0]
    med_p = int(round(statistics.median(prices)))
    avg_p = int(round(sum(prices) / len(prices)))

    # 화면 표시용 TOP 3 (미개봉 우선 → 신뢰도순 → 가격순)
    tight.sort(key=lambda x: (not x["is_unopened"], -x["confidence"], x["price"]))
    return {
        "found": True,
        "daangn_listing_count": len(tight),
        "daangn_min_price": min_p,
        "daangn_median_price": med_p,
        "daangn_avg_price": avg_p,
        "daangn_top_listings": tight[:3],
        "daangn_search_url": search_url,
    }


def build_daangn_search_query(name: str, brand: str = "") -> str:
    """당근 검색에 적합한 간결한 핵심 키워드 3~4단어 추출."""
    base = build_naver_search_query(name, brand)
    # 괄호/슬래시/단위 잡음 정리 (예: "1,000mg x 180정" -> "180정" 위주)
    cleaned = re.sub(r"최소구매\d*", "", base)
    cleaned = re.sub(r"\d+(?:,\d+)*(?:\.\d+)?\s*(?:mg|mcg|iu)\b", "", cleaned, flags=re.IGNORECASE)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    tokens = cleaned.split()
    if len(tokens) > 4:
        # 브랜드+제품명 3개 + 수량/용량 토큰 1개
        head = tokens[:3]
        qty = [t for t in tokens[3:] if re.search(r"\d", t)]
        tokens = head + qty[:1]
    return " ".join(tokens)


class DaangnMarketClient:
    """당근마켓 실시간 시세 파서 (속도 제한 및 세션 재사용)."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._last_ts = 0.0
        self._min_interval_sec = 0.35
        self._session = requests.Session()

    def _throttle(self) -> None:
        with self._lock:
            now = time.monotonic()
            elapsed = now - self._last_ts
            if elapsed < self._min_interval_sec:
                time.sleep(self._min_interval_sec - elapsed)
            self._last_ts = time.monotonic()

    def fetch_raw_listings(self, query: str, timeout: float = 5.0) -> dict[str, Any]:
        q = (query or "").strip()
        if not q:
            return {"ok": False, "articles": [], "search_url": ""}
        search_url = f"{DAANGN_SEARCH_URL}?q={quote(q)}"
        self._throttle()
        try:
            resp = self._session.get(
                DAANGN_SEARCH_URL,
                params={"q": q},
                headers=DAANGN_HEADERS,
                timeout=timeout,
            )
            if resp.status_code != 200:
                return {"ok": False, "status": resp.status_code, "articles": [], "search_url": search_url}
            html_text = resp.content.decode("utf-8", errors="replace")
            articles = parse_daangn_search_html(html_text)
            return {"ok": True, "articles": articles, "search_url": search_url}
        except requests.RequestException:
            return {"ok": False, "articles": [], "search_url": search_url}

    def match_product(
        self,
        costco_name: str,
        costco_brand: str,
        costco_price: int,
        allow_live: bool = True,
    ) -> dict[str, Any]:
        query = build_daangn_search_query(costco_name, costco_brand)
        search_url = f"{DAANGN_SEARCH_URL}?q={quote(query)}"
        if not allow_live:
            return {
                "found": False,
                "daangn_listing_count": 0,
                "daangn_min_price": 0,
                "daangn_median_price": 0,
                "daangn_avg_price": 0,
                "daangn_top_listings": [],
                "daangn_search_url": search_url,
            }

        res = self.fetch_raw_listings(query)
        articles = res.get("articles", [])
        matched = match_daangn_market_prices(
            costco_name=costco_name,
            costco_brand=costco_brand,
            costco_price=costco_price,
            articles=articles,
            search_url=search_url,
        )
        if matched["found"]:
            return matched

        # 1차 검색 결과가 0건일 때만 브랜드+핵심 2단어로 1회 보조 검색
        short_tokens = query.split()[:2]
        short_q = " ".join(short_tokens)
        if res.get("ok") and not articles and short_q and short_q != query:
            res2 = self.fetch_raw_listings(short_q)
            if res2.get("articles"):
                return match_daangn_market_prices(
                    costco_name=costco_name,
                    costco_brand=costco_brand,
                    costco_price=costco_price,
                    articles=res2["articles"],
                    search_url=res2["search_url"],
                )

        return matched


_SHARED_DAANGN_CLIENT = DaangnMarketClient()


def get_daangn_client() -> DaangnMarketClient:
    return _SHARED_DAANGN_CLIENT
