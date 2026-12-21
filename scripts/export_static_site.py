#!/usr/bin/env python3
"""GitHub Pages(docs/) 정적 PWA 빌드 & 병렬 코스트코·네이버·당근 실시간 스냅샷 생성 스크립트."""

from __future__ import annotations

import argparse
import json
import shutil
import sys
import threading
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from backend.compliance import evaluate_legal_compliance  # noqa: E402
from backend.config import DEFAULT_SETTINGS, FRONTEND_DIR  # noqa: E402
from backend.costco_sources import fetch_costco_online_live  # noqa: E402
from backend.daangn_client import DaangnMarketClient  # noqa: E402
from backend.db import Database, utc_now_iso  # noqa: E402
from backend.demand import compute_liquidity_metrics  # noqa: E402
from backend.filters import evaluate_product_eligibility  # noqa: E402
from backend.margin import calculate_margin  # noqa: E402
from backend.naver_client import NaverShoppingClient, NaverWebScraper  # noqa: E402
from backend.offline_price_client import enrich_item_with_offline_price, get_offline_price_client  # noqa: E402
from backend.sync_service import SyncService  # noqa: E402

DOCS_DIR = ROOT / "docs"
SNAPSHOT_PATH = DOCS_DIR / "data" / "snapshot.json"


def copy_frontend_to_docs() -> None:
    """frontend/ 정적 PWA 자산을 docs/로 복사."""
    DOCS_DIR.mkdir(parents=True, exist_ok=True)
    for item in FRONTEND_DIR.iterdir():
        dest = DOCS_DIR / item.name
        if item.is_dir():
            if dest.exists():
                shutil.rmtree(dest)
            shutil.copytree(item, dest)
        else:
            shutil.copy2(item, dest)
    (DOCS_DIR / ".nojekyll").write_text("", encoding="utf-8")


def load_existing_snapshot_products() -> list[dict[str, Any]]:
    if not SNAPSHOT_PATH.is_file():
        return []
    try:
        data = json.loads(SNAPSHOT_PATH.read_text(encoding="utf-8"))
        return list(data.get("products") or [])
    except Exception:
        return []


def _evaluate_one_item(
    idx: int,
    raw: dict[str, Any],
    settings: dict[str, Any],
    thread_local: threading.local,
    prev_rec: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """스레드별 독립 세션으로 코스트코 상품 1건에 대해 필터링·법령·네이버 실구매가·당근 새상품 파싱."""
    if not hasattr(thread_local, "naver"):
        scraper = NaverWebScraper()
        scraper._min_interval_sec = 0.15
        naver = NaverShoppingClient(fetch_mode="web_direct", exclude_oversea=True)
        naver.scraper = scraper
        thread_local.naver = naver
        daangn = DaangnMarketClient()
        daangn._min_interval_sec = 0.18
        thread_local.daangn = daangn

    naver: NaverShoppingClient = thread_local.naver
    daangn: DaangnMarketClient = thread_local.daangn

    dec = evaluate_product_eligibility(
        name=raw["name"],
        category=raw.get("category", ""),
        subcategory=raw.get("subcategory", ""),
        storage_type=raw.get("storage_type", "ambient"),
        weight_kg=raw.get("weight_kg"),
        dimension_sum_cm=raw.get("dimension_sum_cm"),
        description=raw.get("description", ""),
        costco_url=raw.get("costco_url", ""),
        is_tire=bool(raw.get("is_tire", False)),
        settings=settings,
    )
    compliance = evaluate_legal_compliance(
        name=raw["name"],
        category=raw.get("category", ""),
        subcategory=raw.get("subcategory", ""),
        costco_url=raw.get("costco_url", ""),
        description=raw.get("description", ""),
    )

    rec: dict[str, Any] = {
        "id": idx,
        "costco_code": raw.get("costco_code", f"LIVE-{idx}"),
        "name": raw["name"],
        "brand": raw.get("brand", ""),
        "category": raw.get("category", "기타"),
        "subcategory": raw.get("subcategory", ""),
        "storage_type": raw.get("storage_type", "ambient"),
        "source_type": raw.get("source_type", "costco_online_live"),
        "costco_price": int(raw["costco_price"]),
        "costco_regular_price": int(raw.get("costco_regular_price") or raw["costco_price"]),
        "costco_discount": int(raw.get("costco_discount") or 0),
        "costco_offline_price": raw.get("costco_offline_price"),
        "offline_price_source": raw.get("offline_price_source", ""),
        "offline_price_date": raw.get("offline_price_date", ""),
        "offline_price_tag_url": raw.get("offline_price_tag_url", ""),
        "offline_source_url": raw.get("offline_source_url", ""),
        "costco_url": raw.get("costco_url", ""),
        "image_url": raw.get("image_url", ""),
        "weight_kg": dec.specs.weight_kg,
        "dimension_sum_cm": dec.specs.dimension_sum_cm,
        "description": raw.get("description", ""),
        "is_on_sale": bool(raw.get("is_on_sale")),
        "filter_status": dec.status,
        "filter_category": dec.category_code,
        "exclude_reason": dec.reason,
        **compliance.to_dict(),
        "is_watched": False,
    }

    if not dec.allowed:
        rec.update(
            {
                "naver_lowest_price": 0,
                "naver_median_price": 0,
                "naver_match_confidence": 0.0,
                "naver_matched_title": "",
                "naver_matched_mall": "",
                "naver_matched_url": "",
                "naver_matched_image": "",
                "naver_top_matches": [],
                "naver_source": "none",
                "daangn_listing_count": 0,
                "daangn_excluded_used_count": 0,
                "daangn_min_price": 0,
                "daangn_median_price": 0,
                "daangn_avg_price": 0,
                "daangn_top_listings": [],
                "daangn_search_url": "",
                **compute_liquidity_metrics(),
                "sale_price_source": "none",
                "expected_sale_price": 0,
                "net_profit": 0,
                "net_margin_rate": 0.0,
                "gross_spread": 0,
                "grade": "C",
                "deal_score": 0.0,
            }
        )
        return rec

    matched = naver.match_product(
        costco_name=rec["name"],
        costco_brand=rec["brand"],
        costco_price=rec["costco_price"],
        allow_live=True,
    )
    if not matched["matched"]:
        prev_src = prev_rec or raw
        if prev_src.get("naver_lowest_price"):
            rec["naver_lowest_price"] = int(prev_src["naver_lowest_price"])
            rec["naver_median_price"] = int(prev_src.get("naver_median_price") or prev_src["naver_lowest_price"])
            rec["naver_match_confidence"] = float(prev_src.get("naver_match_confidence") or 70.0)
            rec["naver_matched_title"] = prev_src.get("naver_matched_title", "")
            rec["naver_matched_mall"] = prev_src.get("naver_matched_mall", "")
            rec["naver_matched_url"] = prev_src.get("naver_matched_url", matched["search_url"])
            rec["naver_matched_image"] = prev_src.get("naver_matched_image", "")
            rec["naver_top_matches"] = prev_src.get("naver_top_matches", [])
            rec["naver_source"] = prev_src.get("naver_source", "naver_web_live")
        else:
            rec["naver_lowest_price"] = int(matched["naver_lowest_price"] or 0)
            rec["naver_median_price"] = int(matched["naver_median_price"] or 0)
            rec["naver_match_confidence"] = float(matched["match_confidence"] or 0.0)
            rec["naver_matched_title"] = matched["matched_title"]
            rec["naver_matched_mall"] = matched["matched_mall"]
            rec["naver_matched_url"] = matched["matched_url"]
            rec["naver_matched_image"] = matched["matched_image"]
            rec["naver_top_matches"] = matched["top_matches"]
            rec["naver_source"] = matched["naver_source"]
    else:
        rec["naver_lowest_price"] = int(matched["naver_lowest_price"] or 0)
        rec["naver_median_price"] = int(matched["naver_median_price"] or 0)
        rec["naver_match_confidence"] = float(matched["match_confidence"] or 0.0)
        rec["naver_matched_title"] = matched["matched_title"]
        rec["naver_matched_mall"] = matched["matched_mall"]
        rec["naver_matched_url"] = matched["matched_url"]
        rec["naver_matched_image"] = matched["matched_image"]
        rec["naver_top_matches"] = matched["top_matches"]
        rec["naver_source"] = matched["naver_source"]

    if not rec["image_url"] and rec["naver_matched_image"]:
        rec["image_url"] = rec["naver_matched_image"]

    # 통과한 실제 매장가 상품 전체에 대해 당근 실거래가·거래량 직접 파싱
    # 클라우드 러너 IP에서 당근 HTTP가 차단/실패(daangn_fetch_ok=False)된 경우에는 기존 유효 당근 시세 보존!
    daangn_res = daangn.match_product(
        costco_name=rec["name"],
        costco_brand=rec["brand"],
        costco_price=int(rec["costco_offline_price"] or rec["costco_price"]),
        allow_live=True,
    )
    prev_src = prev_rec or raw
    has_prev_daangn = int(prev_src.get("daangn_listing_count") or 0) > 0 or int(prev_src.get("daangn_total_listings") or 0) > 0
    if not daangn_res.get("daangn_fetch_ok", True) and has_prev_daangn:
        rec["daangn_listing_count"] = int(prev_src.get("daangn_listing_count") or 0)
        rec["daangn_excluded_used_count"] = int(prev_src.get("daangn_excluded_used_count") or 0)
        rec["daangn_min_price"] = int(prev_src.get("daangn_min_price") or 0)
        rec["daangn_median_price"] = int(prev_src.get("daangn_median_price") or 0)
        rec["daangn_avg_price"] = int(prev_src.get("daangn_avg_price") or 0)
        rec["daangn_top_listings"] = prev_src.get("daangn_top_listings") or []
        rec["daangn_search_url"] = prev_src.get("daangn_search_url") or daangn_res["daangn_search_url"]
        d_total_listings = int(prev_src.get("daangn_total_listings") or 0)
        d_recent_14d = int(prev_src.get("daangn_recent_14d_count") or 0)
        d_new_count = int(rec["daangn_listing_count"])
    else:
        rec["daangn_listing_count"] = daangn_res["daangn_listing_count"]
        rec["daangn_excluded_used_count"] = daangn_res.get("daangn_excluded_used_count", 0)
        rec["daangn_min_price"] = daangn_res["daangn_min_price"]
        rec["daangn_median_price"] = daangn_res["daangn_median_price"]
        rec["daangn_avg_price"] = daangn_res["daangn_avg_price"]
        rec["daangn_top_listings"] = daangn_res["daangn_top_listings"]
        rec["daangn_search_url"] = daangn_res["daangn_search_url"]
        d_total_listings = int(daangn_res.get("daangn_total_listings") or 0)
        d_recent_14d = int(daangn_res.get("daangn_recent_14d_count") or 0)
        d_new_count = int(daangn_res.get("daangn_listing_count") or 0)

    n_purchase = int(matched.get("naver_purchase_count") or prev_src.get("naver_purchase_count") or 0)
    n_review = int(matched.get("naver_review_count") or prev_src.get("naver_review_count") or 0)
    n_keep = int(matched.get("naver_keep_count") or prev_src.get("naver_keep_count") or 0)
    n_sellers = int(matched.get("naver_seller_count") or (len(rec.get("naver_top_matches") or [])))

    liq = compute_liquidity_metrics(
        naver_purchase_count=n_purchase,
        naver_review_count=n_review,
        naver_keep_count=n_keep,
        naver_seller_count=n_sellers,
        daangn_total_listings=d_total_listings,
        daangn_recent_14d_count=d_recent_14d,
        daangn_new_listing_count=d_new_count,
    )
    rec.update(liq)

    margin = calculate_margin(
        costco_online_price=rec["costco_price"],
        naver_lowest_price=rec["naver_lowest_price"],
        costco_offline_price=rec["costco_offline_price"],
        match_confidence=rec["naver_match_confidence"],
        daangn_median_price=rec["daangn_median_price"],
        daangn_min_price=rec["daangn_min_price"],
        daangn_listing_count=rec["daangn_listing_count"],
        settings=settings,
    )
    rec.update(
        {
            "sale_price_source": margin["sale_price_source"],
            "expected_sale_price": margin["expected_sale_price"],
            "net_profit": margin["net_profit"],
            "net_margin_rate": margin["net_margin_rate"],
            "gross_spread": margin["gross_spread"],
            "grade": margin["grade"],
            "deal_score": margin["deal_score"],
        }
    )
    return rec


def build_live_snapshot(max_items: int = 260, workers: int = 6) -> dict[str, Any]:
    """병렬 워커로 코스트코 260개+ 수집 → 네이버 실구매가 → 당근 새상품 실매물 파싱."""
    started_at = utc_now_iso()
    settings = dict(DEFAULT_SETTINGS)
    settings["costco_fetch_count"] = max_items

    prev_items = load_existing_snapshot_products()
    prev_by_code: dict[str, dict[str, Any]] = {
        str(p.get("costco_code")): p for p in prev_items if p.get("costco_code")
    }

    live_res = fetch_costco_online_live(max_items=max_items)
    raw_items: list[dict[str, Any]] = []
    source_note = live_res.get("message", "")
    source_label = "costco_live_web"

    if live_res.get("ok") and live_res.get("items"):
        raw_items = live_res["items"]
        # 주간코코 실제 오프라인 매장 가격표 결합 + 매장 전용 특가 추가
        off_cli = get_offline_price_client()
        store_map = off_cli.get_store_price_map(force_refresh=True)
        if store_map:
            enriched_online = [enrich_item_with_offline_price(it, store_map) for it in raw_items]
            # 실제 매장가 매칭된 항목 + 자동제외 검수용 신선/부피 항목 유지 (매장추정 미사용)
            verified_online = [it for it in enriched_online if it.get("costco_offline_price")]
            excluded_audit = [
                it
                for it in enriched_online
                if not it.get("costco_offline_price")
                and not evaluate_product_eligibility(
                    name=it["name"],
                    category=it.get("category", ""),
                    subcategory=it.get("subcategory", ""),
                    storage_type=it.get("storage_type", "ambient"),
                    weight_kg=it.get("weight_kg"),
                    dimension_sum_cm=it.get("dimension_sum_cm"),
                    description=it.get("description", ""),
                    costco_url=it.get("costco_url", ""),
                    is_tire=bool(it.get("is_tire", False)),
                    settings=settings,
                ).allowed
            ]
            existing_nums = {str(it.get("costco_code", "")).replace("COSTCO-", "") for it in verified_online}
            extras = off_cli.get_store_only_items(existing_codes=existing_nums, max_extra=180, store_map=store_map)
            raw_items = verified_online + extras + excluded_audit[:40]
            source_note += f" + 실제 매장가 확인 {len(verified_online) + len(extras)}건 (온라인매칭 {len(verified_online)} + 매장전용 {len(extras)})"
            print(
                f"🏷️ 주간코코 오프라인 매장 가격표 {len(store_map)}개 로드 → "
                f"온라인매칭 {len(verified_online)}건 + 매장전용 통과 {len(extras)}건 = 실제 매장가 {len(verified_online) + len(extras)}건"
            )
    else:
        if prev_items:
            raw_items = prev_items
            source_label = "naver_refresh_preserved_costco"
            source_note = (
                f"코스트코 직접접근 일시제한({live_res.get('status')}) → 기존 {len(prev_items)}개 상품의 네이버·당근 시세만 갱신"
            )
        else:
            raise RuntimeError(f"코스트코 실시간 수집 실패 및 기존 스냅샷 없음: {source_note}")

    print(f"코스트코 수집 완료: {len(raw_items)}개 → 병렬({workers}워커) 필터링·네이버·당근 파싱 시작...")
    thread_local = threading.local()
    results_by_idx: dict[int, dict[str, Any]] = {}
    done_cnt = 0
    allowed_cnt = 0
    excluded_cnt = 0
    matched_cnt = 0
    daangn_matched_cnt = 0
    profitable_cnt = 0

    with ThreadPoolExecutor(max_workers=max(1, workers)) as executor:
        futures = {
            executor.submit(
                _evaluate_one_item,
                idx,
                raw,
                settings,
                thread_local,
                prev_by_code.get(str(raw.get("costco_code") or "")),
            ): idx
            for idx, raw in enumerate(raw_items, start=1)
        }
        for fut in as_completed(futures):
            rec = fut.result()
            results_by_idx[rec["id"]] = rec
            done_cnt += 1
            if rec["filter_status"] == "allowed":
                allowed_cnt += 1
                if rec["naver_lowest_price"] > 0:
                    matched_cnt += 1
                if rec["daangn_listing_count"] > 0:
                    daangn_matched_cnt += 1
                if rec["net_profit"] > 0:
                    profitable_cnt += 1
            else:
                excluded_cnt += 1

            if done_cnt % 40 == 0 or done_cnt == len(raw_items):
                print(
                    f"  진행: {done_cnt}/{len(raw_items)} "
                    f"(통과 {allowed_cnt}, 플러스마진 {profitable_cnt}, 당근새상품 {daangn_matched_cnt}, 제외 {excluded_cnt})"
                )

    products = [results_by_idx[i] for i in sorted(results_by_idx.keys())]
    finished_at = utc_now_iso()
    summary_msg = (
        f"{source_note} | 총 {len(products)}개: 통과 {allowed_cnt}개"
        f"(플러스마진 {profitable_cnt}개 · 당근새상품 {daangn_matched_cnt}개) / 제외 {excluded_cnt}개"
    )

    prev_logs = []
    if SNAPSHOT_PATH.is_file():
        try:
            prev_logs = list(json.loads(SNAPSHOT_PATH.read_text(encoding="utf-8")).get("sync_logs") or [])
        except Exception:
            prev_logs = []

    new_log = {
        "source": source_label,
        "status": "success",
        "total_fetched": len(products),
        "allowed_count": allowed_cnt,
        "excluded_count": excluded_cnt,
        "matched_count": matched_cnt,
        "message": summary_msg,
        "started_at": started_at,
        "finished_at": finished_at,
    }

    return {
        "generated_at": finished_at,
        "default_settings": {
            k: v
            for k, v in DEFAULT_SETTINGS.items()
            if k not in ("naver_client_id", "naver_client_secret")
        },
        "products": products,
        "sync_logs": [new_log, *prev_logs[:9]],
    }


def build_snapshot_from_db() -> dict[str, Any]:
    db = Database()
    SyncService(db).ensure_seeded()
    products = db.list_products(filter_status="all", sort="profit_desc", limit=500)
    logs = db.list_sync_logs(limit=10)
    return {
        "generated_at": utc_now_iso(),
        "default_settings": {
            k: v
            for k, v in DEFAULT_SETTINGS.items()
            if k not in ("naver_client_id", "naver_client_secret")
        },
        "products": products,
        "sync_logs": logs,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="GitHub Pages 정적 사이트(docs/) 및 실시간 스냅샷 빌드")
    parser.add_argument("--live", action="store_true", help="실시간 코스트코·네이버·당근 병렬 파싱 실행")
    parser.add_argument("--max-items", type=int, default=260, help="코스트코 수집 최대 상품 수 (기본: 260)")
    parser.add_argument("--workers", type=int, default=6, help="병렬 파싱 워커 수 (기본: 6)")
    args = parser.parse_args()

    copy_frontend_to_docs()
    snapshot = (
        build_live_snapshot(max_items=args.max_items, workers=args.workers)
        if args.live
        else build_snapshot_from_db()
    )
    SNAPSHOT_PATH.parent.mkdir(parents=True, exist_ok=True)
    SNAPSHOT_PATH.write_text(json.dumps(snapshot, ensure_ascii=False, indent=None), encoding="utf-8")

    prods = snapshot["products"]
    allowed = [p for p in prods if p["filter_status"] == "allowed"]
    prof = [p for p in allowed if p["net_profit"] > 0]
    excl = [p for p in prods if p["filter_status"] == "excluded"]
    daangn_cnt = sum(1 for p in allowed if p.get("daangn_listing_count", 0) > 0)
    print(
        f"✅ docs/ 빌드 완료! 총 {len(prods)}개 | 통과 {len(allowed)}개 "
        f"(플러스마진 {len(prof)}개 · 당근새상품 {daangn_cnt}개) | 제외 {len(excl)}개"
    )


if __name__ == "__main__":
    main()
