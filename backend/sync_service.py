"""코스트코 실시간 수집 → 신선·부피 필터링 → 네이버 웹 직접 검색·파싱 → 마진 산출 + 자동 스케줄러."""

from __future__ import annotations

import hashlib
import json
import os
import threading
import time
from datetime import datetime, timedelta, timezone
from typing import Any

from .compliance import evaluate_legal_compliance
from .costco_sources import (
    SAMPLE_COSTCO_CATALOG,
    fetch_costco_online_live,
    infer_brand,
    infer_category,
    parse_bulk_costco_text,
)
from .daangn_client import get_daangn_client
from .db import Database, utc_now_iso
from .demand import compute_liquidity_metrics
from .filters import evaluate_product_eligibility
from .margin import calculate_margin
from .naver_client import NaverShoppingClient
from .offline_price_client import enrich_item_with_offline_price, get_offline_price_client


class SyncService:
    def __init__(self, db: Database) -> None:
        self.db = db
        self._sync_lock = threading.Lock()
        self._status_lock = threading.Lock()
        self._stop_event = threading.Event()
        self._scheduler_thread: threading.Thread | None = None
        self._next_run_ts: float | None = None
        self._progress: dict[str, Any] = {
            "running": False,
            "stage": "idle",
            "mode": "",
            "current": 0,
            "total": 0,
            "allowed_so_far": 0,
            "excluded_so_far": 0,
            "matched_so_far": 0,
            "current_item_name": "",
            "message": "",
            "started_at": "",
            "finished_at": "",
            "last_result": None,
        }

    def _make_naver_client(self, settings: dict[str, Any]) -> NaverShoppingClient:
        return NaverShoppingClient(
            client_id=str(settings.get("naver_client_id", "")),
            client_secret=str(settings.get("naver_client_secret", "")),
            fetch_mode=str(settings.get("naver_fetch_mode", "web_direct") or "web_direct"),
            exclude_oversea=bool(settings.get("exclude_oversea_naver", True)),
        )

    def _set_progress(self, **kwargs: Any) -> None:
        with self._status_lock:
            self._progress.update(kwargs)

    def get_sync_status(self) -> dict[str, Any]:
        settings = self.db.get_settings()
        with self._status_lock:
            snap = dict(self._progress)
        next_iso = ""
        if self._next_run_ts and settings.get("auto_update_enabled", True):
            dt = datetime.fromtimestamp(self._next_run_ts, tz=timezone.utc).astimezone()
            next_iso = dt.isoformat(timespec="seconds")
        snap["auto_update_enabled"] = bool(settings.get("auto_update_enabled", True))
        snap["auto_update_interval_min"] = int(settings.get("auto_update_interval_min", 60) or 60)
        snap["next_auto_run_at"] = next_iso
        snap["live_product_count"] = self.db.count_live_products()
        return snap

    def ensure_seeded(self) -> None:
        """초기 DB가 비어 있으면 즉시 화면이 뜨도록 기본 시드 적재 (라이브 자동업데이트는 스케줄러가 즉시 덮어씀)."""
        if self.db.count_products() == 0:
            self.run_sync(source_mode="sample", allow_live_naver=False)

    # ---------- Background Auto-Update Scheduler ----------
    def start_auto_scheduler(self) -> None:
        if os.environ.get("COSTCO_APP_DISABLE_SCHEDULER") == "1":
            return
        if self._scheduler_thread and self._scheduler_thread.is_alive():
            return
        self._stop_event.clear()
        self._scheduler_thread = threading.Thread(
            target=self._scheduler_loop,
            name="costco-auto-updater",
            daemon=True,
        )
        self._scheduler_thread.start()

    def stop_auto_scheduler(self) -> None:
        self._stop_event.set()

    def _scheduler_loop(self) -> None:
        # 서버 기동 직후 2초 뒤, 실시간 코스트코 데이터가 아직 없으면 즉시 첫 자동 수집 실행!
        if self._stop_event.wait(2.0):
            return

        settings = self.db.get_settings()
        if settings.get("auto_update_enabled", True) and self.db.count_live_products() == 0:
            try:
                self.run_sync(source_mode="auto")
            except Exception:
                pass

        while not self._stop_event.is_set():
            settings = self.db.get_settings()
            interval_min = max(10, int(settings.get("auto_update_interval_min", 60) or 60))
            self._next_run_ts = time.time() + interval_min * 60

            # 15초 단위로 설정 변경 및 중지 여부 체크
            while time.time() < self._next_run_ts:
                if self._stop_event.wait(15.0):
                    return
                new_settings = self.db.get_settings()
                new_interval = max(10, int(new_settings.get("auto_update_interval_min", 60) or 60))
                if new_interval != interval_min:
                    interval_min = new_interval
                    self._next_run_ts = time.time() + interval_min * 60

            settings = self.db.get_settings()
            if settings.get("auto_update_enabled", True):
                try:
                    self.run_sync(source_mode="auto")
                except Exception:
                    pass

    def start_sync_async(self, source_mode: str = "auto") -> dict[str, Any]:
        """동기화를 백그라운드 스레드로 즉시 시작하고 상태 반환 (UI 블로킹 방지)."""
        with self._status_lock:
            if self._progress["running"]:
                return {
                    "ok": True,
                    "started": False,
                    "already_running": True,
                    "status": dict(self._progress),
                    "message": "이미 실시간 자동 업데이트가 진행 중입니다.",
                }
            self._progress.update(
                {
                    "running": True,
                    "stage": "fetching_costco",
                    "mode": source_mode,
                    "current": 0,
                    "total": 0,
                    "allowed_so_far": 0,
                    "excluded_so_far": 0,
                    "matched_so_far": 0,
                    "current_item_name": "",
                    "message": "코스트코 코리아 실시간 할인 상품을 불러오는 중...",
                    "started_at": utc_now_iso(),
                }
            )

        t = threading.Thread(
            target=self._run_sync_background_wrapper,
            args=(source_mode,),
            daemon=True,
        )
        t.start()
        return {
            "ok": True,
            "started": True,
            "already_running": False,
            "status": self.get_sync_status(),
            "message": "실시간 코스트코 + 네이버 자동 파싱을 시작했습니다.",
        }

    def _run_sync_background_wrapper(self, source_mode: str) -> None:
        try:
            self.run_sync(source_mode=source_mode)
        except Exception as exc:
            self._set_progress(
                running=False,
                stage="error",
                message=f"동기화 오류: {exc}",
                finished_at=utc_now_iso(),
            )

    def _process_and_save_item(
        self,
        raw: dict[str, Any],
        settings: dict[str, Any],
        naver: NaverShoppingClient,
        match_naver: bool = True,
        allow_live_naver: bool = True,
    ) -> dict[str, Any]:
        decision = evaluate_product_eligibility(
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

        record: dict[str, Any] = {
            **raw,
            "weight_kg": decision.specs.weight_kg,
            "dimension_sum_cm": decision.specs.dimension_sum_cm,
            "filter_status": decision.status,
            "filter_category": decision.category_code,
            "exclude_reason": decision.reason,
            **compliance.to_dict(),
        }

        if decision.allowed and match_naver:
            matched = naver.match_product(
                costco_name=raw["name"],
                costco_brand=raw.get("brand", ""),
                costco_price=int(raw["costco_price"]),
                sample_candidates=raw.get("sample_naver"),
                allow_live=allow_live_naver,
            )
            record["naver_lowest_price"] = matched["naver_lowest_price"]
            record["naver_median_price"] = matched["naver_median_price"]
            record["naver_match_confidence"] = matched["match_confidence"]
            record["naver_matched_title"] = matched["matched_title"]
            record["naver_matched_mall"] = matched["matched_mall"]
            record["naver_matched_url"] = matched["matched_url"]
            record["naver_matched_image"] = matched["matched_image"]
            record["naver_top_matches"] = matched["top_matches"]
            record["naver_source"] = matched["naver_source"]
            if not record.get("image_url") and matched.get("matched_image"):
                record["image_url"] = matched["matched_image"]

            # 당근마켓 실매물 시세 파싱 (실제 확인된 매장가 또는 기준가 대비 네이버 시세가 높은 후보 조회)
            costco_p = int(raw["costco_price"])
            naver_p = int(matched["naver_lowest_price"] or 0)
            eff_store_p = (
                int(raw["costco_offline_price"])
                if raw.get("costco_offline_price")
                else costco_p
            )
            should_fetch_daangn = (
                allow_live_naver
                and bool(settings.get("enable_daangn_fetch", True))
                and (naver_p > eff_store_p)
            )
            daangn_res = get_daangn_client().match_product(
                costco_name=raw["name"],
                costco_brand=raw.get("brand", ""),
                costco_price=costco_p,
                allow_live=should_fetch_daangn,
            )
            record["daangn_listing_count"] = daangn_res["daangn_listing_count"]
            record["daangn_excluded_used_count"] = daangn_res.get("daangn_excluded_used_count", 0)
            record["daangn_min_price"] = daangn_res["daangn_min_price"]
            record["daangn_median_price"] = daangn_res["daangn_median_price"]
            record["daangn_avg_price"] = daangn_res["daangn_avg_price"]
            record["daangn_top_listings"] = daangn_res["daangn_top_listings"]
            record["daangn_search_url"] = daangn_res["daangn_search_url"]

            liq = compute_liquidity_metrics(
                naver_purchase_count=int(matched.get("naver_purchase_count") or 0),
                naver_review_count=int(matched.get("naver_review_count") or 0),
                naver_keep_count=int(matched.get("naver_keep_count") or 0),
                naver_seller_count=int(matched.get("naver_seller_count") or 0),
                daangn_total_listings=int(daangn_res.get("daangn_total_listings") or 0),
                daangn_recent_14d_count=int(daangn_res.get("daangn_recent_14d_count") or 0),
                daangn_new_listing_count=int(daangn_res.get("daangn_listing_count") or 0),
            )
            record.update(liq)

            margin = calculate_margin(
                costco_online_price=costco_p,
                naver_lowest_price=naver_p,
                costco_offline_price=raw.get("costco_offline_price"),
                match_confidence=float(matched["match_confidence"]),
                daangn_median_price=int(daangn_res["daangn_median_price"] or 0),
                daangn_min_price=int(daangn_res["daangn_min_price"] or 0),
                daangn_listing_count=int(daangn_res["daangn_listing_count"] or 0),
                settings=settings,
            )
            record["sale_price_source"] = margin["sale_price_source"]
            record["expected_sale_price"] = margin["expected_sale_price"]
            record["net_profit"] = margin["net_profit"]
            record["net_margin_rate"] = margin["net_margin_rate"]
            record["gross_spread"] = margin["gross_spread"]
            record["grade"] = margin["grade"]
            record["deal_score"] = margin["deal_score"]
        else:
            record.setdefault("naver_lowest_price", 0)
            record.setdefault("naver_median_price", 0)
            record.setdefault("naver_match_confidence", 0.0)
            record.setdefault("naver_top_matches", [])
            record.setdefault("daangn_listing_count", 0)
            record.setdefault("daangn_excluded_used_count", 0)
            record.setdefault("daangn_min_price", 0)
            record.setdefault("daangn_median_price", 0)
            record.setdefault("daangn_avg_price", 0)
            record.setdefault("daangn_top_listings", [])
            record.setdefault("daangn_search_url", "")
            record.update(compute_liquidity_metrics())
            record["sale_price_source"] = "none"
            record["expected_sale_price"] = 0
            record["net_profit"] = 0
            record["net_margin_rate"] = 0.0
            record["gross_spread"] = 0
            record["grade"] = "C"
            record["deal_score"] = 0.0

        pid = self.db.upsert_product(record)
        return {
            "id": pid,
            "name": record["name"],
            "filter_status": record["filter_status"],
            "filter_category": record["filter_category"],
            "exclude_reason": record["exclude_reason"],
            "naver_lowest_price": record["naver_lowest_price"],
            "naver_source": record.get("naver_source", "none"),
            "net_profit": record["net_profit"],
            "grade": record["grade"],
        }

    def run_sync(self, source_mode: str = "auto", allow_live_naver: bool = True) -> dict[str, Any]:
        """코스트코 실시간 수집 + 네이버 직접 웹 파싱 동기화 실행."""
        with self._sync_lock:
            started_at = utc_now_iso()
            settings = self.db.get_settings()
            naver = self._make_naver_client(settings)
            fetch_count = max(12, min(360, int(settings.get("costco_fetch_count", 260) or 260)))

            self._set_progress(
                running=True,
                stage="fetching_costco",
                mode=source_mode,
                current=0,
                total=0,
                allowed_so_far=0,
                excluded_so_far=0,
                matched_so_far=0,
                current_item_name="",
                message="코스트코 코리아 실시간 상품 목록을 수집하는 중...",
                started_at=started_at,
            )

            try:
                # 네이버 최저가만 전체 재파싱 모드
                if source_mode == "refresh_naver":
                    existing = self.db.list_products(filter_status="allowed", limit=200)
                    total = len(existing)
                    self._set_progress(
                        stage="matching_naver",
                        total=total,
                        message=f"통과 상품 {total}개의 네이버 실시간 최저가를 직접 파싱 중...",
                    )
                    matched_cnt = 0
                    live_cnt = 0
                    for idx, prod in enumerate(existing, start=1):
                        self._set_progress(
                            current=idx,
                            current_item_name=prod["name"],
                            matched_so_far=matched_cnt,
                        )
                        sample_hint = None
                        for sc in SAMPLE_COSTCO_CATALOG:
                            if sc["costco_code"] == prod.get("costco_code"):
                                sample_hint = sc.get("sample_naver")
                                break
                        matched = naver.match_product(
                            costco_name=prod["name"],
                            costco_brand=prod.get("brand", ""),
                            costco_price=int(prod["costco_price"]),
                            sample_candidates=sample_hint,
                            allow_live=allow_live_naver,
                        )
                        if matched["matched"]:
                            matched_cnt += 1
                            if matched.get("naver_source") in ("naver_web_live", "naver_api_live"):
                                live_cnt += 1
                        margin = calculate_margin(
                            costco_online_price=int(prod["costco_price"]),
                            naver_lowest_price=int(matched["naver_lowest_price"]),
                            costco_offline_price=prod.get("costco_offline_price"),
                            match_confidence=float(matched["match_confidence"]),
                            daangn_median_price=int(prod.get("daangn_median_price") or 0),
                            daangn_min_price=int(prod.get("daangn_min_price") or 0),
                            daangn_listing_count=int(prod.get("daangn_listing_count") or 0),
                            settings=settings,
                        )
                        liq = compute_liquidity_metrics(
                            naver_purchase_count=int(matched.get("naver_purchase_count") or 0),
                            naver_review_count=int(matched.get("naver_review_count") or 0),
                            naver_keep_count=int(matched.get("naver_keep_count") or 0),
                            naver_seller_count=int(matched.get("naver_seller_count") or 0),
                            daangn_total_listings=int(prod.get("daangn_total_listings") or 0),
                            daangn_recent_14d_count=int(prod.get("daangn_recent_14d_count") or 0),
                            daangn_new_listing_count=int(prod.get("daangn_listing_count") or 0),
                        )
                        self.db.update_product_fields(
                            prod["id"],
                            {
                                "naver_lowest_price": matched["naver_lowest_price"],
                                "naver_median_price": matched["naver_median_price"],
                                "naver_match_confidence": matched["match_confidence"],
                                "naver_matched_title": matched["matched_title"],
                                "naver_matched_mall": matched["matched_mall"],
                                "naver_matched_url": matched["matched_url"],
                                "naver_matched_image": matched["matched_image"],
                                "naver_top_matches_json": json.dumps(
                                    matched["top_matches"], ensure_ascii=False
                                ),
                                "naver_source": matched["naver_source"],
                                **liq,
                                "sale_price_source": margin["sale_price_source"],
                                "expected_sale_price": margin["expected_sale_price"],
                                "net_profit": margin["net_profit"],
                                "net_margin_rate": margin["net_margin_rate"],
                                "gross_spread": margin["gross_spread"],
                                "grade": margin["grade"],
                                "deal_score": margin["deal_score"],
                                "last_synced_at": utc_now_iso(),
                            },
                        )

                    finished_at = utc_now_iso()
                    msg = f"{total}개 상품 네이버 실시간 웹 파싱 완료 (매칭 {matched_cnt}개 · 실시간 {live_cnt}개)"
                    result = {
                        "ok": True,
                        "source": "naver_web_refresh",
                        "total_fetched": total,
                        "allowed_count": total,
                        "excluded_count": 0,
                        "matched_count": matched_cnt,
                        "live_matched_count": live_cnt,
                        "message": msg,
                    }
                    self.db.add_sync_log(
                        {
                            "source": "naver_web_refresh",
                            "status": "success",
                            "total_fetched": total,
                            "allowed_count": total,
                            "excluded_count": 0,
                            "matched_count": matched_cnt,
                            "message": msg,
                            "started_at": started_at,
                            "finished_at": finished_at,
                        }
                    )
                    self._set_progress(
                        running=False,
                        stage="done",
                        current=total,
                        matched_so_far=matched_cnt,
                        current_item_name="",
                        message=msg,
                        finished_at=finished_at,
                        last_result=result,
                    )
                    return result

                # 코스트코 상품 수집 (실시간 우선 → 불가 시 샘플 폴백)
                items_to_process: list[dict[str, Any]] = []
                notes: list[str] = []
                source_label = source_mode
                is_live_costco = False

                if source_mode in ("auto", "live"):
                    if settings.get("enable_costco_live_fetch", True):
                        live_res = fetch_costco_online_live(max_items=fetch_count)
                        if live_res["ok"] and live_res["items"]:
                            items_to_process.extend(live_res["items"])
                            notes.append(live_res["message"])
                            source_label = "costco_live_web"
                            is_live_costco = True
                        else:
                            notes.append(live_res["message"])
                    # 주간코코 실제 오프라인 매장 가격표 결합 + 매장 전용 특가 병합
                    if is_live_costco and allow_live_naver:
                        off_cli = get_offline_price_client()
                        store_map = off_cli.get_store_price_map()
                        if store_map:
                            items_to_process = [
                                enrich_item_with_offline_price(it, store_map) for it in items_to_process
                            ]
                            matched_off = sum(
                                1 for it in items_to_process if it.get("offline_price_source") == "weeklycoco_store"
                            )
                            existing_nums = {
                                str(it.get("costco_code", "")).replace("COSTCO-", "") for it in items_to_process
                            }
                            store_extras = off_cli.get_store_only_items(
                                existing_codes=existing_nums, max_extra=120, store_map=store_map
                            )
                            items_to_process.extend(store_extras)
                            notes.append(
                                f"실제 매장 제보가 {matched_off}건 매칭 + 매장전용 특가 {len(store_extras)}건 추가"
                            )
                    if not items_to_process and source_mode == "auto":
                        items_to_process.extend(SAMPLE_COSTCO_CATALOG)
                        source_label = "sample_catalog"
                elif source_mode == "sample":
                    items_to_process.extend(SAMPLE_COSTCO_CATALOG)
                    source_label = "sample_catalog"

                # 실시간 코스트코 수집 성공 시 미찜 샘플 데이터 정리
                if is_live_costco:
                    self.db.clear_unwatched_samples()

                total = len(items_to_process)
                self._set_progress(
                    stage="matching_naver",
                    total=total,
                    message=f"코스트코 {total}개 필터링 및 네이버 최저가 실시간 파싱 중...",
                )

                allowed_cnt = 0
                excluded_cnt = 0
                matched_cnt = 0
                live_naver_cnt = 0

                for idx, raw in enumerate(items_to_process, start=1):
                    self._set_progress(
                        current=idx,
                        current_item_name=raw["name"],
                        allowed_so_far=allowed_cnt,
                        excluded_so_far=excluded_cnt,
                        matched_so_far=matched_cnt,
                    )
                    res = self._process_and_save_item(
                        raw,
                        settings,
                        naver,
                        match_naver=True,
                        allow_live_naver=allow_live_naver,
                    )
                    if res["filter_status"] == "allowed":
                        allowed_cnt += 1
                        if res["naver_lowest_price"] > 0:
                            matched_cnt += 1
                            if res.get("naver_source") in ("naver_web_live", "naver_api_live"):
                                live_naver_cnt += 1
                    else:
                        excluded_cnt += 1

                finished_at = utc_now_iso()
                naver_label = (
                    f"네이버 실시간 직접파싱 {live_naver_cnt}건"
                    if live_naver_cnt > 0
                    else f"매칭 {matched_cnt}건"
                )
                summary_msg = (
                    f"총 {total}개 처리: 통과 {allowed_cnt}개 / 제외 {excluded_cnt}개 "
                    f"({naver_label})"
                )
                if notes:
                    summary_msg = f"{' '.join(notes)} | {summary_msg}"

                result = {
                    "ok": True,
                    "source": source_label,
                    "total_fetched": total,
                    "allowed_count": allowed_cnt,
                    "excluded_count": excluded_cnt,
                    "matched_count": matched_cnt,
                    "live_matched_count": live_naver_cnt,
                    "message": summary_msg,
                }
                self.db.add_sync_log(
                    {
                        "source": source_label,
                        "status": "success" if total else "warning",
                        "total_fetched": total,
                        "allowed_count": allowed_cnt,
                        "excluded_count": excluded_cnt,
                        "matched_count": matched_cnt,
                        "message": summary_msg,
                        "started_at": started_at,
                        "finished_at": finished_at,
                    }
                )
                self._set_progress(
                    running=False,
                    stage="done",
                    current=total,
                    allowed_so_far=allowed_cnt,
                    excluded_so_far=excluded_cnt,
                    matched_so_far=matched_cnt,
                    current_item_name="",
                    message=summary_msg,
                    finished_at=finished_at,
                    last_result=result,
                )
                return result
            except Exception as exc:
                self._set_progress(
                    running=False,
                    stage="error",
                    message=f"동기화 오류: {exc}",
                    finished_at=utc_now_iso(),
                )
                raise

    def recalculate_all(self) -> dict[str, Any]:
        """설정 변경(직거래↔택배, 배송비, 판매가 비율, 필터 기준) 시 전체 상품 재계산."""
        settings = self.db.get_settings()
        all_products = self.db.list_products(filter_status="all", limit=500)
        allowed_cnt = 0
        excluded_cnt = 0

        for prod in all_products:
            decision = evaluate_product_eligibility(
                name=prod["name"],
                category=prod.get("category", ""),
                subcategory=prod.get("subcategory", ""),
                storage_type=prod.get("storage_type", "ambient"),
                weight_kg=prod.get("weight_kg"),
                dimension_sum_cm=prod.get("dimension_sum_cm"),
                description=prod.get("description", ""),
                costco_url=prod.get("costco_url", ""),
                settings=settings,
            )
            final_status = (
                prod["manual_override"]
                if prod.get("manual_override") in ("allowed", "excluded")
                else decision.status
            )
            if final_status == "allowed":
                allowed_cnt += 1
            else:
                excluded_cnt += 1

            compliance = evaluate_legal_compliance(
                name=prod["name"],
                category=prod.get("category", ""),
                subcategory=prod.get("subcategory", ""),
                costco_url=prod.get("costco_url", ""),
                description=prod.get("description", ""),
            )
            margin = calculate_margin(
                costco_online_price=int(prod["costco_price"]),
                naver_lowest_price=int(prod.get("naver_lowest_price") or 0),
                costco_offline_price=prod.get("costco_offline_price"),
                match_confidence=float(prod.get("naver_match_confidence") or 0.0),
                daangn_median_price=int(prod.get("daangn_median_price") or 0),
                daangn_min_price=int(prod.get("daangn_min_price") or 0),
                daangn_listing_count=int(prod.get("daangn_listing_count") or 0),
                settings=settings,
            )
            self.db.update_product_fields(
                prod["id"],
                {
                    "filter_status": final_status,
                    "filter_category": decision.category_code,
                    "exclude_reason": decision.reason,
                    "sale_price_source": margin["sale_price_source"],
                    **compliance.to_dict(),
                    "expected_sale_price": margin["expected_sale_price"],
                    "net_profit": margin["net_profit"],
                    "net_margin_rate": margin["net_margin_rate"],
                    "gross_spread": margin["gross_spread"],
                    "grade": margin["grade"],
                    "deal_score": margin["deal_score"],
                },
            )

        return {
            "ok": True,
            "updated_count": len(all_products),
            "allowed_count": allowed_cnt,
            "excluded_count": excluded_cnt,
        }

    def evaluate_quick_check(
        self,
        name: str,
        costco_price: int,
        naver_price_override: int | None = None,
        category: str = "",
        save_to_db: bool = False,
    ) -> dict[str, Any]:
        """오프라인 매장 현장 계산기: 신선/부피 판정 + 네이버 실시간 직접 웹 파싱 + 마진 계산."""
        settings = self.db.get_settings()
        naver = self._make_naver_client(settings)
        inferred_cat = category.strip() or infer_category(name)
        inferred_brand = infer_brand(name)

        decision = evaluate_product_eligibility(
            name=name,
            category=inferred_cat,
            settings=settings,
        )
        compliance = evaluate_legal_compliance(
            name=name,
            category=inferred_cat,
        )

        sample_hint = None
        name_lower = name.lower()
        for sc in SAMPLE_COSTCO_CATALOG:
            if name_lower in sc["name"].lower() or sc["name"].lower() in name_lower:
                sample_hint = sc.get("sample_naver")
                break

        allow_live = os.environ.get("COSTCO_APP_OFFLINE_TEST") != "1"
        matched = naver.match_product(
            costco_name=name,
            costco_brand=inferred_brand,
            costco_price=int(costco_price),
            sample_candidates=sample_hint,
            allow_live=allow_live,
        )
        daangn_res = get_daangn_client().match_product(
            costco_name=name,
            costco_brand=inferred_brand,
            costco_price=int(costco_price),
            allow_live=allow_live and bool(settings.get("enable_daangn_fetch", True)) and decision.allowed,
        )

        effective_naver_price = (
            int(naver_price_override)
            if naver_price_override and int(naver_price_override) > 0
            else int(matched["naver_lowest_price"])
        )
        effective_conf = (
            95.0
            if naver_price_override and int(naver_price_override) > 0
            else float(matched["match_confidence"])
        )

        margin = calculate_margin(
            costco_online_price=int(costco_price),
            naver_lowest_price=effective_naver_price,
            costco_offline_price=int(costco_price),
            match_confidence=effective_conf,
            daangn_median_price=int(daangn_res["daangn_median_price"] or 0),
            daangn_min_price=int(daangn_res["daangn_min_price"] or 0),
            daangn_listing_count=int(daangn_res["daangn_listing_count"] or 0),
            settings=settings,
        )

        liq = compute_liquidity_metrics(
            naver_purchase_count=int(matched.get("naver_purchase_count") or 0),
            naver_review_count=int(matched.get("naver_review_count") or 0),
            naver_keep_count=int(matched.get("naver_keep_count") or 0),
            naver_seller_count=int(matched.get("naver_seller_count") or 0),
            daangn_total_listings=int(daangn_res.get("daangn_total_listings") or 0),
            daangn_recent_14d_count=int(daangn_res.get("daangn_recent_14d_count") or 0),
            daangn_new_listing_count=int(daangn_res.get("daangn_listing_count") or 0),
        )

        saved_id = None
        if save_to_db:
            code_hash = hashlib.md5(name.encode("utf-8")).hexdigest()[:8].upper()
            record = {
                "costco_code": f"STORE-{code_hash}",
                "name": name,
                "brand": inferred_brand,
                "category": inferred_cat,
                "subcategory": "매장현장입력",
                "storage_type": "ambient",
                "source_type": "store_manual",
                "costco_price": int(costco_price),
                "costco_regular_price": int(costco_price),
                "costco_discount": 0,
                "costco_offline_price": int(costco_price),
                "offline_price_source": "manual",
                "is_on_sale": False,
                "image_url": matched.get("matched_image", ""),
                "weight_kg": decision.specs.weight_kg,
                "dimension_sum_cm": decision.specs.dimension_sum_cm,
                "filter_status": decision.status,
                "filter_category": decision.category_code,
                "exclude_reason": decision.reason,
                **compliance.to_dict(),
                "naver_lowest_price": effective_naver_price,
                "naver_median_price": matched["naver_median_price"] or effective_naver_price,
                "naver_match_confidence": effective_conf,
                "naver_matched_title": matched["matched_title"] or name,
                "naver_matched_mall": matched["matched_mall"] or ("직접입력" if naver_price_override else ""),
                "naver_matched_url": matched["matched_url"],
                "naver_matched_image": matched["matched_image"],
                "naver_top_matches": matched["top_matches"],
                "naver_source": "manual_override" if naver_price_override else matched["naver_source"],
                "daangn_listing_count": daangn_res["daangn_listing_count"],
                "daangn_excluded_used_count": daangn_res.get("daangn_excluded_used_count", 0),
                "daangn_min_price": daangn_res["daangn_min_price"],
                "daangn_median_price": daangn_res["daangn_median_price"],
                "daangn_avg_price": daangn_res["daangn_avg_price"],
                "daangn_top_listings": daangn_res["daangn_top_listings"],
                "daangn_search_url": daangn_res["daangn_search_url"],
                **liq,
                "sale_price_source": margin["sale_price_source"],
                "expected_sale_price": margin["expected_sale_price"],
                "net_profit": margin["net_profit"],
                "net_margin_rate": margin["net_margin_rate"],
                "gross_spread": margin["gross_spread"],
                "grade": margin["grade"],
                "deal_score": margin["deal_score"],
            }
            saved_id = self.db.upsert_product(record)

        return {
            "ok": True,
            "name": name,
            "brand": inferred_brand,
            "category": inferred_cat,
            "filter": decision.to_dict(),
            "legal": compliance.to_dict(),
            "naver": {
                **matched,
                "effective_naver_price": effective_naver_price,
            },
            "daangn": daangn_res,
            "liquidity": liq,
            "margin": margin,
            "saved_product_id": saved_id,
        }

    def import_bulk_text(self, raw_text: str) -> dict[str, Any]:
        """코스트코 할인 리스트/CSV 붙여넣기 일괄 파싱 + 필터링 + 네이버 실시간 자동 매칭."""
        started_at = utc_now_iso()
        parsed = parse_bulk_costco_text(raw_text)
        if not parsed:
            return {
                "ok": False,
                "message": "파싱된 상품이 없습니다. '상품명, 가격' 또는 '상품명 29,900원' 형식으로 입력하세요.",
                "results": [],
            }

        settings = self.db.get_settings()
        naver = self._make_naver_client(settings)
        allow_live = os.environ.get("COSTCO_APP_OFFLINE_TEST") != "1"
        results = []
        allowed_cnt = 0
        excluded_cnt = 0
        matched_cnt = 0

        for raw in parsed:
            raw.setdefault("costco_offline_price", int(raw["costco_price"]))
            raw.setdefault("offline_price_source", "manual")
            for sc in SAMPLE_COSTCO_CATALOG:
                if raw["name"].lower() in sc["name"].lower() or sc["name"].lower() in raw["name"].lower():
                    raw["sample_naver"] = sc.get("sample_naver")
                    break
            res = self._process_and_save_item(
                raw, settings, naver, match_naver=True, allow_live_naver=allow_live
            )
            results.append(res)
            if res["filter_status"] == "allowed":
                allowed_cnt += 1
                if res["naver_lowest_price"] > 0:
                    matched_cnt += 1
            else:
                excluded_cnt += 1

        finished_at = utc_now_iso()
        msg = f"일괄 등록 {len(parsed)}건 완료 (통과 {allowed_cnt}건 / 제외 {excluded_cnt}건 / 네이버 매칭 {matched_cnt}건)"
        self.db.add_sync_log(
            {
                "source": "bulk_import",
                "status": "success",
                "total_fetched": len(parsed),
                "allowed_count": allowed_cnt,
                "excluded_count": excluded_cnt,
                "matched_count": matched_cnt,
                "message": msg,
                "started_at": started_at,
                "finished_at": finished_at,
            }
        )
        return {
            "ok": True,
            "total": len(parsed),
            "allowed_count": allowed_cnt,
            "excluded_count": excluded_cnt,
            "matched_count": matched_cnt,
            "message": msg,
            "results": results,
        }
