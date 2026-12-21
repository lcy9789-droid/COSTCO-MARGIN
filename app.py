#!/usr/bin/env python3
"""코스트코 마진 헌터 (Costco Margin Hunter) - 메인 웹 서버 & REST API."""

from __future__ import annotations

import argparse
import json
import mimetypes
import os
import re
import traceback
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import parse_qs, urlparse

import requests

from backend.config import DEFAULT_SETTINGS, FRONTEND_DIR, TRADE_MODE_PRESETS
from backend.db import Database, utc_now_iso
from backend.margin import calculate_margin, generate_karrot_post
from backend.naver_client import NaverShoppingClient
from backend.sync_service import SyncService

mimetypes.add_type("application/manifest+json", ".webmanifest")
mimetypes.add_type("application/javascript", ".js")
mimetypes.add_type("image/svg+xml", ".svg")

IMAGE_PROXY_ALLOWED_SUFFIXES = (
    "costco.co.kr",
    "pstatic.net",
    "weeklycoco.kr",
    "supabase.co",
)


def _is_allowed_image_url(url: str) -> bool:
    try:
        parsed = urlparse(url)
    except ValueError:
        return False
    if parsed.scheme != "https" or not parsed.hostname:
        return False
    host = parsed.hostname.lower().rstrip(".")
    return any(host == sfx or host.endswith(f".{sfx}") for sfx in IMAGE_PROXY_ALLOWED_SUFFIXES)


class AppContext:
    def __init__(self, db_path: str | Path | None = None, start_scheduler: bool = True) -> None:
        self.db = Database(db_path) if db_path else Database()
        self.sync = SyncService(self.db)
        self.sync.ensure_seeded()
        if start_scheduler:
            self.sync.start_auto_scheduler()

    def shutdown(self) -> None:
        self.sync.stop_auto_scheduler()


def make_handler(ctx: AppContext):
    class RequestHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, format: str, *args: Any) -> None:
            if os.environ.get("COSTCO_APP_QUIET") != "1":
                super().log_message(format, *args)

        def _send_json(self, payload: Any, status: int = 200) -> None:
            body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS")
            self.send_header("Access-Control-Allow-Headers", "Content-Type")
            self.end_headers()
            self.wfile.write(body)

        def _read_json_body(self) -> dict[str, Any]:
            length = int(self.headers.get("Content-Length", "0") or "0")
            if length <= 0:
                return {}
            if length > 2 * 1024 * 1024:
                raise ValueError("요청 본문이 너무 큽니다 (최대 2MB).")
            raw = self.rfile.read(length)
            if not raw:
                return {}
            return json.loads(raw.decode("utf-8"))

        def _serve_static(self, req_path: str) -> None:
            rel = req_path.lstrip("/")
            if not rel:
                rel = "index.html"
            target = (FRONTEND_DIR / rel).resolve()
            frontend_root = FRONTEND_DIR.resolve()
            if not str(target).startswith(str(frontend_root)) or not target.is_file():
                # SPA fallback
                target = frontend_root / "index.html"
                if not target.is_file():
                    self._send_json({"error": "Frontend files not found"}, status=404)
                    return

            data = target.read_bytes()
            ctype, _ = mimetypes.guess_type(str(target))
            if target.name == "manifest.json":
                ctype = "application/manifest+json; charset=utf-8"
            elif ctype and (ctype.startswith("text/") or ctype in ("application/javascript", "application/json")):
                ctype = f"{ctype}; charset=utf-8"
            elif not ctype:
                ctype = "application/octet-stream"

            self.send_response(HTTPStatus.OK)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(data)))
            if target.name == "sw.js":
                self.send_header("Cache-Control", "no-cache")
                self.send_header("Service-Worker-Allowed", "/")
            elif target.suffix in (".html", ".json"):
                self.send_header("Cache-Control", "no-cache")
            else:
                self.send_header("Cache-Control", "public, max-age=300")
            self.end_headers()
            self.wfile.write(data)

        def _dispatch(self, method: str) -> None:
            parsed = urlparse(self.path)
            path = parsed.path.rstrip("/") or "/"
            qs = parse_qs(parsed.query)

            if not path.startswith("/api/"):
                if method == "GET":
                    self._serve_static(path)
                else:
                    self._send_json({"error": "Method not allowed"}, status=405)
                return

            try:
                # 1) Health, Snapshot, Image Proxy & Summary
                if path == "/api/health" and method == "GET":
                    self._send_json({"ok": True, "service": "costco-margin-hunter"})
                    return

                if path == "/api/snapshot" and method == "GET":
                    products = ctx.db.list_products(filter_status="all", sort="profit_desc", limit=500)
                    logs = ctx.db.list_sync_logs(limit=10)
                    self._send_json(
                        {
                            "ok": True,
                            "generated_at": utc_now_iso(),
                            "default_settings": {
                                k: v
                                for k, v in DEFAULT_SETTINGS.items()
                                if k not in ("naver_client_id", "naver_client_secret")
                            },
                            "products": products,
                            "sync_logs": logs,
                        }
                    )
                    return

                if path == "/api/image-proxy" and method == "GET":
                    raw_url = (qs.get("url", [""])[0] or "").strip()
                    if not raw_url or not _is_allowed_image_url(raw_url):
                        self._send_json({"ok": False, "error": "허용되지 않은 이미지 주소입니다."}, status=400)
                        return
                    try:
                        resp = requests.get(
                            raw_url,
                            headers={
                                "User-Agent": (
                                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                                    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                                )
                            },
                            timeout=8.0,
                        )
                    except requests.RequestException as exc:
                        self._send_json({"ok": False, "error": f"이미지 불러오기 실패: {exc}"}, status=502)
                        return
                    ctype = (resp.headers.get("Content-Type") or "").split(";")[0].strip().lower()
                    if resp.status_code != 200 or not ctype.startswith("image/") or len(resp.content) > 8 * 1024 * 1024:
                        self._send_json({"ok": False, "error": "유효한 이미지를 불러오지 못했습니다."}, status=502)
                        return
                    self.send_response(HTTPStatus.OK)
                    self.send_header("Content-Type", ctype)
                    self.send_header("Content-Length", str(len(resp.content)))
                    self.send_header("Cache-Control", "public, max-age=3600")
                    self.send_header("Access-Control-Allow-Origin", "*")
                    self.end_headers()
                    self.wfile.write(resp.content)
                    return

                if path == "/api/summary" and method == "GET":
                    settings = ctx.db.get_settings()
                    only_verified_store = qs.get("only_verified_store", ["0"])[0] in ("1", "true", "True")
                    only_daangn_verified = qs.get("only_daangn_verified", ["0"])[0] in ("1", "true", "True")
                    stats = ctx.db.get_summary_stats(
                        only_verified_store=only_verified_store,
                        only_daangn_verified=only_daangn_verified,
                    )
                    fetch_mode = str(settings.get("naver_fetch_mode", "web_direct"))
                    self._send_json(
                        {
                            "ok": True,
                            "stats": stats,
                            "naver_fetch_mode": fetch_mode,
                            "naver_configured": True,
                            "sync_status": ctx.sync.get_sync_status(),
                            "trade_mode": settings.get("trade_mode", "direct"),
                            "pricing_basis": settings.get("pricing_basis", "daangn_real"),
                            "costco_offline_discount_pct": 0.0,
                            "only_verified_store": bool(settings.get("only_verified_store", True)),
                            "only_daangn_verified": bool(settings.get("only_daangn_verified", True)),
                            "min_liquidity_score": int(settings.get("min_liquidity_score", 40) or 0),
                            "hide_prohibited_legal": bool(settings.get("hide_prohibited_legal", False)),
                            "exclude_health_supplements": bool(settings.get("exclude_health_supplements", False)),
                            "resale_price_ratio": settings.get("resale_price_ratio", 0.90),
                            "shipping_cost": settings.get("shipping_cost", 0),
                            "platform_fee_rate": settings.get("platform_fee_rate", 0.0),
                            "size_filter_mode": settings.get("size_filter_mode", "direct"),
                        }
                    )
                    return

                # 2) Products list
                if path == "/api/products" and method == "GET":
                    filter_status = qs.get("filter_status", ["allowed"])[0]
                    category = qs.get("category", [""])[0]
                    query = qs.get("q", [""])[0]
                    only_on_sale = qs.get("only_on_sale", ["0"])[0] in ("1", "true", "True")
                    only_watched = qs.get("only_watched", ["0"])[0] in ("1", "true", "True")
                    grade = qs.get("grade", [""])[0]
                    min_profit_raw = qs.get("min_profit", [""])[0]
                    min_profit = int(min_profit_raw) if min_profit_raw.lstrip("-").isdigit() else None
                    min_liq_raw = qs.get("min_liquidity", [""])[0]
                    min_liquidity = int(min_liq_raw) if min_liq_raw.isdigit() else None
                    only_verified_store = qs.get("only_verified_store", ["0"])[0] in ("1", "true", "True")
                    only_daangn_verified = qs.get("only_daangn_verified", ["0"])[0] in ("1", "true", "True")
                    hide_prohibited = qs.get("hide_prohibited", ["0"])[0] in ("1", "true", "True")
                    exclude_hff = qs.get("exclude_hff", ["0"])[0] in ("1", "true", "True")
                    sort = qs.get("sort", ["profit_desc"])[0]
                    limit = int(qs.get("limit", ["100"])[0])

                    items = ctx.db.list_products(
                        filter_status=filter_status,
                        category=category,
                        query=query,
                        only_on_sale=only_on_sale,
                        only_watched=only_watched,
                        grade=grade,
                        min_profit=min_profit,
                        min_liquidity=min_liquidity,
                        only_verified_store=only_verified_store,
                        only_daangn_verified=only_daangn_verified,
                        hide_prohibited=hide_prohibited,
                        exclude_hff=exclude_hff,
                        sort=sort,
                        limit=limit,
                    )
                    self._send_json({"ok": True, "count": len(items), "items": items})
                    return

                # 3) Single product & Karrot post
                m_karrot = re.fullmatch(r"/api/products/(\d+)/karrot-post", path)
                if m_karrot and method == "POST":
                    pid = int(m_karrot.group(1))
                    prod = ctx.db.get_product(pid)
                    if not prod:
                        self._send_json({"ok": False, "error": "상품을 찾을 수 없습니다."}, status=404)
                        return
                    body = self._read_json_body()
                    settings = ctx.db.get_settings()
                    sale_price = int(body.get("expected_sale_price") or prod.get("expected_sale_price") or 0)
                    location = str(body.get("location") or settings.get("karrot_location") or "직거래 희망")
                    trade_mode = str(body.get("trade_mode") or settings.get("trade_mode") or "direct")
                    post = generate_karrot_post(
                        product_name=prod["name"],
                        expected_sale_price=sale_price,
                        naver_lowest_price=int(prod.get("naver_lowest_price") or 0),
                        category=prod.get("category", ""),
                        location=location,
                        trade_mode=trade_mode,
                    )
                    self._send_json({"ok": True, "post": post})
                    return

                m_prod = re.fullmatch(r"/api/products/(\d+)", path)
                if m_prod:
                    pid = int(m_prod.group(1))
                    if method == "GET":
                        prod = ctx.db.get_product(pid)
                        if not prod:
                            self._send_json({"ok": False, "error": "상품을 찾을 수 없습니다."}, status=404)
                            return
                        settings = ctx.db.get_settings()
                        post = generate_karrot_post(
                            product_name=prod["name"],
                            expected_sale_price=int(prod.get("expected_sale_price") or 0),
                            naver_lowest_price=int(prod.get("naver_lowest_price") or 0),
                            category=prod.get("category", ""),
                            location=str(settings.get("karrot_location", "직거래 희망")),
                            trade_mode=str(settings.get("trade_mode", "direct")),
                        )
                        prod["karrot_post"] = post
                        self._send_json({"ok": True, "item": prod})
                        return

                    if method == "PATCH":
                        prod = ctx.db.get_product(pid)
                        if not prod:
                            self._send_json({"ok": False, "error": "상품을 찾을 수 없습니다."}, status=404)
                            return
                        body = self._read_json_body()
                        settings = ctx.db.get_settings()
                        updates: dict[str, Any] = {}

                        if "is_watched" in body:
                            updates["is_watched"] = 1 if body["is_watched"] else 0
                        if "user_note" in body:
                            updates["user_note"] = str(body["user_note"] or "")
                        if "manual_override" in body:
                            ov = body["manual_override"]
                            if ov in ("allowed", "excluded"):
                                updates["manual_override"] = ov
                                updates["filter_status"] = ov
                            else:
                                updates["manual_override"] = None

                        recalc_margin = False
                        if "costco_offline_price" in body:
                            val = body["costco_offline_price"]
                            if val not in (None, "", 0):
                                updates["costco_offline_price"] = int(val)
                                updates["offline_price_source"] = "manual"
                            else:
                                updates["costco_offline_price"] = None
                                updates["offline_price_source"] = ""
                            recalc_margin = True
                        if "naver_lowest_price" in body and int(body["naver_lowest_price"] or 0) > 0:
                            updates["naver_lowest_price"] = int(body["naver_lowest_price"])
                            updates["naver_source"] = "manual_override"
                            recalc_margin = True

                        if recalc_margin:
                            offline_p = updates.get("costco_offline_price", prod.get("costco_offline_price"))
                            naver_p = updates.get("naver_lowest_price", prod.get("naver_lowest_price"))
                            margin = calculate_margin(
                                costco_online_price=int(prod["costco_price"]),
                                naver_lowest_price=int(naver_p or 0),
                                costco_offline_price=offline_p,
                                match_confidence=float(prod.get("naver_match_confidence") or 80.0),
                                daangn_median_price=int(prod.get("daangn_median_price") or 0),
                                daangn_min_price=int(prod.get("daangn_min_price") or 0),
                                daangn_listing_count=int(prod.get("daangn_listing_count") or 0),
                                settings=settings,
                            )
                            updates.update(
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

                        updated = ctx.db.update_product_fields(pid, updates)
                        if "manual_override" in body and body["manual_override"] is None:
                            ctx.sync.recalculate_all()
                            updated = ctx.db.get_product(pid)
                        self._send_json({"ok": True, "item": updated})
                        return

                    if method == "DELETE":
                        ok = ctx.db.delete_product(pid)
                        self._send_json({"ok": ok})
                        return

                # 4) Sync & Progress & Quick Check & Bulk Import
                if path == "/api/sync/status" and method == "GET":
                    self._send_json({"ok": True, "status": ctx.sync.get_sync_status()})
                    return

                if path == "/api/sync" and method == "POST":
                    body = self._read_json_body()
                    mode = str(body.get("mode") or "auto")
                    async_mode = bool(body.get("async", False))
                    if async_mode:
                        res = ctx.sync.start_sync_async(source_mode=mode)
                    else:
                        res = ctx.sync.run_sync(source_mode=mode)
                    self._send_json(res)
                    return

                if path == "/api/sync-logs" and method == "GET":
                    logs = ctx.db.list_sync_logs(limit=15)
                    self._send_json({"ok": True, "items": logs})
                    return

                if path == "/api/quick-check" and method == "POST":
                    body = self._read_json_body()
                    name = str(body.get("name") or "").strip()
                    costco_price = int(body.get("costco_price") or 0)
                    if not name or costco_price <= 0:
                        self._send_json(
                            {"ok": False, "error": "상품명과 코스트코 가격을 정확히 입력하세요."},
                            status=400,
                        )
                        return
                    naver_override = body.get("naver_price_override")
                    naver_override_int = int(naver_override) if naver_override not in (None, "", 0) else None
                    res = ctx.sync.evaluate_quick_check(
                        name=name,
                        costco_price=costco_price,
                        naver_price_override=naver_override_int,
                        category=str(body.get("category") or ""),
                        save_to_db=bool(body.get("save_to_db", False)),
                    )
                    self._send_json(res)
                    return

                if path == "/api/import/bulk" and method == "POST":
                    body = self._read_json_body()
                    raw_text = str(body.get("text") or "")
                    res = ctx.sync.import_bulk_text(raw_text)
                    status = 200 if res.get("ok") else 400
                    self._send_json(res, status=status)
                    return

                # 5) Settings & Naver API Test
                if path == "/api/settings" and method == "GET":
                    settings = ctx.db.get_settings()
                    self._send_json(
                        {
                            "ok": True,
                            "settings": settings,
                            "presets": TRADE_MODE_PRESETS,
                        }
                    )
                    return

                if path == "/api/settings" and method == "PUT":
                    body = self._read_json_body()
                    # trade_mode 프리셋 빠른 적용 지원
                    if body.get("apply_preset") and body.get("trade_mode") in TRADE_MODE_PRESETS:
                        preset = TRADE_MODE_PRESETS[body["trade_mode"]]
                        body.setdefault("shipping_cost", preset["shipping_cost"])
                        body.setdefault("platform_fee_rate", preset["platform_fee_rate"])
                        body.setdefault("size_filter_mode", preset["size_filter_mode"])
                    updated_settings = ctx.db.update_settings(body)
                    recalc = ctx.sync.recalculate_all()
                    self._send_json(
                        {
                            "ok": True,
                            "settings": updated_settings,
                            "recalculated": recalc,
                        }
                    )
                    return

                if path == "/api/settings/test-naver" and method == "POST":
                    body = self._read_json_body()
                    settings = ctx.db.get_settings()
                    fetch_mode = str(body.get("naver_fetch_mode") or settings.get("naver_fetch_mode", "web_direct"))
                    cid = str(body.get("naver_client_id", settings.get("naver_client_id", ""))).strip()
                    csec = str(body.get("naver_client_secret", settings.get("naver_client_secret", ""))).strip()
                    client = NaverShoppingClient(
                        client_id=cid,
                        client_secret=csec,
                        fetch_mode=fetch_mode,
                        exclude_oversea=bool(settings.get("exclude_oversea_naver", True)),
                    )
                    res = client.test_connection()
                    self._send_json(res, status=200 if res["ok"] else 400)
                    return

                # 6) Trade Ledger (매입/판매 장부)
                if path == "/api/ledger" and method == "GET":
                    self._send_json({"ok": True, **ctx.db.list_ledger()})
                    return

                if path == "/api/ledger" and method == "POST":
                    body = self._read_json_body()
                    if not body.get("product_name") or int(body.get("buy_price") or 0) <= 0:
                        self._send_json({"ok": False, "error": "상품명과 매입가를 입력하세요."}, status=400)
                        return
                    item = ctx.db.add_ledger_entry(body)
                    self._send_json({"ok": True, "item": item}, status=201)
                    return

                m_ledger = re.fullmatch(r"/api/ledger/(\d+)", path)
                if m_ledger:
                    lid = int(m_ledger.group(1))
                    if method == "PATCH":
                        body = self._read_json_body()
                        item = ctx.db.update_ledger_entry(lid, body)
                        if not item:
                            self._send_json({"ok": False, "error": "항목을 찾을 수 없습니다."}, status=404)
                            return
                        self._send_json({"ok": True, "item": item})
                        return
                    if method == "DELETE":
                        ok = ctx.db.delete_ledger_entry(lid)
                        self._send_json({"ok": ok})
                        return

                self._send_json({"ok": False, "error": f"Unknown endpoint: {method} {path}"}, status=404)

            except ValueError as ve:
                self._send_json({"ok": False, "error": str(ve)}, status=400)
            except Exception as exc:
                traceback.print_exc()
                self._send_json({"ok": False, "error": f"서버 오류: {exc}"}, status=500)

        def do_GET(self) -> None:
            self._dispatch("GET")

        def do_POST(self) -> None:
            self._dispatch("POST")

        def do_PUT(self) -> None:
            self._dispatch("PUT")

        def do_PATCH(self) -> None:
            self._dispatch("PATCH")

        def do_DELETE(self) -> None:
            self._dispatch("DELETE")

        def do_OPTIONS(self) -> None:
            self.send_response(HTTPStatus.NO_CONTENT)
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS")
            self.send_header("Access-Control-Allow-Headers", "Content-Type")
            self.end_headers()

    return RequestHandler


def create_server(
    host: str = "0.0.0.0",
    port: int = 8080,
    db_path: str | Path | None = None,
    start_scheduler: bool = True,
):
    ctx = AppContext(db_path=db_path, start_scheduler=start_scheduler)
    server = ThreadingHTTPServer((host, port), make_handler(ctx))
    return server, ctx


def main() -> None:
    parser = argparse.ArgumentParser(description="코스트코 마진 헌터 (Costco Margin Hunter) PWA 서버")
    parser.add_argument("--host", default=os.environ.get("HOST", "0.0.0.0"), help="바인딩 호스트 (기본: 0.0.0.0)")
    parser.add_argument("--port", type=int, default=int(os.environ.get("PORT", "8080")), help="포트 (기본: 8080)")
    args = parser.parse_args()

    server, ctx = create_server(host=args.host, port=args.port, start_scheduler=True)
    print(f"\n🚀 코스트코 마진 헌터 서버가 시작되었습니다! (API 키 불필요 · 자동 실시간 파싱)")
    print(f"   • PC 접속: http://localhost:{args.port}")
    print(f"   • 모바일 접속: http://<이 기기의 Wi-Fi IP>:{args.port}")
    print("   • 종료: Ctrl+C\n")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n서버를 종료합니다...")
    finally:
        ctx.shutdown()
        server.server_close()


if __name__ == "__main__":
    main()
