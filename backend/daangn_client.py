"""당근마켓(daangn.com) 실제 매물 시세 직접 검색·파싱 및 동일 규격 매칭 엔진."""

from __future__ import annotations

import json
import re
import statistics
import threading
import time
from datetime import datetime, timedelta, timezone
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

# 중고/개봉/일부사용/착용 매물 제외 키워드 (안전한 부정 표현 선제거 후 검사)
USED_OR_OPENED_KEYWORDS = (
    "중고",
    "개봉",
    "뜯은",
    "뜯어",
    "먹다남은",
    "쓰다남은",
    "반쯤",
    "몇번",
    "몇 번",
    "사용감",
    "실사용",
    "사용했",
    "사용한",
    "사용하던",
    "착용했",
    "착용한",
    "입었",
    "입은",
    "신었",
    "신은",
    "시착",
    "세탁했",
    "세탁한",
    "빨래",
    "택제거",
    "택 제거",
    "택없",
    "택 없",
    "택 뗌",
    "택뗌",
    "박스없",
    "박스 없",
    "단순개봉",
    "개봉만",
    "개봉품",
    "테스트만",
    "1회 사용",
    "1회 착용",
    "1회 시착",
    "2회 사용",
    "2회 착용",
    "한번 입",
    "한번 사용",
    "한번 착용",
    "두번 입",
    "두번 사용",
    "잠깐 입",
    "잠깐 사용",
    "하자",
    "기스",
    "스크래치",
    "얼룩",
    "오염",
    "찢어",
    "잔량",
    "먹다 남은",
    "쓰다 남은",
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

# 중고 키워드 오탐 방지용 안전한 부정 표현 (선제거)
SAFE_NEGATION_PHRASES = (
    "미개봉",
    "미사용",
    "미착용",
    "개봉안함",
    "개봉 안함",
    "개봉안한",
    "개봉 안한",
    "사용안함",
    "사용 안함",
    "사용안한",
    "사용 안한",
    "사용x",
    "사용 x",
    "착용안함",
    "착용 안함",
    "착용x",
    "착용 x",
    "하자없",
    "하자 없",
    "오염없",
    "오염 없",
    "기스없",
    "기스 없",
    "사용감없",
    "사용감 없",
)

# 명시적 새상품/미개봉 판별 키워드 ('코스트코'는 중고글에도 쓰이므로 제외!)
UNOPENED_HINTS = (
    "미개봉",
    "새상품",
    "새제품",
    "미사용",
    "미착용",
    "신품",
    "택달린",
    "택 달린",
    "택채",
    "택있는",
    "택 있는",
    "택 그대로",
    "새거",
    "새것",
    "완전새",
    "미개봉품",
)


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
                created_at = str(a.get("createdAt") or "")[:10]
                boosted_at = str(a.get("boostedAt") or created_at)[:10]
                articles.append(
                    {
                        "id": aid,
                        "title": title,
                        "price": price,
                        "status": status,
                        "region": region_name,
                        "content": content[:300],
                        "created_at": created_at,
                        "boosted_at": boosted_at,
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


BEDDING_SIZE_PATTERNS: tuple[tuple[str, str], ...] = (
    ("super_single", r"슈퍼\s*싱글|\bss\b"),
    ("single", r"(?<!슈퍼)(?<!슈퍼 )싱글|\bsingle\b"),
    ("queen", r"퀸|\bqueen\b"),
    ("king", r"킹|\bking\b"),
)

APPAREL_TYPE_GROUPS: dict[str, tuple[str, ...]] = {
    "bottom": ("바지", "팬츠", "조거", "레깅스", "슬랙스", "청바지", "반바지", "치마", "스커트"),
    "top_outer": ("자켓", "재킷", "집업", "후드", "맨투맨", "니트", "티셔츠", "셔츠", "블라우스", "점퍼", "코트", "조끼", "가디건"),
    "underwear": ("팬티", "드로즈", "브라", "내의", "양말", "파자마", "잠옷"),
    "footwear": ("운동화", "워킹화", "러닝화", "신발", "슈즈", "부츠", "슬리퍼"),
}

SINGLE_UNIT_HINTS: tuple[str, ...] = (
    "낱개",
    "단품",
    "1개만",
    "한개만",
    "1개 판매",
    "1개판매",
    "1개 가격",
    "1개가격",
    "개당",
    "1병",
    "1통",
    "1팩만",
)


def _extract_bedding_sizes(text: str) -> set[str]:
    low = text.lower()
    found: set[str] = set()
    # 슈퍼싱글이 있으면 싱글 오탐 제거
    if re.search(BEDDING_SIZE_PATTERNS[0][1], low):
        found.add("super_single")
        low = re.sub(BEDDING_SIZE_PATTERNS[0][1], " ", low)
    for tag, pat in BEDDING_SIZE_PATTERNS[1:]:
        if re.search(pat, low):
            found.add(tag)
    return found


def _extract_apparel_groups(text: str) -> set[str]:
    low = text.lower()
    return {grp for grp, kws in APPAREL_TYPE_GROUPS.items() if any(kw in low for kw in kws)}


def _extract_box_bundle_count(text: str) -> int:
    """'6박스', '2장묶음', '3통' 등 명시적 묶음 배수 추출."""
    matches = re.findall(r"(\d+)\s*(?:박스|box|장\s*묶음|개\s*묶음|묶음)", text.lower())
    nums = [int(m) for m in matches if m.isdigit() and 1 <= int(m) <= 20]
    return max(nums) if nums else 0


def _score_daangn_article(
    costco_name: str,
    costco_brand: str,
    costco_price: int,
    article: dict[str, Any],
    require_unopened: bool = True,
) -> tuple[float, bool, str]:
    """당근 매물이 코스트코 상품과 동일 규격·옵션의 '미개봉 새상품'인지 엄격 판별."""
    title = str(article.get("title") or "")
    content = str(article.get("content") or "")
    price = int(article.get("price") or 0)
    if not title or price <= 0:
        return 0.0, False, "invalid"

    combined_lower = f"{title} {content}".lower()
    is_unopened = any(h in combined_lower for h in UNOPENED_HINTS)

    # 안전한 부정 표현(미개봉, 미사용, 하자없음 등)을 먼저 제거한 뒤 중고/개봉/사용 키워드 검사
    sanitized = combined_lower
    for safe in SAFE_NEGATION_PHRASES:
        sanitized = sanitized.replace(safe, " ")
    for bad in USED_OR_OPENED_KEYWORDS:
        if bad in sanitized and bad not in costco_name.lower():
            return 0.0, False, "excluded_used"

    # 엄격 새상품 모드: 명시적 미개봉/새상품 표기가 없는 일반 중고 매물은 시세 검토에서 전면 제외!
    if require_unopened and not is_unopened:
        return 0.0, False, "excluded_unverified_used"

    # 1) 침구 사이즈 불일치 즉시 차단 (싱글 vs 퀸/킹 오매칭 방지)
    sizes_c = _extract_bedding_sizes(costco_name)
    sizes_d = _extract_bedding_sizes(title)
    if sizes_c and sizes_d and sizes_c.isdisjoint(sizes_d):
        return 0.0, is_unopened, "excluded_size_mismatch"

    # 2) 의류·잡화 품목 불일치 즉시 차단 (팬츠/바지 vs 후드집업/자켓 오매칭 방지)
    types_c = _extract_apparel_groups(costco_name)
    types_d = _extract_apparel_groups(title)
    if types_c and types_d and types_c.isdisjoint(types_d):
        return 0.0, is_unopened, "excluded_type_mismatch"

    # 3) 박스/묶음 배수 불일치 및 멀티팩의 낱개 판매 즉시 차단
    sig_c = extract_quantity_signature(costco_name)
    sig_d = extract_quantity_signature(f"{title} {content[:120]}")
    box_c = _extract_box_bundle_count(costco_name)
    box_d = _extract_box_bundle_count(title)
    if box_d >= 2 and (box_c == 0 or _compare_ratio(float(max(1, box_c)), float(box_d)) > 1.3):
        return 0.0, is_unopened, "excluded_bundle_mismatch"

    is_costco_multipack = sig_c.pack_mult >= 2 or (sig_c.count is not None and sig_c.count >= 2)
    if is_costco_multipack and any(h in combined_lower for h in SINGLE_UNIT_HINTS):
        return 0.0, is_unopened, "excluded_single_unit"

    norm_c = normalize_title(costco_name)
    norm_d = normalize_title(title)
    tok_c = _tokenize(norm_c)
    tok_d = _tokenize(norm_d)
    if not tok_c or not tok_d:
        return 0.0, is_unopened, "no_tokens"

    overlap = tok_c & tok_d
    recall = len(overlap) / max(1, len(tok_c))
    jaccard = len(overlap) / max(1, len(tok_c | tok_d))
    seq_ratio = SequenceMatcher(None, norm_c, norm_d).ratio()

    if len(overlap) == 0 or (len(tok_c) >= 3 and recall < 0.30):
        return 0.0, is_unopened, "low_overlap"

    score = (recall * 48.0) + (jaccard * 20.0) + (seq_ratio * 15.0)

    brand_lower = (costco_brand or "").lower().strip()
    if brand_lower:
        if brand_lower in combined_lower:
            score += 14.0
        else:
            # 브랜드가 다르면 강력 감점 (타 브랜드 웍팬/의류 오매칭 차단)
            score -= 28.0

    # 4) 규격/용량/개수 정밀 비교 — 35% 초과 불일치는 즉시 차단! (50ml x 2 vs 50ml, 30정 vs 7정, 2개 vs 1개)
    spec_matched = False
    for va, vb in (
        (sig_c.volume_ml, sig_d.volume_ml),
        (sig_c.weight_g, sig_d.weight_g),
        (float(sig_c.count) if sig_c.count else None, float(sig_d.count) if sig_d.count else None),
    ):
        ratio = _compare_ratio(va, vb)
        if ratio is not None:
            spec_matched = True
            if ratio <= 1.15:
                score += 16.0
            elif ratio <= 1.35:
                score += 4.0
            else:
                return 0.0, is_unopened, "excluded_qty_mismatch"

    if not spec_matched and sig_c.pack_mult != sig_d.pack_mult:
        p_mult_ratio = _compare_ratio(float(sig_c.pack_mult), float(sig_d.pack_mult))
        if p_mult_ratio and p_mult_ratio > 1.3:
            return 0.0, is_unopened, "excluded_pack_mismatch"

    if is_unopened:
        score += 8.0

    if costco_price > 0:
        p_ratio = price / costco_price
        if p_ratio < 0.35 or p_ratio > 2.8:
            score -= 35.0

    return round(max(0.0, min(100.0, score)), 1), is_unopened, "ok"


def _is_relevant_daangn_article(
    costco_name: str,
    costco_brand: str,
    art: dict[str, Any],
) -> bool:
    """당근 검색 결과 중 해당 코스트코 상품과 실제로 관련된 매물인지 판별 (중고/새상품 모두 거래량에 포함)."""
    title = str(art.get("title") or "")
    content = str(art.get("content") or "")
    if not title:
        return False
    combined = f"{title} {content}".lower()
    norm_c = normalize_title(costco_name)
    norm_d = normalize_title(title)
    tok_c = _tokenize(norm_c)
    tok_d = _tokenize(norm_d)
    if not tok_c or not tok_d:
        return False
    overlap = tok_c & tok_d
    if not overlap:
        return False
    if len(tok_c) >= 3:
        recall = len(overlap) / len(tok_c)
        brand_l = (costco_brand or "").lower().strip()
        return recall >= 0.25 or (bool(brand_l) and brand_l in combined and len(overlap) >= 1)
    return True


def _count_recent_active_articles(articles: list[dict[str, Any]], days: int = 14) -> int:
    """최근 N일 내 신규 등록 또는 끌올된 당근 활성 매물 수 집계."""
    cutoff = (datetime.now(timezone.utc) - timedelta(days=days)).strftime("%Y-%m-%d")
    cnt = 0
    for art in articles:
        latest = max(str(art.get("created_at") or ""), str(art.get("boosted_at") or ""))
        if latest and latest >= cutoff:
            cnt += 1
    return cnt


def match_daangn_market_prices(
    costco_name: str,
    costco_brand: str,
    costco_price: int,
    articles: list[dict[str, Any]],
    search_url: str = "",
    min_confidence: float = 62.0,
    require_unopened: bool = True,
) -> dict[str, Any]:
    """당근 매물 중 중고/개봉 매물을 전면 제외하고, 동일 규격 '미개봉 새상품' 시세 및 당근 거래량 지표 산출."""
    scored: list[dict[str, Any]] = []
    excluded_used_count = 0
    relevant_articles = [
        art for art in articles if _is_relevant_daangn_article(costco_name, costco_brand, art)
    ]
    total_listings = len(relevant_articles)
    recent_14d_count = _count_recent_active_articles(relevant_articles, days=14)

    for art in articles:
        conf, is_unopened, code = _score_daangn_article(
            costco_name,
            costco_brand,
            costco_price,
            art,
            require_unopened=require_unopened,
        )
        if code in ("excluded_used", "excluded_unverified_used"):
            excluded_used_count += 1
            continue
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
            "daangn_excluded_used_count": excluded_used_count,
            "daangn_total_listings": total_listings,
            "daangn_recent_14d_count": recent_14d_count,
            "daangn_min_price": 0,
            "daangn_median_price": 0,
            "daangn_avg_price": 0,
            "daangn_top_listings": [],
            "daangn_search_url": search_url,
        }

    max_conf = max(s["confidence"] for s in scored)
    tight = [s for s in scored if s["confidence"] >= max(min_confidence, max_conf - 22.0)]
    if not tight:
        tight = scored

    prices = sorted(s["price"] for s in tight)
    min_p = prices[0]
    med_p = int(round(statistics.median(prices)))
    avg_p = int(round(sum(prices) / len(prices)))

    tight.sort(key=lambda x: (-x["confidence"], x["price"]))
    return {
        "found": True,
        "daangn_listing_count": len(tight),
        "daangn_excluded_used_count": excluded_used_count,
        "daangn_total_listings": total_listings,
        "daangn_recent_14d_count": recent_14d_count,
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
                "daangn_fetch_ok": False,
                "daangn_listing_count": 0,
                "daangn_excluded_used_count": 0,
                "daangn_total_listings": 0,
                "daangn_recent_14d_count": 0,
                "daangn_min_price": 0,
                "daangn_median_price": 0,
                "daangn_avg_price": 0,
                "daangn_top_listings": [],
                "daangn_search_url": search_url,
            }

        res = self.fetch_raw_listings(query)
        articles = res.get("articles", [])
        fetch_ok = bool(res.get("ok"))
        matched = match_daangn_market_prices(
            costco_name=costco_name,
            costco_brand=costco_brand,
            costco_price=costco_price,
            articles=articles,
            search_url=search_url,
        )
        matched["daangn_fetch_ok"] = fetch_ok
        if matched["found"]:
            return matched

        # 1차 검색 결과가 0건일 때만 브랜드+핵심 2단어로 1회 보조 검색
        short_tokens = query.split()[:2]
        short_q = " ".join(short_tokens)
        if res.get("ok") and not articles and short_q and short_q != query:
            res2 = self.fetch_raw_listings(short_q)
            fetch_ok = fetch_ok or bool(res2.get("ok"))
            if res2.get("articles"):
                out2 = match_daangn_market_prices(
                    costco_name=costco_name,
                    costco_brand=costco_brand,
                    costco_price=costco_price,
                    articles=res2["articles"],
                    search_url=res2["search_url"],
                )
                out2["daangn_fetch_ok"] = True
                return out2

        matched["daangn_fetch_ok"] = fetch_ok
        return matched


_SHARED_DAANGN_CLIENT = DaangnMarketClient()


def get_daangn_client() -> DaangnMarketClient:
    return _SHARED_DAANGN_CLIENT
