#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""插件清单（plugins.json）维护与 ECDSA 重签。

plugins.json 结构：{"payload": "<base64(payload-json)>", "signature": "<base64(ECDSA-SHA256)>"}
APK 端用内置公钥验 SHA256withECDSA，验签失败整份清单丢弃。

用法：
  plugin_catalog.py show
  plugin_catalog.py set --id fps --version 1.6 --url https://... --md5 <32hex> \
      --size 565041 --name "3D 枪战" --desc "..." [--notes https://...] \
      [--min-app 350] [--mirror https://...] [--bump] [--generated 2026-12-18]
  plugin_catalog.py verify
  plugin_catalog.py rollback --catalog 67          # 从 plugins-catalog{NN}.json 还原
  plugin_catalog.py dump --out /tmp/catalog.json   # 导出 payload 明文
"""
import argparse
import base64
import json
import os
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CATALOG = os.path.join(ROOT, "plugins.json")
KEY = os.path.join(os.path.dirname(ROOT), ".secrets", "catalog_ec.key")


def _load():
    with open(CATALOG, "r", encoding="utf-8") as f:
        wrapper = json.load(f)
    payload = json.loads(base64.b64decode(wrapper["payload"]).decode("utf-8"))
    return wrapper, payload


def _sign(payload):
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    with open(KEY, "rb") as f:
        key = serialization.load_pem_private_key(f.read(), password=None)
    if not isinstance(key, ec.EllipticCurvePrivateKey):
        raise SystemExit("catalog_ec.key 不是 EC 私钥")
    raw = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    der = key.sign(raw, ec.ECDSA(hashes.SHA256()))
    return {
        "payload": base64.b64encode(raw).decode("ascii"),
        "signature": base64.b64encode(der).decode("ascii"),
    }


def _verify(wrapper):
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    with open(KEY, "rb") as f:
        priv = serialization.load_pem_private_key(f.read(), password=None)
    pub = priv.public_key()
    raw = base64.b64decode(wrapper["payload"])
    sig = base64.b64decode(wrapper["signature"])
    pub.verify(sig, raw, ec.ECDSA(hashes.SHA256()))
    return json.loads(raw.decode("utf-8"))


def _write(wrapper):
    body = json.dumps(wrapper, ensure_ascii=False, indent=2)
    with open(CATALOG, "w", encoding="utf-8") as f:
        f.write(body)
        f.write("\n")


def cmd_show(_a):
    _w, p = _load()
    print("catalogVersion=%s minAppCode=%s generatedAt=%s plugins=%d"
          % (p.get("catalogVersion"), p.get("minAppCode"), p.get("generatedAt"), len(p.get("plugins", []))))
    for it in p.get("plugins", []):
        print("  %-12s %-9s %10d  %s" % (it.get("id"), it.get("version"), it.get("size", 0), it.get("url")))


def cmd_set(a):
    wrapper, p = _load()
    items = p.setdefault("plugins", [])
    old = None
    for it in items:
        if it.get("id") == a.id:
            old = dict(it)
            break
    changed = old is None or (a.version and old.get("version") != a.version) or \
              (a.url and old.get("url") != a.url) or (a.md5 and old.get("md5") != a.md5)
    entry = dict(old or {})
    entry["id"] = a.id
    if a.name:
        entry["name"] = a.name
    if a.desc:
        entry["desc"] = a.desc
    if a.size is not None:
        entry["size"] = a.size
    if a.md5:
        entry["md5"] = a.md5.lower()
    if a.url:
        entry["url"] = a.url
    entry["url2"] = a.mirror or ""
    if a.version:
        entry["version"] = a.version
    if a.min_app is not None:
        entry["minApp"] = a.min_app
    entry["deps"] = a.deps or ""
    if a.notes:
        entry["notes"] = a.notes
    # 保持原顺序，新插件追加到末尾
    for i, it in enumerate(items):
        if it.get("id") == a.id:
            items[i] = entry
            break
    else:
        items.append(entry)
    if a.bump and changed:
        p["catalogVersion"] = int(p.get("catalogVersion", 0)) + 1
    if a.generated:
        p["generatedAt"] = a.generated
    p.setdefault("minAppCode", a.min_app or 350)
    p["updated"] = a.generated or p.get("updated")
    new = _sign(p)
    _write(new)
    back = _verify(new)
    assert back["catalogVersion"] == p["catalogVersion"]
    print(json.dumps({
        "id": a.id,
        "changed": changed,
        "catalogVersion": p["catalogVersion"],
        "version": entry.get("version"),
        "size": entry.get("size"),
        "url": entry.get("url"),
        "verified": True,
    }, ensure_ascii=False))


def cmd_catver(_a):
    _w, p = _load()
    print(int(p.get("catalogVersion", 0)))


def cmd_verify(_a):
    _w, p = _load()
    back = _verify(_w)
    assert back == p, "payload 与签名不一致"
    print("verify OK  catalogVersion=%s plugins=%d" % (p.get("catalogVersion"), len(p.get("plugins", []))))
    # 再用 openssl 独立验一遍，确保与 APK 端算法一致
    pub = os.path.join("/tmp", "_catalog_pub.pem")
    with open(pub, "wb") as f:
        f.write(subprocess.check_output(["openssl", "ec", "-in", KEY, "-pubout"]))
    raw = base64.b64decode(_w["payload"])
    sig = base64.b64decode(_w["signature"])
    with open("/tmp/_catalog_payload.bin", "wb") as f:
        f.write(raw)
    with open("/tmp/_catalog_sig.bin", "wb") as f:
        f.write(sig)
    r = subprocess.run(["openssl", "dgst", "-sha256", "-verify", pub,
                        "-signature", "/tmp/_catalog_sig.bin", "/tmp/_catalog_payload.bin"],
                       capture_output=True, text=True)
    print("openssl:", (r.stdout or r.stderr).strip())
    return 0 if r.returncode == 0 else 1


def cmd_rollback(a):
    src = os.path.join(ROOT, "plugins-catalog%d.json" % a.catalog)
    if not os.path.exists(src):
        raise SystemExit("找不到 %s" % src)
    with open(src, "r", encoding="utf-8") as f:
        wrapper = json.load(f)
    payload = _verify(wrapper)
    _write(wrapper)
    print("rolled back to %s  catalogVersion=%s plugins=%d"
          % (os.path.basename(src), payload.get("catalogVersion"), len(payload.get("plugins", []))))
    print("注意：catalogVersion 不会自动回退，APK 只会认更新的清单；如需强制生效请配合插件重装。")


def cmd_dump(a):
    _w, p = _load()
    text = json.dumps(p, ensure_ascii=False, indent=2)
    if a.out:
        with open(a.out, "w", encoding="utf-8") as f:
            f.write(text)
        print("wrote", a.out)
    else:
        print(text)


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("show").set_defaults(fn=cmd_show)
    sub.add_parser("verify").set_defaults(fn=cmd_verify)
    sub.add_parser("catver").set_defaults(fn=cmd_catver)
    s = sub.add_parser("set")
    s.add_argument("--id", required=True)
    s.add_argument("--version")
    s.add_argument("--url")
    s.add_argument("--mirror")
    s.add_argument("--md5")
    s.add_argument("--size", type=int)
    s.add_argument("--name")
    s.add_argument("--desc")
    s.add_argument("--notes")
    s.add_argument("--min-app", dest="min_app", type=int)
    s.add_argument("--deps")
    s.add_argument("--bump", action="store_true")
    s.add_argument("--generated")
    s.set_defaults(fn=cmd_set)
    r = sub.add_parser("rollback")
    r.add_argument("--catalog", type=int, required=True)
    r.set_defaults(fn=cmd_rollback)
    d = sub.add_parser("dump")
    d.add_argument("--out")
    d.set_defaults(fn=cmd_dump)
    a = ap.parse_args()
    sys.exit(a.fn(a) or 0)


if __name__ == "__main__":
    main()
