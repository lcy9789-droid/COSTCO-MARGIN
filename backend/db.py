"""SQLite 데이터베이스 스키마 및 리포지토리."""

from __future__ import annotations

import json
import sqlite3
import threading
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from .config import DB_PATH, DEFAULT_SETTINGS


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).astimezone().isoformat(timespec="seconds")


class Database:
    def __init__(self, db_path: Path | str = DB_PATH) -> None:
        self.db_path = Path(db_path)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._init_schema()

    def _connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(str(self.db_path), timeout=30.0, check_same_thread=False)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA journal_mode=WAL;")
        conn.execute("PRAGMA foreign_keys=ON;")
        return conn

    def _init_schema(self) -> None:
        with self._lock, self._connect() as conn:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS settings (
                    key TEXT PRIMARY KEY,
                    value TEXT NOT NULL,
                    updated_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS products (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    costco_code TEXT UNIQUE,
                    name TEXT NOT NULL,
                    brand TEXT DEFAULT '',
                    category TEXT DEFAULT '기타',
                    subcategory TEXT DEFAULT '',
                    storage_type TEXT DEFAULT 'ambient',
                    source_type TEXT DEFAULT 'sample',
                    costco_price INTEGER NOT NULL,
                    costco_regular_price INTEGER DEFAULT 0,
                    costco_discount INTEGER DEFAULT 0,
                    costco_offline_price INTEGER DEFAULT NULL,
                    costco_url TEXT DEFAULT '',
                    image_url TEXT DEFAULT '',
                    weight_kg REAL DEFAULT NULL,
                    dimension_sum_cm REAL DEFAULT NULL,
                    description TEXT DEFAULT '',
                    is_on_sale INTEGER DEFAULT 0,
                    -- 필터링 판정 결과
                    filter_status TEXT DEFAULT 'allowed',
                    filter_category TEXT DEFAULT 'OK',
                    exclude_reason TEXT DEFAULT '',
                    manual_override TEXT DEFAULT NULL,
                    -- 네이버 매칭 결과
                    naver_lowest_price INTEGER DEFAULT 0,
                    naver_median_price INTEGER DEFAULT 0,
                    naver_match_confidence REAL DEFAULT 0.0,
                    naver_matched_title TEXT DEFAULT '',
                    naver_matched_mall TEXT DEFAULT '',
                    naver_matched_url TEXT DEFAULT '',
                    naver_matched_image TEXT DEFAULT '',
                    naver_top_matches_json TEXT DEFAULT '[]',
                    naver_source TEXT DEFAULT 'none',
                    -- 마진 계산 캐시 (기본 설정 기준)
                    expected_sale_price INTEGER DEFAULT 0,
                    net_profit INTEGER DEFAULT 0,
                    net_margin_rate REAL DEFAULT 0.0,
                    gross_spread INTEGER DEFAULT 0,
                    grade TEXT DEFAULT 'C',
                    deal_score REAL DEFAULT 0.0,
                    -- 사용자 찜/메모
                    is_watched INTEGER DEFAULT 0,
                    user_note TEXT DEFAULT '',
                    last_synced_at TEXT DEFAULT '',
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL
                );

                CREATE INDEX IF NOT EXISTS idx_products_filter ON products(filter_status);
                CREATE INDEX IF NOT EXISTS idx_products_profit ON products(net_profit DESC);
                CREATE INDEX IF NOT EXISTS idx_products_category ON products(category);
                CREATE INDEX IF NOT EXISTS idx_products_watched ON products(is_watched);

                CREATE TABLE IF NOT EXISTS price_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    product_id INTEGER NOT NULL,
                    costco_price INTEGER NOT NULL,
                    naver_lowest_price INTEGER NOT NULL,
                    net_profit INTEGER NOT NULL,
                    recorded_at TEXT NOT NULL,
                    FOREIGN KEY (product_id) REFERENCES products(id) ON DELETE CASCADE
                );

                CREATE INDEX IF NOT EXISTS idx_history_product ON price_history(product_id, recorded_at DESC);

                CREATE TABLE IF NOT EXISTS trade_ledger (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    product_id INTEGER DEFAULT NULL,
                    product_name TEXT NOT NULL,
                    buy_price INTEGER NOT NULL,
                    target_sell_price INTEGER DEFAULT 0,
                    actual_sell_price INTEGER DEFAULT NULL,
                    shipping_cost INTEGER DEFAULT 0,
                    fee_cost INTEGER DEFAULT 0,
                    quantity INTEGER DEFAULT 1,
                    status TEXT DEFAULT 'stocked',
                    channel TEXT DEFAULT '당근 직거래',
                    memo TEXT DEFAULT '',
                    bought_at TEXT NOT NULL,
                    sold_at TEXT DEFAULT NULL,
                    updated_at TEXT NOT NULL,
                    FOREIGN KEY (product_id) REFERENCES products(id) ON DELETE SET NULL
                );

                CREATE TABLE IF NOT EXISTS sync_logs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    source TEXT NOT NULL,
                    status TEXT NOT NULL,
                    total_fetched INTEGER DEFAULT 0,
                    allowed_count INTEGER DEFAULT 0,
                    excluded_count INTEGER DEFAULT 0,
                    matched_count INTEGER DEFAULT 0,
                    message TEXT DEFAULT '',
                    started_at TEXT NOT NULL,
                    finished_at TEXT NOT NULL
                );
                """
            )
            now = utc_now_iso()
            # 기존 DB 무중단 마이그레이션: 당근 실매물 시세 + 법령 경고 컬럼 자동 추가
            existing_cols = {
                r["name"] for r in conn.execute("PRAGMA table_info(products)").fetchall()
            }
            migrations = [
                ("daangn_listing_count", "INTEGER DEFAULT 0"),
                ("daangn_excluded_used_count", "INTEGER DEFAULT 0"),
                ("daangn_min_price", "INTEGER DEFAULT 0"),
                ("daangn_median_price", "INTEGER DEFAULT 0"),
                ("daangn_avg_price", "INTEGER DEFAULT 0"),
                ("daangn_top_listings_json", "TEXT DEFAULT '[]'"),
                ("daangn_search_url", "TEXT DEFAULT ''"),
                ("sale_price_source", "TEXT DEFAULT 'naver_ratio'"),
                ("legal_warning_level", "TEXT DEFAULT 'NONE'"),
                ("legal_warning_badge", "TEXT DEFAULT ''"),
                ("legal_warning_law", "TEXT DEFAULT ''"),
                ("legal_warning_message", "TEXT DEFAULT ''"),
                ("offline_price_source", "TEXT DEFAULT ''"),
                ("offline_price_date", "TEXT DEFAULT ''"),
                ("offline_price_tag_url", "TEXT DEFAULT ''"),
                ("offline_source_url", "TEXT DEFAULT ''"),
                ("naver_purchase_count", "INTEGER DEFAULT 0"),
                ("naver_review_count", "INTEGER DEFAULT 0"),
                ("naver_keep_count", "INTEGER DEFAULT 0"),
                ("naver_demand_score", "INTEGER DEFAULT 0"),
                ("daangn_total_listings", "INTEGER DEFAULT 0"),
                ("daangn_recent_14d_count", "INTEGER DEFAULT 0"),
                ("daangn_demand_score", "INTEGER DEFAULT 0"),
                ("liquidity_score", "INTEGER DEFAULT 0"),
                ("liquidity_label", "TEXT DEFAULT ''"),
            ]
            for col_name, col_def in migrations:
                if col_name not in existing_cols:
                    conn.execute(f"ALTER TABLE products ADD COLUMN {col_name} {col_def}")

            for key, val in DEFAULT_SETTINGS.items():
                conn.execute(
                    "INSERT OR IGNORE INTO settings (key, value, updated_at) VALUES (?, ?, ?)",
                    (key, json.dumps(val, ensure_ascii=False), now),
                )

    # ---------- Settings ----------
    def get_settings(self) -> dict[str, Any]:
        result = dict(DEFAULT_SETTINGS)
        with self._lock, self._connect() as conn:
            rows = conn.execute("SELECT key, value FROM settings").fetchall()
            for row in rows:
                try:
                    result[row["key"]] = json.loads(row["value"])
                except json.JSONDecodeError:
                    result[row["key"]] = row["value"]
        return result

    def update_settings(self, updates: dict[str, Any]) -> dict[str, Any]:
        now = utc_now_iso()
        with self._lock, self._connect() as conn:
            for key, val in updates.items():
                if key not in DEFAULT_SETTINGS:
                    continue
                conn.execute(
                    """
                    INSERT INTO settings (key, value, updated_at)
                    VALUES (?, ?, ?)
                    ON CONFLICT(key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at
                    """,
                    (key, json.dumps(val, ensure_ascii=False), now),
                )
        return self.get_settings()

    # ---------- Products ----------
    def _row_to_product(self, row: sqlite3.Row) -> dict[str, Any]:
        d = dict(row)
        try:
            d["naver_top_matches"] = json.loads(d.pop("naver_top_matches_json", "[]") or "[]")
        except json.JSONDecodeError:
            d["naver_top_matches"] = []
        try:
            d["daangn_top_listings"] = json.loads(d.pop("daangn_top_listings_json", "[]") or "[]")
        except json.JSONDecodeError:
            d["daangn_top_listings"] = []
        d["is_on_sale"] = bool(d.get("is_on_sale"))
        d["is_watched"] = bool(d.get("is_watched"))
        return d

    def upsert_product(self, data: dict[str, Any]) -> int:
        now = utc_now_iso()
        top_matches_json = json.dumps(data.get("naver_top_matches", []), ensure_ascii=False)
        daangn_listings_json = json.dumps(data.get("daangn_top_listings", []), ensure_ascii=False)
        costco_code = data.get("costco_code")
        with self._lock, self._connect() as conn:
            existing = None
            if costco_code:
                existing = conn.execute(
                    "SELECT id, costco_offline_price, offline_price_source, is_watched, user_note, manual_override FROM products WHERE costco_code = ?",
                    (costco_code,),
                ).fetchone()

            if existing:
                pid = existing["id"]
                # 사용자가 직접 입력한 매장가('manual')는 최우선 보존, 아니면 최신 제보가 자동 반영
                if existing["offline_price_source"] == "manual" and data.get("offline_price_source") != "manual":
                    offline_price = existing["costco_offline_price"]
                    offline_source = "manual"
                elif data.get("costco_offline_price") not in (None, "", 0):
                    offline_price = int(data["costco_offline_price"])
                    offline_source = data.get("offline_price_source") or existing["offline_price_source"] or "weeklycoco_store"
                else:
                    offline_price = existing["costco_offline_price"]
                    offline_source = existing["offline_price_source"] or ""

                manual_override = existing["manual_override"]
                filter_status = data.get("filter_status", "allowed")
                if manual_override in ("allowed", "excluded"):
                    filter_status = manual_override

                conn.execute(
                    """
                    UPDATE products SET
                        name=?, brand=?, category=?, subcategory=?, storage_type=?, source_type=?,
                        costco_price=?, costco_regular_price=?, costco_discount=?, costco_offline_price=?,
                        offline_price_source=?, offline_price_date=?, offline_price_tag_url=?, offline_source_url=?,
                        costco_url=?, image_url=?, weight_kg=?, dimension_sum_cm=?, description=?, is_on_sale=?,
                        filter_status=?, filter_category=?, exclude_reason=?,
                        naver_lowest_price=?, naver_median_price=?, naver_match_confidence=?,
                        naver_matched_title=?, naver_matched_mall=?, naver_matched_url=?,
                        naver_matched_image=?, naver_top_matches_json=?, naver_source=?,
                        daangn_listing_count=?, daangn_excluded_used_count=?, daangn_min_price=?, daangn_median_price=?,
                        daangn_avg_price=?, daangn_top_listings_json=?, daangn_search_url=?,
                        sale_price_source=?,
                        legal_warning_level=?, legal_warning_badge=?, legal_warning_law=?, legal_warning_message=?,
                        naver_purchase_count=?, naver_review_count=?, naver_keep_count=?, naver_demand_score=?,
                        daangn_total_listings=?, daangn_recent_14d_count=?, daangn_demand_score=?,
                        liquidity_score=?, liquidity_label=?,
                        expected_sale_price=?, net_profit=?, net_margin_rate=?, gross_spread=?,
                        grade=?, deal_score=?, last_synced_at=?, updated_at=?
                    WHERE id=?
                    """,
                    (
                        data["name"],
                        data.get("brand", ""),
                        data.get("category", "기타"),
                        data.get("subcategory", ""),
                        data.get("storage_type", "ambient"),
                        data.get("source_type", "sample"),
                        int(data["costco_price"]),
                        int(data.get("costco_regular_price", 0) or 0),
                        int(data.get("costco_discount", 0) or 0),
                        offline_price,
                        offline_source,
                        data.get("offline_price_date", ""),
                        data.get("offline_price_tag_url", ""),
                        data.get("offline_source_url", ""),
                        data.get("costco_url", ""),
                        data.get("image_url", ""),
                        data.get("weight_kg"),
                        data.get("dimension_sum_cm"),
                        data.get("description", ""),
                        1 if data.get("is_on_sale") else 0,
                        filter_status,
                        data.get("filter_category", "OK"),
                        data.get("exclude_reason", ""),
                        int(data.get("naver_lowest_price", 0) or 0),
                        int(data.get("naver_median_price", 0) or 0),
                        float(data.get("naver_match_confidence", 0.0) or 0.0),
                        data.get("naver_matched_title", ""),
                        data.get("naver_matched_mall", ""),
                        data.get("naver_matched_url", ""),
                        data.get("naver_matched_image", ""),
                        top_matches_json,
                        data.get("naver_source", "none"),
                        int(data.get("daangn_listing_count", 0) or 0),
                        int(data.get("daangn_excluded_used_count", 0) or 0),
                        int(data.get("daangn_min_price", 0) or 0),
                        int(data.get("daangn_median_price", 0) or 0),
                        int(data.get("daangn_avg_price", 0) or 0),
                        daangn_listings_json,
                        data.get("daangn_search_url", ""),
                        data.get("sale_price_source", "naver_ratio"),
                        data.get("legal_warning_level", "NONE"),
                        data.get("legal_warning_badge", ""),
                        data.get("legal_warning_law", ""),
                        data.get("legal_warning_message", ""),
                        int(data.get("naver_purchase_count", 0) or 0),
                        int(data.get("naver_review_count", 0) or 0),
                        int(data.get("naver_keep_count", 0) or 0),
                        int(data.get("naver_demand_score", 0) or 0),
                        int(data.get("daangn_total_listings", 0) or 0),
                        int(data.get("daangn_recent_14d_count", 0) or 0),
                        int(data.get("daangn_demand_score", 0) or 0),
                        int(data.get("liquidity_score", 0) or 0),
                        data.get("liquidity_label", ""),
                        int(data.get("expected_sale_price", 0) or 0),
                        int(data.get("net_profit", 0) or 0),
                        float(data.get("net_margin_rate", 0.0) or 0.0),
                        int(data.get("gross_spread", 0) or 0),
                        data.get("grade", "C"),
                        float(data.get("deal_score", 0.0) or 0.0),
                        now,
                        now,
                        pid,
                    ),
                )
            else:
                cur = conn.execute(
                    """
                    INSERT INTO products (
                        costco_code, name, brand, category, subcategory, storage_type, source_type,
                        costco_price, costco_regular_price, costco_discount, costco_offline_price,
                        offline_price_source, offline_price_date, offline_price_tag_url, offline_source_url,
                        costco_url, image_url, weight_kg, dimension_sum_cm, description, is_on_sale,
                        filter_status, filter_category, exclude_reason, manual_override,
                        naver_lowest_price, naver_median_price, naver_match_confidence,
                        naver_matched_title, naver_matched_mall, naver_matched_url,
                        naver_matched_image, naver_top_matches_json, naver_source,
                        daangn_listing_count, daangn_excluded_used_count, daangn_min_price, daangn_median_price,
                        daangn_avg_price, daangn_top_listings_json, daangn_search_url,
                        sale_price_source,
                        legal_warning_level, legal_warning_badge, legal_warning_law, legal_warning_message,
                        naver_purchase_count, naver_review_count, naver_keep_count, naver_demand_score,
                        daangn_total_listings, daangn_recent_14d_count, daangn_demand_score,
                        liquidity_score, liquidity_label,
                        expected_sale_price, net_profit, net_margin_rate, gross_spread,
                        grade, deal_score, is_watched, user_note, last_synced_at, created_at, updated_at
                    ) VALUES (
                        ?, ?, ?, ?, ?, ?, ?,
                        ?, ?, ?, ?,
                        ?, ?, ?, ?,
                        ?, ?, ?, ?, ?, ?,
                        ?, ?, ?, ?,
                        ?, ?, ?,
                        ?, ?, ?,
                        ?, ?, ?,
                        ?, ?, ?, ?,
                        ?, ?, ?,
                        ?,
                        ?, ?, ?, ?,
                        ?, ?, ?, ?,
                        ?, ?, ?,
                        ?, ?,
                        ?, ?, ?, ?,
                        ?, ?, ?, ?, ?, ?, ?
                    )
                    """,
                    (
                        costco_code,
                        data["name"],
                        data.get("brand", ""),
                        data.get("category", "기타"),
                        data.get("subcategory", ""),
                        data.get("storage_type", "ambient"),
                        data.get("source_type", "sample"),
                        int(data["costco_price"]),
                        int(data.get("costco_regular_price", 0) or 0),
                        int(data.get("costco_discount", 0) or 0),
                        data.get("costco_offline_price"),
                        data.get("offline_price_source", ""),
                        data.get("offline_price_date", ""),
                        data.get("offline_price_tag_url", ""),
                        data.get("offline_source_url", ""),
                        data.get("costco_url", ""),
                        data.get("image_url", ""),
                        data.get("weight_kg"),
                        data.get("dimension_sum_cm"),
                        data.get("description", ""),
                        1 if data.get("is_on_sale") else 0,
                        data.get("filter_status", "allowed"),
                        data.get("filter_category", "OK"),
                        data.get("exclude_reason", ""),
                        data.get("manual_override"),
                        int(data.get("naver_lowest_price", 0) or 0),
                        int(data.get("naver_median_price", 0) or 0),
                        float(data.get("naver_match_confidence", 0.0) or 0.0),
                        data.get("naver_matched_title", ""),
                        data.get("naver_matched_mall", ""),
                        data.get("naver_matched_url", ""),
                        data.get("naver_matched_image", ""),
                        top_matches_json,
                        data.get("naver_source", "none"),
                        int(data.get("daangn_listing_count", 0) or 0),
                        int(data.get("daangn_excluded_used_count", 0) or 0),
                        int(data.get("daangn_min_price", 0) or 0),
                        int(data.get("daangn_median_price", 0) or 0),
                        int(data.get("daangn_avg_price", 0) or 0),
                        daangn_listings_json,
                        data.get("daangn_search_url", ""),
                        data.get("sale_price_source", "naver_ratio"),
                        data.get("legal_warning_level", "NONE"),
                        data.get("legal_warning_badge", ""),
                        data.get("legal_warning_law", ""),
                        data.get("legal_warning_message", ""),
                        int(data.get("naver_purchase_count", 0) or 0),
                        int(data.get("naver_review_count", 0) or 0),
                        int(data.get("naver_keep_count", 0) or 0),
                        int(data.get("naver_demand_score", 0) or 0),
                        int(data.get("daangn_total_listings", 0) or 0),
                        int(data.get("daangn_recent_14d_count", 0) or 0),
                        int(data.get("daangn_demand_score", 0) or 0),
                        int(data.get("liquidity_score", 0) or 0),
                        data.get("liquidity_label", ""),
                        int(data.get("expected_sale_price", 0) or 0),
                        int(data.get("net_profit", 0) or 0),
                        float(data.get("net_margin_rate", 0.0) or 0.0),
                        int(data.get("gross_spread", 0) or 0),
                        data.get("grade", "C"),
                        float(data.get("deal_score", 0.0) or 0.0),
                        1 if data.get("is_watched") else 0,
                        data.get("user_note", ""),
                        now,
                        now,
                        now,
                    ),
                )
                pid = int(cur.lastrowid)

            # 가격 이력 기록 (직전 기록과 가격이 다를 때만 저장)
            last_hist = conn.execute(
                "SELECT costco_price, naver_lowest_price FROM price_history WHERE product_id=? ORDER BY id DESC LIMIT 1",
                (pid,),
            ).fetchone()
            c_price = int(data["costco_price"])
            n_price = int(data.get("naver_lowest_price", 0) or 0)
            if (
                n_price > 0
                and (
                    last_hist is None
                    or last_hist["costco_price"] != c_price
                    or last_hist["naver_lowest_price"] != n_price
                )
            ):
                conn.execute(
                    """
                    INSERT INTO price_history (product_id, costco_price, naver_lowest_price, net_profit, recorded_at)
                    VALUES (?, ?, ?, ?, ?)
                    """,
                    (pid, c_price, n_price, int(data.get("net_profit", 0) or 0), now),
                )
            return pid

    def get_product(self, product_id: int) -> dict[str, Any] | None:
        with self._lock, self._connect() as conn:
            row = conn.execute("SELECT * FROM products WHERE id=?", (product_id,)).fetchone()
            if not row:
                return None
            prod = self._row_to_product(row)
            hist_rows = conn.execute(
                "SELECT costco_price, naver_lowest_price, net_profit, recorded_at FROM price_history WHERE product_id=? ORDER BY id DESC LIMIT 15",
                (product_id,),
            ).fetchall()
            prod["price_history"] = [dict(r) for r in reversed(hist_rows)]
            return prod

    def list_products(
        self,
        filter_status: str = "allowed",
        category: str = "",
        query: str = "",
        only_on_sale: bool = False,
        only_watched: bool = False,
        grade: str = "",
        min_profit: int | None = None,
        min_liquidity: int | None = None,
        only_verified_store: bool = False,
        only_daangn_verified: bool = False,
        hide_prohibited: bool = False,
        exclude_hff: bool = False,
        sort: str = "profit_desc",
        limit: int = 100,
    ) -> list[dict[str, Any]]:
        clauses: list[str] = []
        params: list[Any] = []

        if filter_status in ("allowed", "excluded"):
            clauses.append("filter_status = ?")
            params.append(filter_status)

        if only_verified_store and filter_status != "excluded":
            clauses.append("costco_offline_price IS NOT NULL AND costco_offline_price > 0")

        if only_daangn_verified and filter_status != "excluded":
            clauses.append("COALESCE(daangn_listing_count, 0) > 0 AND COALESCE(daangn_min_price, 0) > 0")

        if hide_prohibited:
            clauses.append("COALESCE(legal_warning_level, 'NONE') != 'PROHIBITED'")

        if exclude_hff:
            clauses.append("category != '건강기능식품' AND COALESCE(legal_warning_law, '') NOT LIKE '%건강기능식품%'")

        if category and category != "전체":
            clauses.append("category = ?")
            params.append(category)

        if query.strip():
            like = f"%{query.strip()}%"
            clauses.append("(name LIKE ? OR brand LIKE ? OR category LIKE ? OR naver_matched_title LIKE ?)")
            params.extend([like, like, like, like])

        if only_on_sale:
            clauses.append("is_on_sale = 1")

        if only_watched:
            clauses.append("is_watched = 1")

        if grade and grade in ("S", "A", "B", "C"):
            clauses.append("grade = ?")
            params.append(grade)

        if min_profit is not None:
            clauses.append("net_profit >= ?")
            params.append(int(min_profit))

        if min_liquidity is not None and int(min_liquidity) > 0:
            clauses.append("COALESCE(liquidity_score, 0) >= ?")
            params.append(int(min_liquidity))

        where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""

        daangn_margin_expr = (
            "(COALESCE(daangn_demand_score, 0) * (0.55 + 0.45 * ("
            "CASE WHEN net_margin_rate <= 0 THEN 0.0 "
            "WHEN net_margin_rate >= 25.0 THEN 1.0 "
            "ELSE net_margin_rate / 25.0 END))) DESC, "
            "COALESCE(daangn_demand_score, 0) DESC, net_margin_rate DESC, net_profit DESC"
        )
        sort_map = {
            "daangn_margin_desc": daangn_margin_expr,
            "daangn_desc": "COALESCE(daangn_demand_score, 0) DESC, net_margin_rate DESC, net_profit DESC",
            "profit_desc": "net_profit DESC, deal_score DESC",
            "margin_desc": "net_margin_rate DESC, net_profit DESC",
            "liquidity_desc": "liquidity_score DESC, net_profit DESC",
            "score_desc": "deal_score DESC, net_profit DESC",
            "spread_desc": "gross_spread DESC, net_profit DESC",
            "price_asc": "COALESCE(NULLIF(costco_offline_price, 0), costco_price) ASC",
            "updated_desc": "updated_at DESC",
        }
        order_sql = sort_map.get(sort, sort_map["profit_desc"])

        with self._lock, self._connect() as conn:
            rows = conn.execute(
                f"SELECT * FROM products {where_sql} ORDER BY {order_sql} LIMIT ?",
                [*params, int(limit)],
            ).fetchall()
            return [self._row_to_product(r) for r in rows]

    def update_product_fields(self, product_id: int, fields: dict[str, Any]) -> dict[str, Any] | None:
        allowed_cols = {
            "costco_offline_price",
            "offline_price_source",
            "offline_price_date",
            "offline_price_tag_url",
            "offline_source_url",
            "costco_price",
            "is_watched",
            "user_note",
            "manual_override",
            "filter_status",
            "filter_category",
            "exclude_reason",
            "expected_sale_price",
            "net_profit",
            "net_margin_rate",
            "gross_spread",
            "grade",
            "deal_score",
            "naver_lowest_price",
            "naver_median_price",
            "naver_match_confidence",
            "naver_matched_title",
            "naver_matched_mall",
            "naver_matched_url",
            "naver_matched_image",
            "naver_top_matches_json",
            "naver_source",
            "daangn_listing_count",
            "daangn_excluded_used_count",
            "daangn_min_price",
            "daangn_median_price",
            "daangn_avg_price",
            "daangn_top_listings_json",
            "daangn_search_url",
            "sale_price_source",
            "legal_warning_level",
            "legal_warning_badge",
            "legal_warning_law",
            "legal_warning_message",
            "naver_purchase_count",
            "naver_review_count",
            "naver_keep_count",
            "naver_demand_score",
            "daangn_total_listings",
            "daangn_recent_14d_count",
            "daangn_demand_score",
            "liquidity_score",
            "liquidity_label",
            "last_synced_at",
        }
        updates = {k: v for k, v in fields.items() if k in allowed_cols}
        if not updates:
            return self.get_product(product_id)

        updates["updated_at"] = utc_now_iso()
        set_clause = ", ".join(f"{k}=?" for k in updates.keys())
        values = list(updates.values()) + [product_id]
        with self._lock, self._connect() as conn:
            conn.execute(f"UPDATE products SET {set_clause} WHERE id=?", values)
        return self.get_product(product_id)

    def delete_product(self, product_id: int) -> bool:
        with self._lock, self._connect() as conn:
            cur = conn.execute("DELETE FROM products WHERE id=?", (product_id,))
            return cur.rowcount > 0

    def clear_unwatched_samples(self) -> int:
        """실시간 수집 성공 시 체험용 샘플 상품(미찜)을 정리하여 실제 데이터만 표시."""
        with self._lock, self._connect() as conn:
            cur = conn.execute("DELETE FROM products WHERE source_type='sample' AND is_watched=0")
            return cur.rowcount

    def count_live_products(self) -> int:
        with self._lock, self._connect() as conn:
            row = conn.execute(
                "SELECT COUNT(*) AS cnt FROM products WHERE source_type='costco_online_live'"
            ).fetchone()
            return int(row["cnt"]) if row else 0

    def count_products(self) -> int:
        with self._lock, self._connect() as conn:
            row = conn.execute("SELECT COUNT(*) AS cnt FROM products").fetchone()
            return int(row["cnt"]) if row else 0

    def get_summary_stats(
        self,
        only_verified_store: bool = False,
        only_daangn_verified: bool = False,
    ) -> dict[str, Any]:
        store_clause = " AND costco_offline_price IS NOT NULL AND costco_offline_price > 0" if only_verified_store else ""
        if only_daangn_verified:
            store_clause += " AND COALESCE(daangn_listing_count, 0) > 0 AND COALESCE(daangn_min_price, 0) > 0"
        with self._lock, self._connect() as conn:
            total = conn.execute("SELECT COUNT(*) FROM products").fetchone()[0]
            allowed = conn.execute(
                f"SELECT COUNT(*) FROM products WHERE filter_status='allowed'{store_clause}"
            ).fetchone()[0]
            profitable = conn.execute(
                f"SELECT COUNT(*) FROM products WHERE filter_status='allowed' AND net_profit > 0{store_clause}"
            ).fetchone()[0]
            excluded_perishable = conn.execute(
                "SELECT COUNT(*) FROM products WHERE filter_status='excluded' AND filter_category='PERISHABLE'"
            ).fetchone()[0]
            excluded_bulky = conn.execute(
                "SELECT COUNT(*) FROM products WHERE filter_status='excluded' AND filter_category='BULKY'"
            ).fetchone()[0]
            excluded_other = conn.execute(
                "SELECT COUNT(*) FROM products WHERE filter_status='excluded' AND filter_category NOT IN ('PERISHABLE','BULKY')"
            ).fetchone()[0]
            s_grade = conn.execute(
                f"SELECT COUNT(*) FROM products WHERE filter_status='allowed' AND grade='S'{store_clause}"
            ).fetchone()[0]
            a_grade = conn.execute(
                f"SELECT COUNT(*) FROM products WHERE filter_status='allowed' AND grade='A'{store_clause}"
            ).fetchone()[0]
            watched = conn.execute("SELECT COUNT(*) FROM products WHERE is_watched=1").fetchone()[0]
            top_profit_row = conn.execute(
                f"SELECT MAX(net_profit) FROM products WHERE filter_status='allowed'{store_clause}"
            ).fetchone()
            top_profit = int(top_profit_row[0] or 0) if top_profit_row else 0

            cat_rows = conn.execute(
                f"""
                SELECT category, COUNT(*) AS cnt
                FROM products
                WHERE filter_status='allowed' AND net_profit > 0{store_clause}
                GROUP BY category
                ORDER BY cnt DESC
                """
            ).fetchall()
            categories = [{"name": r["category"], "count": r["cnt"]} for r in cat_rows]

            last_sync = conn.execute("SELECT * FROM sync_logs ORDER BY id DESC LIMIT 1").fetchone()
            return {
                "total_products": total,
                "allowed_count": allowed,
                "profitable_count": profitable,
                "excluded_count": excluded_perishable + excluded_bulky + excluded_other,
                "excluded_perishable": excluded_perishable,
                "excluded_bulky": excluded_bulky,
                "excluded_other": excluded_other,
                "s_grade_count": s_grade,
                "a_grade_count": a_grade,
                "watched_count": watched,
                "top_profit": top_profit,
                "categories": categories,
                "last_sync": dict(last_sync) if last_sync else None,
            }

    # ---------- Trade Ledger (매입·판매 장부) ----------
    def list_ledger(self) -> dict[str, Any]:
        with self._lock, self._connect() as conn:
            rows = conn.execute("SELECT * FROM trade_ledger ORDER BY id DESC").fetchall()
            items = [dict(r) for r in rows]

        total_invested = 0
        realized_profit = 0
        expected_inventory_profit = 0
        sold_count = 0
        stocked_count = 0

        for it in items:
            qty = max(1, int(it.get("quantity") or 1))
            buy_total = int(it["buy_price"]) * qty
            costs = (int(it.get("shipping_cost") or 0) + int(it.get("fee_cost") or 0)) * qty
            if it["status"] == "sold" and it["actual_sell_price"] is not None:
                profit = int(it["actual_sell_price"]) * qty - buy_total - costs
                it["profit"] = profit
                realized_profit += profit
                sold_count += qty
            else:
                target = int(it.get("target_sell_price") or 0)
                est_profit = (target * qty - buy_total - costs) if target > 0 else 0
                it["profit"] = est_profit
                expected_inventory_profit += est_profit
                total_invested += buy_total
                stocked_count += qty

        return {
            "items": items,
            "summary": {
                "stocked_count": stocked_count,
                "sold_count": sold_count,
                "inventory_invested": total_invested,
                "realized_profit": realized_profit,
                "expected_inventory_profit": expected_inventory_profit,
            },
        }

    def add_ledger_entry(self, entry: dict[str, Any]) -> dict[str, Any]:
        now = utc_now_iso()
        status = entry.get("status", "stocked")
        actual_sell = entry.get("actual_sell_price")
        sold_at = now if status == "sold" else None
        with self._lock, self._connect() as conn:
            cur = conn.execute(
                """
                INSERT INTO trade_ledger (
                    product_id, product_name, buy_price, target_sell_price, actual_sell_price,
                    shipping_cost, fee_cost, quantity, status, channel, memo, bought_at, sold_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    entry.get("product_id"),
                    entry["product_name"],
                    int(entry["buy_price"]),
                    int(entry.get("target_sell_price") or 0),
                    int(actual_sell) if actual_sell not in (None, "") else None,
                    int(entry.get("shipping_cost") or 0),
                    int(entry.get("fee_cost") or 0),
                    max(1, int(entry.get("quantity") or 1)),
                    status,
                    entry.get("channel", "당근 직거래"),
                    entry.get("memo", ""),
                    now,
                    sold_at,
                    now,
                ),
            )
            row = conn.execute("SELECT * FROM trade_ledger WHERE id=?", (cur.lastrowid,)).fetchone()
            return dict(row)

    def update_ledger_entry(self, entry_id: int, updates: dict[str, Any]) -> dict[str, Any] | None:
        allowed = {
            "buy_price",
            "target_sell_price",
            "actual_sell_price",
            "shipping_cost",
            "fee_cost",
            "quantity",
            "status",
            "channel",
            "memo",
        }
        fields = {k: v for k, v in updates.items() if k in allowed}
        if not fields:
            return None
        now = utc_now_iso()
        fields["updated_at"] = now
        if fields.get("status") == "sold":
            fields["sold_at"] = now
        set_sql = ", ".join(f"{k}=?" for k in fields.keys())
        with self._lock, self._connect() as conn:
            conn.execute(f"UPDATE trade_ledger SET {set_sql} WHERE id=?", [*fields.values(), entry_id])
            row = conn.execute("SELECT * FROM trade_ledger WHERE id=?", (entry_id,)).fetchone()
            return dict(row) if row else None

    def delete_ledger_entry(self, entry_id: int) -> bool:
        with self._lock, self._connect() as conn:
            cur = conn.execute("DELETE FROM trade_ledger WHERE id=?", (entry_id,))
            return cur.rowcount > 0

    # ---------- Sync Logs ----------
    def add_sync_log(self, log: dict[str, Any]) -> None:
        with self._lock, self._connect() as conn:
            conn.execute(
                """
                INSERT INTO sync_logs (
                    source, status, total_fetched, allowed_count, excluded_count,
                    matched_count, message, started_at, finished_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    log["source"],
                    log["status"],
                    int(log.get("total_fetched", 0)),
                    int(log.get("allowed_count", 0)),
                    int(log.get("excluded_count", 0)),
                    int(log.get("matched_count", 0)),
                    log.get("message", ""),
                    log["started_at"],
                    log["finished_at"],
                ),
            )

    def list_sync_logs(self, limit: int = 10) -> list[dict[str, Any]]:
        with self._lock, self._connect() as conn:
            rows = conn.execute(
                "SELECT * FROM sync_logs ORDER BY id DESC LIMIT ?", (int(limit),)
            ).fetchall()
            return [dict(r) for r in rows]
