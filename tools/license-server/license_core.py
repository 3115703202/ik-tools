#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
IK 卡密核心：编码 / 签名 / 校验。纯标准库，App 侧 Java 实现与这里逐字节一致。

卡密格式（v1）
    IK1-XXXX-XXXX-...    Crockford Base32（去掉 I L O U），4 字符一组

二进制结构（大端）
    [0]      ver       = 1
    [1]      kind      = 0 本体 / 1 插件
    [2]      plen      插件 id 长度（本体为 0）
    [3..]    pluginId  ASCII
    [..]     days      有效天数 uint16，0 = 永久
    [..]     serial    uint32
    [..]     issued    签发日（epoch day）uint32
    末尾 10 字节  = HMAC-SHA256(secret, 前面全部)[:10]

为什么不是 RSA：卡密要能手抄，RSA-2048 签名一段就是 400+ 字符。
这里用「紧凑 payload + 截断 HMAC（80 bit）」配合在线兜底：
离线能立刻验出真伪和期限，联网时服务器还能封卡、核对绑定设备。
"""

import base64
import hashlib
import hmac
import os
import struct
import time

VER = 1
KIND_BODY = 0
KIND_PLUGIN = 1
SIG_LEN = 10
PREFIX = "IK1"

# 默认测试密钥。正式发卡前换掉：python3 license_core.py --gen-secret
DEFAULT_SECRET = b"ik-tools-license-v1-test-2026-please-replace"

_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"   # Crockford
_INDEX = {c: i for i, c in enumerate(_ALPHABET)}
# 用户手抄常见混淆
_ALIAS = {"I": "1", "L": "1", "O": "0", "U": "V", "i": "1", "l": "1", "o": "0", "u": "V"}


def b32encode(data: bytes) -> str:
    bits = 0
    value = 0
    out = []
    for byte in data:
        value = (value << 8) | byte
        bits += 8
        while bits >= 5:
            bits -= 5
            out.append(_ALPHABET[(value >> bits) & 0x1F])
    if bits > 0:
        out.append(_ALPHABET[(value << (5 - bits)) & 0x1F])
    return "".join(out)


def b32decode(text: str) -> bytes:
    text = "".join(_ALIAS.get(c, c) for c in text.upper() if not c.isspace() and c != "-")
    value = 0
    bits = 0
    out = bytearray()
    for c in text:
        if c not in _INDEX:
            raise ValueError("卡密里有不认识的字符：%s" % c)
        value = (value << 5) | _INDEX[c]
        bits += 5
        if bits >= 8:
            bits -= 8
            out.append((value >> bits) & 0xFF)
    return bytes(out)


def today_day() -> int:
    return int(time.time() // 86400)


def _mac(secret: bytes, payload: bytes) -> bytes:
    return hmac.new(secret, payload, hashlib.sha256).digest()[:SIG_LEN]


def build_payload(kind: int, plugin: str, days: int, serial: int, issued: int) -> bytes:
    plugin = plugin or ""
    raw = plugin.encode("utf-8")
    if len(raw) > 40:
        raise ValueError("插件 id 太长（最多 40 字节）")
    if days < 0 or days > 65535:
        raise ValueError("天数超出范围（0–65535，0 表示永久）")
    body = struct.pack(">BB", VER, kind) + bytes([len(raw)]) + raw
    body += struct.pack(">HII", days, serial & 0xFFFFFFFF, issued & 0xFFFFFFFF)
    return body


def make_code(secret: bytes, kind: int, plugin: str = "", days: int = 30,
              serial: int = None, issued: int = None) -> str:
    if serial is None:
        serial = int.from_bytes(os.urandom(4), "big")
    if issued is None:
        issued = today_day()
    payload = build_payload(kind, plugin, days, serial, issued)
    raw = payload + _mac(secret, payload)
    text = b32encode(raw)
    groups = [text[i:i + 4] for i in range(0, len(text), 4)]
    return PREFIX + "-" + "-".join(groups)


def parse_code(secret: bytes, code: str) -> dict:
    """验签并解析。返回 dict；失败抛 ValueError，消息可以直接给用户看。"""
    raw_text = (code or "").strip()
    if not raw_text:
        raise ValueError("卡密是空的")
    body = raw_text
    if body.upper().startswith(PREFIX):
        body = body[len(PREFIX):]
    raw = b32decode(body)
    if len(raw) < 2 + 1 + 2 + 4 + 4 + SIG_LEN:
        raise ValueError("卡密长度不对，可能少抄了一段")
    payload, sig = raw[:-SIG_LEN], raw[-SIG_LEN:]
    if _mac(secret, payload) != sig:
        raise ValueError("卡密校验不通过：请检查有没有抄错字符，或这张卡不是 IK 发的")
    ver, kind, plen = payload[0], payload[1], payload[2]
    if ver != VER:
        raise ValueError("卡密版本不认识：%d" % ver)
    pos = 3
    plugin = payload[pos:pos + plen].decode("utf-8", "replace")
    pos += plen
    days, serial, issued = struct.unpack(">HII", payload[pos:pos + 10])
    expire = 0 if days == 0 else issued + days
    return {
        "kind": kind,
        "plugin": plugin,
        "days": days,
        "serial": serial,
        "issued": issued,
        "expire": expire,
        "permanent": days == 0,
    }


def active(secret: bytes, code: str, plugin: str = "", now_day: int = None) -> dict:
    """校验 + 判断此刻是否有效。失败抛 ValueError。"""
    info = parse_code(secret, code)
    now = today_day() if now_day is None else now_day
    if info["kind"] == KIND_PLUGIN:
        if plugin and info["plugin"] and info["plugin"] != plugin:
            raise ValueError("这张卡是给插件 %s 的，不是 %s" % (info["plugin"], plugin))
    if not info["permanent"] and now > info["expire"]:
        raise ValueError("这张卡 %s 就到期了" % day_str(info["expire"]))
    info["left"] = 0 if info["permanent"] else max(0, info["expire"] - now)
    return info


def day_str(epoch_day: int) -> str:
    return time.strftime("%Y-%m-%d", time.gmtime(epoch_day * 86400))


def load_secret(path: str) -> bytes:
    if path and os.path.exists(path):
        with open(path, "rb") as f:
            data = f.read().strip()
            if data:
                return data
    return DEFAULT_SECRET


def gen_secret(path: str) -> bytes:
    data = base64.b32encode(os.urandom(24)).decode()
    with open(path, "wb") as f:
        f.write(data.encode())
    return data.encode()


if __name__ == "__main__":
    import sys
    secret = load_secret(os.path.join(os.path.dirname(__file__), "secret.txt"))
    if "--gen-secret" in sys.argv:
        s = gen_secret(os.path.join(os.path.dirname(__file__), "secret.txt"))
        print("新密钥（同时要写进 App 的 License 常量）：", s.decode())
        sys.exit(0)
    if "--demo" in sys.argv:
        samples = [
            ("本体 30 天", KIND_BODY, "", 30),
            ("本体 365 天", KIND_BODY, "", 365),
            ("本体永久", KIND_BODY, "", 0),
            ("house3d 30 天", KIND_PLUGIN, "house3d", 30),
            ("worldwar 30 天", KIND_PLUGIN, "worldwar", 30),
        ]
        for name, kind, plugin, days in samples:
            code = make_code(secret, kind, plugin, days)
            info = active(secret, code, plugin)
            print("%-16s %s  → 到期 %s" % (
                name, code, "永久" if info["permanent"] else day_str(info["expire"])))
