#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""发布前体检：Tools.java 里挂出去的每个 Activity 都必须在 AndroidManifest.xml 注册。
5.6.117 就是因为漏注册 XiangqiActivity，装上去点开只提示「打开失败，请重试」。
用法：python3 tools/check-manifest.py   （退出码 1 = 有漏注册，别发）"""
import io, re, sys, os
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
tools = io.open(os.path.join(root, 'src/com/roomarchive/server/Tools.java'), encoding='utf-8').read()
mf = io.open(os.path.join(root, 'AndroidManifest.xml'), encoding='utf-8').read()
acts = set(re.findall(r'([A-Za-z0-9_]+)\.class', tools))
reg = set(re.findall(r'android:name="\.([A-Za-z0-9_]+)"', mf))
reg |= set(re.findall(r'android:targetActivity="\.([A-Za-z0-9_]+)"', mf))
missing = sorted(a for a in acts if a.endswith('Activity') and a not in reg)
total = len([a for a in acts if a.endswith('Activity')])
if missing:
    print("✗ Tools 引用 %d 个 Activity，漏注册：%s" % (total, ", ".join(missing)))
    sys.exit(1)
print("✓ Tools 引用 %d 个 Activity，全部已在 manifest 注册" % total)
