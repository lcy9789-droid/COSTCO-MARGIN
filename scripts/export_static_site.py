#!/usr/bin/env python3
"""GitHub Pages(docs/) 정적 PWA 빌드 & 코스트코·네이버 실시간 스냅샷 생성 스크립트."""

from __future__ import annotations

import argparse
import json
import shutil
import sys
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from backend.compliance import evaluate_legal_compliance  # noqa: E402
from backend.config import DEFAULT_SETTINGS, FRONTEND_DIR  # noqa: E402
from backend.costco_sources import fetch_costco_online_live  # noqa: E402
from backend.daangn_client import get_daangn_client  # noqa: E402
from backend.db import Database, utc_now_iso  # noqa: E402
from backend.filters import evaluate_product_eligibility  # noqa: E402
from backend.margin import calculate_margin  # noqa: E402
from backend.naver_client import NaverShoppingClient  # noqa: E402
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
    # GitHub Pages가 정적 파일을 그대로 서빙하도록 .nojekyll 생성
    (DOCS_DIR / ".nojekyll").write_text("", encoding="utf-8")


def load_existing_snapshot_products() -> list[dict[str, Any]]:
    if not SNAPSHOT_PATH.is_file():
        return []
    try:
        data = json.loads(SNAPSHOT_PATH.read_text(encoding="utf-8"))
        return list(data.get("products") or [])
    except Exception:
        return []


def build_live_snapshot(max_items: int = 120) -> dict[str, Any]:
    """코스트코 실시간 수집 → 필터링 → 네이버 웹 직접 파싱으로 최신 스냅샷 생성."""
    started_at = utc_now_iso()
    settings = dict(DEFAULT_SETTINGS)
    settings["costco_fetch_count"] = max_items
    naver = NaverShoppingClient(fetch_mode="web_direct", exclude_oversea=True)

    live_res = fetch_costco_online_live(max_items=max_items)
    raw_items: list[dict[str, Any]] = []
    source_note = live_res.get("message", "")
    source_label = "costco_live_web"

    if live_res.get("ok") and live_res.get("items"):
        raw_items = live_res["items"]
    else:
        # 해외 CI 러너 등에서 코스트코 접근이 제한되면 기존 스냅샷 상품 목록을 보존해 네이버 최저가만 갱신
        prev_items = load_existing_snapshot_products()
        if prev_items:
            raw_items = prev_items
            source_label = "naver_refresh_preserved_costco"
            source_note = (
                f"코스트코 직접접근 일시제한({live_res.get('status')}) → 기존 {len(prev_items)}개 상품의 네이버 최저가만 실시간 갱신"
            )
        else:
            raise RuntimeError(f"코스트코 실시간 수집 실패 및 기존 스냅샷 없음: {source_note}")

    products: list[dict[str, Any]] = []
    allowed_cnt = 0
    excluded_cnt = 0
    matched_cnt = 0
    daangn_matched_cnt = 0
    profitable_cnt = 0
    daangn_client = get_daangn_client()

    for idx, raw in enumerate(raw_items, start=1):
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

        if dec.allowed:
            allowed_cnt += 1
            matched = naver.match_product(
                costco_name=rec["name"],
                costco_brand=rec["brand"],
                costco_price=rec["costco_price"],
                allow_live=True,
            )
            if not matched["matched"] and raw.get("naver_lowest_price"):
                rec["naver_lowest_price"] = int(raw["naver_lowest_price"])
                rec["naver_median_price"] = int(raw.get("naver_median_price") or raw["naver_lowest_price"])
                rec["naver_match_confidence"] = float(raw.get("naver_match_confidence") or 70.0)
                rec["naver_matched_title"] = raw.get("naver_matched_title", "")
                rec["naver_matched_mall"] = raw.get("naver_matched_mall", "")
                rec["naver_matched_url"] = raw.get("naver_matched_url", matched["search_url"])
                rec["naver_matched_image"] = raw.get("naver_matched_image", "")
                rec["naver_top_matches"] = raw.get("naver_top_matches", [])
                rec["naver_source"] = raw.get("naver_source", "naver_web_live")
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
            if rec["naver_lowest_price"] > 0:
                matched_cnt += 1

            # 당근마켓 실매물 시세 파싱 (네이버 최저가가 코스트코가보다 높아 마진 여지가 있는 상품만 정밀 조회)
            should_daangn = rec["naver_lowest_price"] > rec["costco_price"]
            daangn_res = daangn_client.match_product(
                costco_name=rec["name"],
                costco_brand=rec["brand"],
                costco_price=rec["costco_price"],
                allow_live=should_daangn,
            )
            if not daangn_res["found"] and raw.get("daangn_median_price"):
                rec["daangn_listing_count"] = int(raw.get("daangn_listing_count") or 0)
                rec["daangn_excluded_used_count"] = int(raw.get("daangn_excluded_used_count") or 0)
                rec["daangn_min_price"] = int(raw.get("daangn_min_price") or 0)
                rec["daangn_median_price"] = int(raw.get("daangn_median_price") or 0)
                rec["daangn_avg_price"] = int(raw.get("daangn_avg_price") or 0)
                rec["daangn_top_listings"] = raw.get("daangn_top_listings", [])
                rec["daangn_search_url"] = raw.get("daangn_search_url", daangn_res["daangn_search_url"])
            else:
                rec["daangn_listing_count"] = daangn_res["daangn_listing_count"]
                rec["daangn_excluded_used_count"] = daangn_res.get("daangn_excluded_used_count", 0)
                rec["daangn_min_price"] = daangn_res["daangn_min_price"]
                rec["daangn_median_price"] = daangn_res["daangn_median_price"]
                rec["daangn_avg_price"] = daangn_res["daangn_avg_price"]
                rec["daangn_top_listings"] = daangn_res["daangn_top_listings"]
                rec["daangn_search_url"] = daangn_res["daangn_search_url"]

            if rec["daangn_listing_count"] > 0:
                daangn_matched_cnt += 1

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
            if rec["net_profit"] > 0:
                profitable_cnt += 1
        else:
            excluded_cnt += 1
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
                    "sale_price_source": "none",
                    "expected_sale_price": 0,
                    "net_profit": 0,
                    "net_margin_rate": 0.0,
                    "gross_spread": 0,
                    "grade": "C",
                    "deal_score": 0.0,
                }
            )
        products.append(rec)
        if idx % 20 == 0:
            print(
                f"  진행: {idx}/{len(raw_items)} (통과 {allowed_cnt}, 당근실매물 {daangn_matched_cnt}, 플러스마진 {profitable_cnt}, 제외 {excluded_cnt})"
            )

    finished_at = utc_now_iso()
    summary_msg = (
        f"{source_note} | 총 {len(products)}개: 통과 {allowed_cnt}개(당근실매물 {daangn_matched_cnt}개 · 플러스마진 {profitable_cnt}개) / 제외 {excluded_cnt}개"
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
    """현재 로컬 SQLite DB의 데이터를 그대로 docs/data/snapshot.json으로 내보내기."""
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
    parser.add_argument("--live", action="store_true", help="실시간 코스트코·네이버 직접 파싱 실행")
    parser.add_argument("--max-items", type=int, default=120, help="코스트코 수집 최대 상품 수 (기본: 120)")
    args = parser.parse_args()

    copy_frontend_to_docs()
    snapshot = build_live_snapshot(max_items=args.max_items) if args.live else build_snapshot_from_db()
    SNAPSHOT_PATH.parent.mkdir(parents=True, exist_ok=True)
    SNAPSHOT_PATH.write_text(json.dumps(snapshot, ensure_ascii=False, indent=None), encoding="utf-8")

    prods = snapshot["products"]
    allowed = [p for p in prods if p["filter_status"] == "allowed"]
    prof = [p for p in allowed if p["net_profit"] > 0]
    excl = [p for p in prods if p["filter_status"] == "excluded"]
    print(
        f"✅ docs/ 빌드 완료! 총 {len(prods)}개 | 통과 {len(allowed)}개 (플러스마진 {len(prof)}개) | 제외 {len(excl)}개"
    )


if __name__ == "__main__":
    main()
