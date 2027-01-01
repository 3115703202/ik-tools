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
import hashlib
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

# 5.6.52 加固：管理口令失败锁定（ip → [连续失败次数, 解封时间戳]）
AUTH_FAIL = {}
# 5.6.52 加固：校验接口失败锁定（ip → [失败次数, 本轮起始, 解封时间戳]）
VERIFY_FAIL = {}
VERIFY_FAIL_WINDOW = 600      # 10 分钟一个统计窗口
VERIFY_FAIL_MAX = 30          # 窗口内失败 30 次锁 10 分钟
# 审计表只留最近这么多条
AUDIT_MAX = 5000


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
    last_ip      TEXT NOT NULL DEFAULT '',
    claimed_at   INTEGER NOT NULL DEFAULT 0,
    claim_ip     TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS idx_cards_plugin ON cards(plugin);
CREATE INDEX IF NOT EXISTS idx_cards_device ON cards(bound_device);
CREATE TABLE IF NOT EXISTS audit (
    id     INTEGER PRIMARY KEY AUTOINCREMENT,
    ts     INTEGER NOT NULL,
    ip     TEXT NOT NULL DEFAULT '',
    action TEXT NOT NULL DEFAULT '',
    target TEXT NOT NULL DEFAULT '',
    result TEXT NOT NULL DEFAULT '',
    detail TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS idx_audit_ts ON audit(ts);
"""


def init_db():
    with DB_LOCK, db() as conn:
        conn.executescript(SCHEMA)
        # 老库补列：官网体验卡池要记「谁什么时候领走的」
        cols = {r[1] for r in conn.execute("PRAGMA table_info(cards)")}
        if "claimed_at" not in cols:
            conn.execute("ALTER TABLE cards ADD COLUMN claimed_at INTEGER NOT NULL DEFAULT 0")
        if "claim_ip" not in cols:
            conn.execute("ALTER TABLE cards ADD COLUMN claim_ip TEXT NOT NULL DEFAULT ''")
        # 索引必须等列补齐后再建，否则老库启动就炸
        conn.execute("CREATE INDEX IF NOT EXISTS idx_cards_claim ON cards(claimed_at)")
        conn.execute("CREATE INDEX IF NOT EXISTS idx_cards_claim_ip ON cards(claim_ip)")
        conn.commit()


def audit(ip, action, target, result, detail=""):
    """写一条审计：谁、什么时候、做了什么、结果。只留最近 AUDIT_MAX 条。"""
    try:
        with DB_LOCK, db() as conn:
            conn.execute(
                "INSERT INTO audit(ts,ip,action,target,result,detail) VALUES(?,?,?,?,?,?)",
                (int(time.time()), str(ip or "")[:64], str(action)[:32],
                 str(target)[:128], str(result)[:16], str(detail)[:400]))
            conn.execute(
                "DELETE FROM audit WHERE id <= (SELECT COALESCE(MAX(id),0) FROM audit) - ?",
                (AUDIT_MAX,))
            conn.commit()
    except Exception:
        pass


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


# ------------------------------------------------- 官网体验卡（限时卡）
POOL_TAG = "官网体验池"


def fmt_code(key):
    """库里存的是去掉前缀和分隔符的裸串，给用户看的要还原成 IK1-XXXX-… 分组。"""
    s = (key or "").strip()
    if s.upper().startswith(L.PREFIX):
        s = s[len(L.PREFIX):]
    groups = [s[i:i + 4] for i in range(0, len(s), 4)]
    return L.PREFIX + "-" + "-".join(groups)


def make_pool(count, days, note="", out=None):
    """批量预生成体验卡：全部登记进库（require_bind=1），并写一份 JSON 给官网静态站。"""
    batch = time.strftime("%Y-%m-%d", time.localtime())
    cards = []
    for _ in range(max(1, min(int(count or 1), 2000))):
        code = L.make_code(SECRET, 0, "", days)
        info = L.parse_code(SECRET, code)
        store_card(code, info["kind"], "", info["days"], info["issued"], info["serial"],
                   info["expire"], info["permanent"], POOL_TAG + " · " + batch,
                   require_bind=1)
        cards.append({"code": code, "days": info["days"],
                      "expire": "" if info["permanent"] else L.day_str(info["expire"])})
    payload = {
        "batch": batch,
        "days": days,
        "count": len(cards),
        "expire": cards[0]["expire"] if cards else "",
        "note": note or ("每张 %d 天 · 仅 IK 本体 · 首次联网核对绑定设备" % days),
        "cards": cards,
    }
    if out:
        tmp = out + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(payload, f, ensure_ascii=False, indent=1)
            f.write("\n")
        os.replace(tmp, out)
    return payload


def claim_card(ip, day_seconds=86400):
    """从体验池里发一张：同一 IP 一天内只给一张，同一张卡只发一次。"""
    now = int(time.time())
    today = L.today_day()
    with DB_LOCK, db() as conn:
        again = conn.execute(
            "SELECT code,days,expire FROM cards WHERE claim_ip=? AND claimed_at>? "
            "ORDER BY claimed_at DESC LIMIT 1", (ip, now - day_seconds)).fetchone()
        if again:
            left = 0 if not again["expire"] else max(0, again["expire"] - today)
            return 200, {"ok": True, "code": fmt_code(again["code"]), "days": again["days"],
                         "left": left, "again": True,
                         "expire": "" if not again["expire"] else L.day_str(again["expire"]),
                         "reason": "你刚领过一张，就是下面这张；同一台机器一天只发一张"}
        for _ in range(3):
            row = conn.execute(
                "SELECT code,days,expire FROM cards WHERE claimed_at=0 AND revoked=0 "
                "AND note LIKE ? ORDER BY serial LIMIT 1", (POOL_TAG + "%",)).fetchone()
            if not row:
                return 404, {"ok": False, "reason": "这批体验卡已经发完了，等下一批"}
            cur = conn.execute("UPDATE cards SET claimed_at=?, claim_ip=? "
                               "WHERE code=? AND claimed_at=0", (now, ip, row["code"]))
            conn.commit()
            if cur.rowcount:
                left = 0 if not row["expire"] else max(0, row["expire"] - today)
                return 200, {"ok": True, "code": fmt_code(row["code"]), "days": row["days"],
                             "left": left, "again": False,
                             "expire": "" if not row["expire"] else L.day_str(row["expire"]),
                             "reason": ""}
        return 429, {"ok": False, "reason": "领的人太多，稍等几秒再点一次"}


def pool_left():
    with DB_LOCK, db() as conn:
        return conn.execute("SELECT COUNT(*) FROM cards WHERE claimed_at=0 AND revoked=0 "
                            "AND note LIKE ?", (POOL_TAG + "%",)).fetchone()[0]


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
        self.send_header("Content-Security-Policy",
                         "default-src 'self'; script-src 'self' 'unsafe-inline'; "
                         "style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
                         "connect-src 'self'; font-src 'self'; object-src 'none'; "
                         "base-uri 'none'; frame-ancestors 'none'; form-action 'none'")
        self.send_header("Permissions-Policy",
                         "geolocation=(), microphone=(), camera=(), payment=()")
        self.send_header("Cross-Origin-Opener-Policy", "same-origin")
        self.send_header("Cross-Origin-Resource-Policy", "same-origin")
        self.send_header("X-XSS-Protection", "0")
        if (self.headers.get("X-Forwarded-Proto") or "").lower() == "https":
            self.send_header("Strict-Transport-Security", "max-age=31536000")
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
        """管理口令校验 + 失败锁定：同一 IP 连错 5 次锁 5 分钟，再错翻倍，最多 1 小时。"""
        ip = self.client_address[0]
        now = time.time()
        st = AUTH_FAIL.get(ip) or [0, 0.0]
        if st[1] > now:
            self._retry = int(st[1] - now) + 1
            return False
        tok = self.headers.get("Authorization") or ""
        if tok.lower().startswith("bearer "):
            tok = tok[7:].strip()
        if not tok:
            tok = (self.headers.get("X-Admin-Token") or "").strip()
        ok = bool(ADMIN_TOKEN) and hmac.compare_digest(tok, ADMIN_TOKEN)
        self._retry = 0
        if ok:
            AUTH_FAIL.pop(ip, None)
            return True
        n = int(st[0] or 0) + 1
        wait = 0
        if n >= 5:
            wait = min(3600, 300 * (2 ** (n - 5)))
            AUTH_FAIL[ip] = [0, now + wait]
        else:
            AUTH_FAIL[ip] = [n, 0.0]
        if len(AUTH_FAIL) > 4096:
            for k in [k for k, v in AUTH_FAIL.items() if v[1] and v[1] <= now]:
                AUTH_FAIL.pop(k, None)
        audit(ip, "auth", "-", "fail", "attempt=%d lock=%ds" % (n, wait))
        return False

    def _deny(self):
        """口令不对 → 401；处于锁定期 → 429 带 Retry-After。"""
        if getattr(self, "_retry", 0) > 0:
            return self._send(429, {"error": "too many attempts", "retry": self._retry},
                              extra={"Retry-After": str(self._retry)})
        return self._send(401, {"error": "unauthorized"})

    def _csrf_ok(self):
        """写操作必须带自定义头：跨站表单/图片伪造不出这个头，等于一道 CSRF 闸。"""
        return (self.headers.get("X-IK-Request") or "").strip() == "admin"

    def _confirm_ok(self):
        """作废 / 解绑 / 导入这类破坏性操作，必须显式 confirm。"""
        return (self.headers.get("X-IK-Confirm") or "").strip().lower() in ("yes", "1", "true")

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
        if path == "/api/audit":
            if not self._auth():
                return self._deny()
            qs = parse_qs(urlparse(self.path).query)
            limit = min(500, max(1, int(qs.get("limit", ["100"])[0] or 100)))
            act = (qs.get("action", [""])[0] or "").strip()
            with DB_LOCK, db() as conn:
                if act:
                    rows = [dict(r) for r in conn.execute(
                        "SELECT * FROM audit WHERE action=? ORDER BY id DESC LIMIT ?", (act, limit))]
                    total = conn.execute("SELECT COUNT(*) c FROM audit").fetchone()["c"]
                else:
                    rows = [dict(r) for r in conn.execute(
                        "SELECT * FROM audit ORDER BY id DESC LIMIT ?", (limit,))]
                    total = conn.execute("SELECT COUNT(*) c FROM audit").fetchone()["c"]
            return self._send(200, {"rows": rows, "total": total})

        if path.startswith("/api/cards"):
            if not self._auth():
                return self._deny()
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
        if path == "/api/pool":
            # 公开：官网想知道这批体验卡还剩几张（不暴露卡号）
            with DB_LOCK, db() as conn:
                row = conn.execute(
                    "SELECT days, MAX(expire) FROM cards WHERE note LIKE ?",
                    (POOL_TAG + "%",)).fetchone()
            return self._send(200, {"left": pool_left(),
                                    "days": (row[0] or 0) if row else 0,
                                    "expire": L.day_str(row[1]) if row and row[1] else ""})
        if path == "/api/stats":
            if not self._auth():
                return self._deny()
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
                                    "soon30": soon30,
                                    "fp": hashlib.sha256(ADMIN_TOKEN.encode()).hexdigest()[:8]})
        return self._send(404, {"error": "not found"})

    def do_POST(self):
        path = self.path.split("?")[0]
        if path not in ("/api/verify", "/api/claim"):
            if not self._auth():
                return self._deny()
            if not self._csrf_ok():
                audit(self.client_address[0], "csrf", path, "block")
                return self._send(403, {"error": "missing X-IK-Request header"})
            if path in ("/api/revoke", "/api/revoke_off", "/api/rebind", "/api/import") \
                    and not self._confirm_ok():
                audit(self.client_address[0], "confirm", path, "block")
                return self._send(403, {"error": "confirm required"})
        if not self._rate_ok():
            return self._send(429, {"valid": False, "reason": "请求太频繁，稍后再试"})
        body = self._json_body()

        if path == "/api/verify":
            ip = self.client_address[0]
            now = time.time()
            vst = VERIFY_FAIL.get(ip) or [0, now, 0.0]
            if vst[2] > now:
                return self._send(429, {"valid": False, "reason": "失败次数过多，稍后再试",
                                        "retry": int(vst[2] - now) + 1})
            code = body.get("code") or body.get("key") or ""
            status, resp = do_verify(code, str(body.get("device") or ""),
                                     str(body.get("plugin") or ""), ip)
            if not resp.get("valid"):
                if now - vst[1] > VERIFY_FAIL_WINDOW:
                    vst = [0, now, 0.0]
                n = vst[0] + 1
                lock = now + VERIFY_FAIL_WINDOW if n >= VERIFY_FAIL_MAX else 0.0
                VERIFY_FAIL[ip] = [n, vst[1], lock]
                if lock:
                    audit(ip, "verify", mask(code), "lock", "fail=%d" % n)
            else:
                VERIFY_FAIL.pop(ip, None)
            print("  verify %s → %s" % (mask(code), resp.get("valid")), flush=True)
            return self._send(status, resp)

        if path == "/api/claim":
            ip = self.client_address[0]
            status, resp = claim_card(ip)
            audit(ip, "claim", "pool", "ok" if resp.get("ok") else "empty",
                  ("again" if resp.get("again") else "issued"))
            print("  claim %s → %s" % (ip, "ok" if resp.get("ok") else resp.get("reason")),
                  flush=True)
            return self._send(status, resp)

        if path == "/api/issue":
            kind = 1 if str(body.get("kind", "body")) in ("1", "plugin") else 0
            plugin = str(body.get("plugin") or "")
            # 注意：days=0 是「永久」，不能用 `or 30` 兜底（会把永久卡发成 30 天）
            _d = body.get("days", 30)
            days = 30 if _d is None or str(_d).strip() == "" else int(_d)
            count = int(body.get("count") or 1)
            if kind == 0:
                plugin = ""
            if kind == 1 and not plugin:
                return self._send(400, {"error": "发插件卡必须填插件 id"})
            if days < 0 or days > 65535:
                return self._send(400, {"error": "天数 0–65535，0 表示永久"})
            cards = issue(kind, plugin, days, count, str(body.get("note") or ""),
                          int(body.get("require_bind") or 0))
            audit(self.client_address[0], "issue",
                  ("plugin:" + plugin) if kind else "body", "ok",
                  "count=%d days=%d" % (len(cards), days))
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
            audit(self.client_address[0], "revoke" if on else "revoke_off",
                  "%d codes" % len(codes), "ok", "changed=%d" % n)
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
            audit(self.client_address[0], "import", "%d codes" % len(ok), "ok",
                  "failed=%d" % len(bad))
            return self._send(200, {"imported": len(ok), "failed": bad})

        if path == "/api/rebind":
            code = info_code(body.get("code") or "")
            with DB_LOCK, db() as conn:
                cur = conn.execute("UPDATE cards SET bound_device='' WHERE code=?", (code,))
                conn.commit()
            audit(self.client_address[0], "rebind", mask(code), "ok",
                  "changed=%d" % cur.rowcount)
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
    ap.add_argument("--make-pool", type=int, default=0,
                    help="批量预生成官网体验卡，生成完就退出（不起服务）")
    ap.add_argument("--pool-days", type=int, default=7, help="体验卡天数，默认 7")
    ap.add_argument("--pool-out", default="", help="体验卡清单 JSON 输出路径（给官网静态站用）")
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
    # 5.6.52 加固：密钥 / 口令 / 数据库统一收成 600，别的用户读不到
    for _p in (SECRET_PATH, TOKEN_PATH, DB_PATH):
        try:
            if os.path.exists(_p):
                os.chmod(_p, 0o600)
        except Exception:
            pass
    fp = hashlib.sha256(ADMIN_TOKEN.encode()).hexdigest()[:8]
    if args.make_pool:
        p = make_pool(args.make_pool, args.pool_days, "", args.pool_out or None)
        print("体验卡池已生成：%d 张 · %d 天 · 统一到期 %s" % (p["count"], p["days"], p["expire"]))
        if args.pool_out:
            print("清单已写到 %s（官网 fetch 它就行，别放仓库根以外的地方）" % args.pool_out)
        return
    srv = ThreadingHTTPServer((args.host, args.port), Handler)
    print("IK 发卡后台已启动：http://%s:%d  管理页 /admin" % (args.host, args.port))
    print("管理口令在 %s（别外传），指纹 %s（对页面上显示的前 8 位即可）" % (TOKEN_PATH, fp))
    print("加固项：口令失败锁定 / 校验失败锁定 / 写操作 CSRF 头 / 审计日志 / CSP 头")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\n已停止")


if __name__ == "__main__":
    main()
