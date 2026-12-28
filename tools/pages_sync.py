#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""#3790 官网日志自动从发布说明生成：改版本行 + 插一条时间线 + 同步清单/说明，然后推 gh-pages。

用法：
  python3 tools/pages_sync.py --id house3d --ver 1.44.0 --notes release-house3d-1.44.0.txt \
      [--pages /home/user/ikpages614] [--no-push]
"""
import argparse, json, os, re, shutil, subprocess, sys, time

def sh(*a, cwd=None, check=False):
    r = subprocess.run(a, cwd=cwd, capture_output=True, text=True)
    if check and r.returncode != 0:
        raise SystemExit("命令失败：%s\n%s" % (" ".join(a), (r.stderr or r.stdout)[-800:]))
    return r

def summary(md, pid):
    """摘要优先级：一级标题后的第一段正文 → 第一条加粗列表项 → 第一个小标题。"""
    if not os.path.isfile(md):
        return "发布说明缺失"
    txt = open(md, encoding="utf-8", errors="ignore").read()
    for ln in txt.splitlines():
        t = ln.strip()
        if not t or t.startswith("#"):
            continue
        if t.startswith(("-", "*", "|", "```", ">")):
            break
        return re.sub(r"[*`]", "", t)[:60]
    m = re.search(r'^-\s+\*\*(.+?)\*\*', txt, re.M)
    if m:
        return re.sub(r"[*`]", "", m.group(1))[:60]
    m = re.search(r'^##\s+(.+)$', txt, re.M)
    if m:
        return m.group(1).strip()[:60]
    return "版本更新"

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--id", required=True)
    ap.add_argument("--ver", required=True)
    ap.add_argument("--notes", required=True)
    ap.add_argument("--pages", default="/home/user/ikpages614")
    ap.add_argument("--no-push", action="store_true")
    ap.add_argument("--wait", type=int, default=160, help="轮询 catalog 的最长秒数")
    a = ap.parse_args()

    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    idx = os.path.join(a.pages, "index.html")
    if not os.path.isfile(idx):
        raise SystemExit("官网目录不对，找不到 %s" % idx)

    # 1. 拉最新，避免和上一次提交打架
    if os.path.isdir(os.path.join(a.pages, ".git")):
        sh("git", "pull", "-q", "--rebase", cwd=a.pages)

    # 2. 同步清单与发布说明
    shutil.copy2(os.path.join(root, "plugins.json"), os.path.join(a.pages, "plugins.json"))
    note_rel = "release-%s-%s.txt" % (a.id, a.ver)
    note_src = a.notes if os.path.isabs(a.notes) else os.path.join(root, a.notes)
    shutil.copy2(note_src, os.path.join(a.pages, note_rel))

    # 3. 改首页：版本行 + 时间线插一条
    s = open(idx, encoding="utf-8").read()
    drow = re.compile(r'(<div class="drow2">)%s\s+[\d.]+(</div>)' % re.escape(a.id))
    if drow.search(s):
        s = drow.sub(lambda m: m.group(1) + "%s %s" % (a.id, a.ver) + m.group(2), s, count=1)
    else:
        print("· 首页没有 %s 的版本行，跳过" % a.id)
    sm = summary(note_src, a.id).replace("<", "&lt;").replace(">", "&gt;")
    line = '<div class="tl"><b>%s %s</b><span>%s</span></div>\n' % (a.id, a.ver, sm)
    first = s.find('<div class="tl">')
    if first >= 0:
        s = s[:first] + line + s[first:]
    else:
        s = s.replace("</body>", '<div class="tl">' + line + '</div>\n</body>', 1)
    open(idx, "w", encoding="utf-8").write(s)
    print("✓ 首页已更新：%s %s · %s" % (a.id, a.ver, sm))

    # 4. 提交并推 gh-pages
    if not a.no_push and os.path.isdir(os.path.join(a.pages, ".git")):
        sh("git", "add", "index.html", "plugins.json", note_rel, cwd=a.pages, check=True)
        r = sh("git", "-c", "user.name=ikbot", "-c", "user.email=ikbot@local",
               "commit", "-q", "-m", "官网：%s %s" % (a.id, a.ver), cwd=a.pages)
        if r.returncode != 0:
            print("· 无改动可提交")
        sh("git", "push", "-q", "origin", "HEAD:gh-pages", cwd=a.pages, check=True)
        print("✓ 已推 gh-pages")

    # 5. 轮询线上清单，确认 catalogVersion 与版本都生效
    if a.no_push:
        return 0
    want_ver = a.ver
    deadline = time.time() + a.wait
    while time.time() < deadline:
        time.sleep(25)
        r = sh("curl", "-s", "--max-time", "20",
               "https://3115703202.github.io/ik-tools/plugins.json?x=%d" % int(time.time()))
        try:
            d = json.loads(r.stdout)
            import base64
            payload = json.loads(base64.b64decode(d["payload"] + "=="))
            v = [x["version"] for x in payload["plugins"] if x["id"] == a.id]
            if v and v[0] == want_ver:
                print("✓ 线上清单已生效：catalog %s · %s %s" % (payload["catalogVersion"], a.id, v[0]))
                return 0
        except Exception:
            pass
    print("! 线上清单暂未切到 %s（Pages 缓存常见），稍后再刷一次" % want_ver)
    return 0

if __name__ == "__main__":
    sys.exit(main() or 0)
