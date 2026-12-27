#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
IK 发卡后台（零依赖：标准库 http.server + sqlite3）

跑起来：
    cd tools/license-server
    python3 server.py --port 8787

App 端在「我的 → 卡密激活 → 设置发卡服务器地址」填 http://<这台机器>:8787，
点「联网核对一次」就会带上卡密和设备号来问一次。

接口
    POST /api/verify    {code, device, plugin}     → {valid, reason, kind, plugin, expire, left, permanent}
    POST /api/issue     {kind, plugin, days, count, note, require_bind}  （管理）
    GET  /api/cards                               （管理）全部卡 + 用量
    POST /api/revoke    {code} / {codes:[]}        （管理）作废
    POST /api/revoke_off{code}                     （管理）解封
    POST /api/import    {codes:[]}                 （管理）把手上已有的卡登记进库
    GET  /api/stats                                （管理）汇总
管理鉴权：请求头 Authorization: Bearer <admin_token>
    token 首次启动自动生成到 admin_token.txt，别外传；用 --token 可指定。
"""
import argparse
import hmac
import json
import os
import re
import sqlite3
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

import license_core as L

HERE = os.path.dirname(os.path.abspath(__file__))
DB_PATH = os.path.join(HERE, "licenses.db")
SECRET_PATH = os.path.join(HERE, "secret.txt")
TOKEN_PATH = os.path.join(HERE, "admin_token.txt")
ADMIN_PAGE = os.path.join(HERE, "admin.html")

SECRET = None
ADMIN_TOKEN = ""
DB_LOCK = threading.Lock()

# 每个 IP 每分钟允许的校验次数：卡密是「离线也能验」的，这里只挡批量扫卡
RATE_PER_MIN = 60
RATE = {}


# ---------------------------------------------------------------- 数据库
def db():
    conn = sqlite3.connect(DB_PATH, timeout=8)
    conn.row_factory = sqlite3.Row
    return conn


SCHEMA = """
CREATE TABLE IF NOT EXISTS cards (
    code         TEXT PRIMARY KEY,
    kind         INTEGER NOT NULL,
    plugin       TEXT NOT NULL DEFAULT '',
    days         INTEGER NOT NULL,
    issued       INTEGER NOT NULL,
    serial       INTEGER NOT NULL,
    expire       INTEGER NOT NULL,
    permanent    INTEGER NOT NULL DEFAULT 0,
    revoked      INTEGER NOT NULL DEFAULT 0,
    revoke_note  TEXT NOT NULL DEFAULT '',
    bound_device TEXT NOT NULL DEFAULT '',
    require_bind INTEGER NOT NULL DEFAULT 0,
    note         TEXT NOT NULL DEFAULT '',
    created_at   INTEGER NOT NULL DEFAULT 0,
    used_count   INTEGER NOT NULL DEFAULT 0,
    last_seen    INTEGER NOT NULL DEFAULT 0,
    last_ip      TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS idx_cards_plugin ON cards(plugin);
CREATE INDEX IF NOT EXISTS idx_cards_device ON cards(bound_device);
"""


def init_db():
    with DB_LOCK, db() as conn:
        conn.executescript(SCHEMA)


def mask(code):
    """日志里只留头尾，别把能用的卡打进日志。"""
    if not code or len(code) < 16:
        return "***"
    return code[:12] + "…" + code[-4:]


# ---------------------------------------------------------------- 业务
def do_verify(code, device="", plugin="", ip=""):
    """返回 (http_status, dict)。"""
    code = (code or "").strip()
    try:
        info = L.parse_code(SECRET, code)
    except ValueError as e:
        return 200, {"valid": False, "reason": str(e)}

    now = L.today_day()
    with DB_LOCK, db() as conn:
        row = conn.execute("SELECT * FROM cards WHERE code=?", (info_code(code),)).fetchone()
        if row is None:
            return 200, {"valid": False,
                         "reason": "这张卡没有在本站登记（可能是别处生成或已经作废的记录被清了）"}

        if row["revoked"]:
            return 200, {"valid": False, "reason": "这张卡已被发卡方作废"
                         + (("：" + row["revoke_note"]) if row["revoke_note"] else "")}
        if not info["permanent"] and now > info["expire"]:
            return 200, {"valid": False, "reason": "这张卡 %s 就到期了" % L.day_str(info["expire"])}
        if plugin and info["kind"] == L.KIND_PLUGIN and info["plugin"] and info["plugin"] != plugin:
            return 200, {"valid": False,
                         "reason": "这张卡是给插件 %s 的" % info["plugin"]}

        bound = row["bound_device"] or ""
        if bound and device and bound != device:
            return 200, {"valid": False, "reason": "这张卡已经绑在另一台设备上，不能在别的机器上用"}
        if not bound and device:
            conn.execute("UPDATE cards SET bound_device=? WHERE code=?", (device, row["code"]))
            bound = device

        conn.execute(
            "UPDATE cards SET used_count=used_count+1, last_seen=?, last_ip=? WHERE code=?",
            (int(time.time()), ip, row["code"]))
        conn.commit()

    return 200, {
        "valid": True,
        "reason": "",
        "kind": info["kind"],
        "plugin": info["plugin"],
        "expire": info["expire"],
        "expireStr": "" if info["permanent"] else L.day_str(info["expire"]),
        "left": 0 if info["permanent"] else max(0, info["expire"] - now),
        "permanent": info["permanent"],
        "bound": bool(bound),
    }


def info_code(code):
    """库里统一存「去掉 IK1 前缀、大写、只留字母数字」的规范化形态，避免抄错一个连字符就两行。"""
    body = (code or "").strip().upper()
    if body.startswith(L.PREFIX):
        body = body[len(L.PREFIX):]
    body = re.sub(r"[^0-9A-Z]", "", body)
    body = body.replace("I", "1").replace("L", "1").replace("O", "0").replace("U", "V")
    return body


def store_card(code, kind, plugin, days, issued, serial, expire, permanent,
               note="", require_bind=0):
    key = info_code(code)
    with DB_LOCK, db() as conn:
        conn.execute(
            "INSERT OR IGNORE INTO cards(code,kind,plugin,days,issued,serial,expire,permanent,"
            "note,require_bind,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
            (key, kind, plugin, days, issued, serial, expire, 1 if permanent else 0,
             note, 1 if require_bind else 0, int(time.time())))
        conn.commit()
    return key


def issue(kind, plugin, days, count, note="", require_bind=0):
    out = []
    for _ in range(max(1, min(int(count or 1), 500))):
        code = L.make_code(SECRET, kind, plugin, days)
        info = L.parse_code(SECRET, code)
        store_card(code, info["kind"], info["plugin"], info["days"], info["issued"],
                   info["serial"], info["expire"], info["permanent"], note, require_bind)
        out.append({"code": code,
                    "expire": "" if info["permanent"] else L.day_str(info["expire"]),
                    "plugin": info["plugin"], "kind": info["kind"], "days": info["days"]})
    return out


# ---------------------------------------------------------------- HTTP
class Handler(BaseHTTPRequestHandler):
    server_version = "IKLicense/1.1"

    # ---- 基础工具
    def _send(self, code, obj=None, body=None, ctype="application/json; charset=utf-8", extra=None):
        data = body if body is not None else json.dumps(obj, ensure_ascii=False).encode()
        if isinstance(data, str):
            data = data.encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "Authorization, Content-Type")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers()
        try:
            self.wfile.write(data)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def _json_body(self):
        try:
            n = int(self.headers.get("Content-Length") or 0)
            if n <= 0 or n > 65536:
                return {}
            return json.loads(self.rfile.read(n).decode("utf-8", "replace") or "{}")
        except Exception:
            return {}

    def _auth(self):
        tok = self.headers.get("Authorization") or ""
        if tok.lower().startswith("bearer "):
            tok = tok[7:].strip()
        if not tok:
            tok = (self.headers.get("X-Admin-Token") or "").strip()
        return bool(ADMIN_TOKEN) and hmac.compare_digest(tok, ADMIN_TOKEN)

    def _rate_ok(self):
        ip = self.client_address[0]
        now = int(time.time() // 60)
        hits = RATE.setdefault((ip, now), 0) + 1
        RATE[(ip, now)] = hits
        if len(RATE) > 4096:
            for k in [k for k in RATE if k[1] != now]:
                RATE.pop(k, None)
        return hits <= RATE_PER_MIN

    def log_message(self, fmt, *args):
        # 默认日志会把 URL 全打出来，这里只留方法 + 路径（不带查询串）
        sysmsg = "%s %s" % (self.command, self.path.split("?")[0])
        print("[%s] %s" % (time.strftime("%H:%M:%S"), sysmsg), flush=True)

    # ---- 路由
    def do_OPTIONS(self):
        self._send(204, body=b"")

    def do_GET(self):
        path = self.path.split("?")[0]
        if path in ("/", "/index.html"):
            return self._send(200, {"ok": True, "service": "ik-license", "time": int(time.time()),
                                    "admin": "/admin"}, )
        if path == "/admin":
            if not os.path.exists(ADMIN_PAGE):
                return self._send(404, {"error": "admin.html 不存在"})
            with open(ADMIN_PAGE, "rb") as f:
                return self._send(200, body=f.read(), ctype="text/html; charset=utf-8")
        if path == "/health":
            return self._send(200, {"ok": True})
        if path.startswith("/api/cards"):
            if not self._auth():
                return self._send(401, {"error": "unauthorized"})
            qs = parse_qs(urlparse(self.path).query)
            q = (qs.get("q", [""])[0] or "").strip().lower()
            st = (qs.get("state", [""])[0] or "").strip()
            limit = min(5000, max(1, int(qs.get("limit", ["2000"])[0] or 2000)))
            today = int(time.time() // 86400)
            where, args = [], []
            if q:
                where.append("(lower(code) LIKE ? OR lower(plugin) LIKE ? OR lower(note) LIKE ?"
                             " OR lower(bound_device) LIKE ?)")
                like = "%" + q + "%"
                args += [like, like, like, like]
            if st == "revoked":
                where.append("revoked=1")
            elif st == "expired":
                where.append("revoked=0 AND permanent=0 AND expire<?")
                args.append(today)
            elif st == "bound":
                where.append("revoked=0 AND bound_device<>''")
            elif st == "ok":
                where.append("revoked=0 AND (permanent=1 OR expire>=?)")
                args.append(today)
            sql = "SELECT * FROM cards"
            if where:
                sql += " WHERE " + " AND ".join(where)
            sql += " ORDER BY created_at DESC LIMIT ?"
            args.append(limit)
            with DB_LOCK, db() as conn:
                rows = [dict(r) for r in conn.execute(sql, args)]
                total = conn.execute("SELECT COUNT(*) c FROM cards").fetchone()["c"]
            for r in rows:
                r["code"] = self._pretty(r["code"])
            return self._send(200, {"cards": rows, "total": total, "matched": len(rows)})
        if path == "/api/stats":
            if not self._auth():
                return self._send(401, {"error": "unauthorized"})
            with DB_LOCK, db() as conn:
                total = conn.execute("SELECT COUNT(*) c FROM cards").fetchone()["c"]
                rev = conn.execute("SELECT COUNT(*) c FROM cards WHERE revoked=1").fetchone()["c"]
                bound = conn.execute(
                    "SELECT COUNT(*) c FROM cards WHERE bound_device<>''").fetchone()["c"]
                used = conn.execute("SELECT COUNT(*) c FROM cards WHERE used_count>0").fetchone()["c"]
                hits = conn.execute("SELECT COALESCE(SUM(used_count),0) s FROM cards").fetchone()["s"]
                per_kind = [dict(r) for r in conn.execute(
                    "SELECT kind, plugin, COUNT(*) n FROM cards GROUP BY kind, plugin")]
                today = int(time.time() // 86400)
                today_issued = conn.execute(
                    "SELECT COUNT(*) c FROM cards WHERE created_at>=?",
                    (int(time.time()) - 86400,)).fetchone()["c"]
                soon7 = conn.execute(
                    "SELECT COUNT(*) c FROM cards WHERE revoked=0 AND permanent=0"
                    " AND expire>=? AND expire<?", (today, today + 7)).fetchone()["c"]
                soon30 = conn.execute(
                    "SELECT COUNT(*) c FROM cards WHERE revoked=0 AND permanent=0"
                    " AND expire>=? AND expire<?", (today, today + 30)).fetchone()["c"]
            return self._send(200, {"total": total, "revoked": rev, "bound": bound,
                                    "used": used, "hits": hits, "perKind": per_kind,
                                    "todayIssued": today_issued, "soon7": soon7,
                                    "soon30": soon30})
        return self._send(404, {"error": "not found"})

    def do_POST(self):
        path = self.path.split("?")[0]
        if path != "/api/verify" and not self._auth():
            return self._send(401, {"error": "unauthorized"})
        if not self._rate_ok():
            return self._send(429, {"valid": False, "reason": "请求太频繁，稍后再试"})
        body = self._json_body()

        if path == "/api/verify":
            code = body.get("code") or body.get("key") or ""
            status, resp = do_verify(code, str(body.get("device") or ""),
                                     str(body.get("plugin") or ""), self.client_address[0])
            print("  verify %s → %s" % (mask(code), resp.get("valid")), flush=True)
            return self._send(status, resp)

        if path == "/api/issue":
            kind = 1 if str(body.get("kind", "body")) in ("1", "plugin") else 0
            plugin = str(body.get("plugin") or "")
            days = int(body.get("days") or 30)
            count = int(body.get("count") or 1)
            if kind == 0:
                plugin = ""
            if kind == 1 and not plugin:
                return self._send(400, {"error": "发插件卡必须填插件 id"})
            if days < 0 or days > 65535:
                return self._send(400, {"error": "天数 0–65535，0 表示永久"})
            cards = issue(kind, plugin, days, count, str(body.get("note") or ""),
                          int(body.get("require_bind") or 0))
            return self._send(200, {"cards": cards})

        if path in ("/api/revoke", "/api/revoke_off"):
            on = 1 if path == "/api/revoke" else 0
            codes = body.get("codes")
            if not codes:
                codes = [body.get("code") or ""]
            note = str(body.get("note") or "")
            n = 0
            with DB_LOCK, db() as conn:
                for c in codes:
                    cur = conn.execute(
                        "UPDATE cards SET revoked=?, revoke_note=? WHERE code=?",
                        (on, note if on else "", info_code(c)))
                    n += cur.rowcount
                conn.commit()
            return self._send(200, {"changed": n})

        if path == "/api/import":
            ok, bad = [], []
            for c in (body.get("codes") or []):
                try:
                    info = L.parse_code(SECRET, c)
                except ValueError as e:
                    bad.append({"code": c, "error": str(e)})
                    continue
                store_card(c, info["kind"], info["plugin"], info["days"], info["issued"],
                           info["serial"], info["expire"], info["permanent"],
                           str(body.get("note") or "导入"))
                ok.append(c)
            return self._send(200, {"imported": len(ok), "failed": bad})

        if path == "/api/rebind":
            code = info_code(body.get("code") or "")
            with DB_LOCK, db() as conn:
                cur = conn.execute("UPDATE cards SET bound_device='' WHERE code=?", (code,))
                conn.commit()
            return self._send(200, {"changed": cur.rowcount})

        return self._send(404, {"error": "not found"})

    @staticmethod
    def _pretty(key):
        groups = [key[i:i + 4] for i in range(0, len(key), 4)]
        return L.PREFIX + "-" + "-".join(groups)


# ---------------------------------------------------------------- 启动
def main():
    global SECRET, ADMIN_TOKEN
    ap = argparse.ArgumentParser(description="IK 发卡后台")
    ap.add_argument("--port", type=int, default=8787)
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--token", default="")
    ap.add_argument("--gen-secret", action="store_true",
                    help="生成新密钥（换密钥后所有旧卡立即失效，App 里的常量也要换）")
    args = ap.parse_args()

    if args.gen_secret:
        L.gen_secret(SECRET_PATH)
        print("已生成新密钥：%s" % SECRET_PATH)
    SECRET = L.load_secret(SECRET_PATH)
    if SECRET == L.DEFAULT_SECRET:
        print("!! 正在用默认测试密钥，正式发卡前请 --gen-secret 一次，并把新密钥同步进 App")

    if args.token:
        ADMIN_TOKEN = args.token
    elif os.path.exists(TOKEN_PATH):
        ADMIN_TOKEN = open(TOKEN_PATH, encoding="utf-8").read().strip()
    else:
        ADMIN_TOKEN = os.urandom(16).hex()
        with open(TOKEN_PATH, "w", encoding="utf-8") as f:
            f.write(ADMIN_TOKEN)
        os.chmod(TOKEN_PATH, 0o600)
    if len(ADMIN_TOKEN) < 16:
        raise SystemExit("管理口令太短，至少 16 位")

    init_db()
    srv = ThreadingHTTPServer((args.host, args.port), Handler)
    print("IK 发卡后台已启动：http://%s:%d  管理页 /admin" % (args.host, args.port))
    print("管理口令在 %s（别外传）" % TOKEN_PATH)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\n已停止")


if __name__ == "__main__":
    main()
