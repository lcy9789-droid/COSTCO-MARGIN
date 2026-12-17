"""코스트코 오프라인 매장 실제 제보 가격표 파서 (주간코코 weeklycoco.kr 공개 데이터 연동)."""

from __future__ import annotations

import json
import re
import threading
import time
from typing import Any

import requests

from .costco_sources import infer_brand, infer_category
from .filters import evaluate_product_eligibility

WEEKLYCOCO_URL = "https://weeklycoco.kr/"
HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    ),
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "Accept-Language": "ko-KR,ko;q=0.9",
}


def parse_weeklycoco_html(html_text: str) -> dict[str, dict[str, Any]]:
    """weeklycoco.kr 메인 HTML(Next.js RSC)에서 코스트코 상품번호별 오프라인 매장 가격표 파싱."""
    if not html_text:
        return {}

    chunks = re.findall(r'self\.__next_f\.push\(\[1,"(.*?)"\]\)', html_text, re.S)
    if not chunks:
        return {}

    joined_parts: list[str] = []
    for ch in chunks:
        try:
            joined_parts.append(json.loads(f'"{ch}"'))
        except Exception:
            joined_parts.append(ch.replace('\\"', '"'))
    joined = "".join(joined_parts)

    decoder = json.JSONDecoder()
    marker = '"product_code"'
    idx = 0
    text_len = len(joined)
    by_code: dict[str, dict[str, Any]] = {}

    while idx < text_len:
        pos = joined.find(marker, idx)
        if pos == -1:
            break

        depth = 0
        found = None
        end_pos = pos + len(marker)
        scan_limit = max(0, pos - 2200)

        for i in range(pos, scan_limit - 1, -1):
            ch = joined[i]
            if ch == "}":
                depth += 1
            elif ch == "{":
                if depth == 0:
                    try:
                        obj, end_idx = decoder.raw_decode(joined, i)
                        if isinstance(obj, dict) and obj.get("product_code") and obj.get("last_price"):
                            found = obj
                            end_pos = end_idx
                            break
                    except ValueError:
                        pass
                else:
                    depth -= 1

        idx = max(end_pos, pos + len(marker))
        if not found:
            continue

        code = re.sub(r"[^\d]", "", str(found.get("product_code") or ""))
        if not code:
            continue

        # 온라인 전용 상품 제외
        if found.get("is_online_only") is True or found.get("source_type") == "online":
            continue

        last_price = int(round(float(found.get("last_price") or 0)))
        if last_price <= 0:
            continue

        orig_price = int(round(float(found.get("original_price") or last_price)))
        disc_price = int(round(float(found.get("discount_price") or max(0, orig_price - last_price))))
        raw_img = str(found.get("image_url") or "")
        prod_img = str(found.get("product_image_url") or "")
        price_tag_url = raw_img if "price-tags" in raw_img else ""
        is_verified_store = found.get("source_type") == "store" or bool(price_tag_url)

        updated_raw = str(found.get("updated_at") or found.get("sale_start_date") or "")
        updated_date = updated_raw[:10] if len(updated_raw) >= 10 else ""
        sale_end = str(found.get("sale_end_date") or "")[:10]
        wc_id = str(found.get("id") or "")
        detail_url = f"https://weeklycoco.kr/product/{wc_id}" if wc_id else WEEKLYCOCO_URL

        entry = {
            "product_code": code,
            "name": str(found.get("name") or "").strip(),
            "store_price": last_price,
            "original_price": max(orig_price, last_price),
            "discount_price": disc_price,
            "sale_end_date": sale_end,
            "updated_date": updated_date,
            "source_type": str(found.get("source_type") or ("store_tag" if price_tag_url else "catalog")),
            "is_verified_store": is_verified_store,
            "price_tag_url": price_tag_url,
            "product_image_url": prod_img or raw_img,
            "detail_url": detail_url,
            "category_raw": str(found.get("category") or ""),
            "_richness": len(found) + (10 if found.get("source_type") == "store" else 0),
        }

        prev = by_code.get(code)
        if prev is None or entry["_richness"] > prev["_richness"]:
            by_code[code] = entry

    return by_code


class OfflinePriceClient:
    """주간코코 오프라인 매장가 캐시 및 매칭 클라이언트."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._cache: dict[str, dict[str, Any]] = {}
        self._fetched_at: float = 0.0
        self._ttl_sec: float = 1800.0  # 30분 캐시

    def get_store_price_map(self, force_refresh: bool = False, timeout: float = 12.0) -> dict[str, dict[str, Any]]:
        with self._lock:
            now = time.monotonic()
            if not force_refresh and self._cache and (now - self._fetched_at) < self._ttl_sec:
                return self._cache

        try:
            resp = requests.get(WEEKLYCOCO_URL, headers=HEADERS, timeout=timeout)
            if resp.status_code == 200:
                html_text = resp.content.decode("utf-8", errors="replace")
                parsed = parse_weeklycoco_html(html_text)
                if parsed:
                    with self._lock:
                        self._cache = parsed
                        self._fetched_at = time.monotonic()
                    return parsed
        except requests.RequestException:
            pass

        with self._lock:
            return dict(self._cache)

    def get_store_only_items(
        self,
        existing_codes: set[str],
        max_extra: int = 160,
        store_map: dict[str, dict[str, Any]] | None = None,
    ) -> list[dict[str, Any]]:
        """실제 오프라인 매장 가격표가 확인된 상품 중 신선·부피 통과 리셀 가능 품목을 대량 추출."""
        smap = store_map if store_map is not None else self.get_store_price_map()
        extras: list[dict[str, Any]] = []

        # 실제 매장 제보 가격표(is_verified_store) 우선 수집
        candidates = [
            v
            for code, v in smap.items()
            if code not in existing_codes
            and v.get("is_verified_store")
            and v.get("store_price", 0) >= 5000
            and v.get("name")
        ]
        # 최신 매장 제보(source_type == 'store') + 할인율·할인액 높은 순 정렬
        candidates.sort(
            key=lambda x: (
                1 if x.get("source_type") == "store" else 0,
                1 if x.get("discount_price", 0) > 0 else 0,
                (x["discount_price"] / x["original_price"]) if x.get("original_price") else 0.0,
                x.get("discount_price", 0),
                x.get("updated_date", ""),
            ),
            reverse=True,
        )

        for v in candidates:
            if len(extras) >= max_extra:
                break
            code = v["product_code"]
            name = v["name"]
            inferred_cat = infer_category(name)
            dec = evaluate_product_eligibility(
                name=name,
                category=inferred_cat,
                subcategory=v.get("category_raw", ""),
                storage_type="ambient",
            )
            if not dec.allowed:
                continue

            desc = "주간코코 실제 오프라인 매장 가격표"
            if v.get("discount_price", 0) > 0:
                desc += f" (-{v['discount_price']:,}원 할인"
                if v.get("sale_end_date"):
                    desc += f", ~{v['sale_end_date']}"
                desc += ")"
            extras.append(
                {
                    "costco_code": f"COSTCO-{code}",
                    "name": name,
                    "brand": infer_brand(name),
                    "category": inferred_cat,
                    "subcategory": "오프라인매장전용",
                    "storage_type": "ambient",
                    "source_type": "costco_offline_live",
                    "costco_price": v["store_price"],
                    "costco_regular_price": v["original_price"],
                    "costco_discount": v["discount_price"],
                    "costco_offline_price": v["store_price"],
                    "offline_price_source": "weeklycoco_store",
                    "offline_price_date": v.get("updated_date", ""),
                    "offline_price_tag_url": v.get("price_tag_url", ""),
                    "offline_source_url": v.get("detail_url", WEEKLYCOCO_URL),
                    "is_on_sale": v["discount_price"] > 0,
                    "costco_url": v.get("detail_url", ""),
                    "image_url": v.get("product_image_url", ""),
                    "description": desc,
                }
            )
        return extras


def enrich_item_with_offline_price(
    item: dict[str, Any],
    store_map: dict[str, dict[str, Any]],
) -> dict[str, Any]:
    """코스트코 온라인 상품에 실제 오프라인 매장 제보가(상품번호 정확 일치) 결합."""
    if not store_map or item.get("offline_price_source") == "weeklycoco_store":
        return item

    raw_code = str(item.get("costco_code") or "")
    numeric_code = re.sub(r"[^\d]", "", raw_code)
    if not numeric_code or numeric_code not in store_map:
        return item

    info = store_map[numeric_code]
    store_price = int(info.get("store_price") or 0)
    online_price = int(item.get("costco_price") or 0)

    # 안전장치: 실제 매장 가격표(is_verified_store)이면서, 오래된 비싼 과거가 아닌 경우만 적용
    # (오프라인 매장가는 통상 온라인 배송비포함가 이하이므로 store_price <= online_price 검증)
    if store_price <= 0 or not info.get("is_verified_store"):
        return item
    if online_price > 0 and store_price > online_price:
        return item

    enriched = dict(item)
    enriched["costco_offline_price"] = store_price
    enriched["offline_price_source"] = "weeklycoco_store"
    enriched["offline_price_date"] = info.get("updated_date", "")
    enriched["offline_price_tag_url"] = info.get("price_tag_url", "")
    enriched["offline_source_url"] = info.get("detail_url", WEEKLYCOCO_URL)
    return enriched


_SHARED_OFFLINE_CLIENT = OfflinePriceClient()


def get_offline_price_client() -> OfflinePriceClient:
    return _SHARED_OFFLINE_CLIENT
