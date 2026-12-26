#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把开发者后台的两段明文重新打包成 assets/ik_panel.bin（IKP4）。

明文源：.priv/panel/stage0.html（登录页）、.priv/panel/stage1.html（数据页）
英文字典：.priv/panel/xdict.json（片段级，注入页面后由 __XL 运行时替换）
用法：python3 scripts/pack-panel.py        # 会打印新的 H0/H1，粘回 PanelLoader.java
"""
import gzip, hashlib, json, os, struct, sys
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PRIV = os.path.join(os.path.dirname(ROOT), '.priv', 'panel')
OUT = os.path.join(ROOT, 'assets', 'ik_panel.bin')
PKG = 'com.roomarchive.server'
SIG = '845ed970699a7edc044f5bebe09b38a6703e3ac6'

M = [0xf8,0x7d,0xb6,0x86,0xbd,0x0c,0xbf,0x79,0x3e,0x8c,0xdc,0x94,0xc9,0xe0,0x5f,0x82,
     0xca,0x29,0x8c,0xc1,0xcb,0x1c,0x72,0x78,0x3b,0x3e,0x21,0x83,0xc5,0x6d,0x1b,0x05]
K = [0x81,0xbc,0x1b,0xda,0xc5,0x28,0xc5,0x67,0xcc,0xc9,0xf0,0x75,0xd7,0x3b,0xe0,0xbd,
     0x14,0x79,0x35,0x6d,0xc5,0x67,0x4a,0x81,0x7e,0x3e,0xe2,0x6b,0xe1,0x7a,0xc5,0x5c]

MARK = '<!--XL1-->'
TPL = MARK + '''<script>(function(){
if(!window.__IK_EN)return;
var R=__DICT__;
var RE=/[\\u4e00-\\u9fff][\\u4e00-\\u9fff0-9A-Za-z\\u00b7\\uff08\\uff09%]*/g;
function one(m){
  if(Object.prototype.hasOwnProperty.call(R,m))return R[m];
  var out='',i=0;
  while(i<m.length){
    var hit='',len;
    for(len=Math.min(8,m.length-i);len>=1;len--){
      var k=m.substr(i,len);
      if(Object.prototype.hasOwnProperty.call(R,k)){hit=k;break}
    }
    if(hit){out+=R[hit];i+=hit.length}else{out+=m.charAt(i);i++}
  }
  return out;
}
function xl(s){
  if(s==null||typeof s!=='string')return s;
  if(!/[\\u4e00-\\u9fff，。、：；！？（）]/.test(s))return s;
  var t=s.replace(RE,one);
  t=t.replace(/，/g,', ').replace(/、/g,', ').replace(/。/g,'. ')
     .replace(/：/g,': ').replace(/；/g,'; ').replace(/！/g,'! ').replace(/？/g,'? ')
     .replace(/（/g,' (').replace(/）/g,') ')
     .replace(/ +/g,' ').replace(/ ([,.;:!?)])/g,'$1');
  return t;
}
window.__XL=xl;
function tn(n){
  if(!n)return;
  if(n.nodeType===3){var v=xl(n.nodeValue);if(v!==n.nodeValue)n.nodeValue=v;}
  else if(n.nodeType===1){
    var a=['placeholder','title','aria-label'];
    for(var i=0;i<a.length;i++){
      var x=n.getAttribute&&n.getAttribute(a[i]);
      if(x){var y=xl(x);if(y!==x)n.setAttribute(a[i],y);}
    }
  }
}
function walk(n){
  if(!n)return;
  tn(n);
  var c=n.childNodes;
  if(c)for(var i=0;i<c.length;i++)walk(c[i]);
}
function start(){
  walk(document.documentElement);
  try{
    new MutationObserver(function(ms){
      for(var i=0;i<ms.length;i++){
        var m=ms[i];
        if(m.type==='characterData'){tn(m.target);}
        else if(m.type==='attributes'){tn(m.target);}
        else{for(var j=0;j<m.addedNodes.length;j++)walk(m.addedNodes[j]);}
      }
    }).observe(document.documentElement,{childList:true,subtree:true,characterData:true,attributes:true,attributeFilter:['placeholder','title','aria-label']});
  }catch(e){}
  var c0=window.confirm,a0=window.alert,p0=window.prompt;
  window.confirm=function(t){return c0.call(window,xl(t))};
  window.alert=function(t){return a0.call(window,xl(t))};
  window.prompt=function(t,d){return p0.call(window,xl(t),d)};
}
if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',start);
else start();
})();</script>'''


def inject(html, dic):
    if MARK in html:
        i = html.rindex(MARK)
        j = html.find('</script>', i) + len('</script>')
        html = html[:i] + html[j:]
    tpl = TPL.replace('__DICT__', json.dumps(dic, ensure_ascii=False, separators=(',', ':')))
    k = html.rfind('</body>')
    if k < 0:
        return html + tpl
    return html[:k] + tpl + '\n' + html[k:]


def main():
    dic = json.load(open(os.path.join(PRIV, 'xdict.json'), encoding='utf-8'))
    sig = bytes.fromhex(SIG)
    key = bytes(M[i] ^ K[i] ^ sig[i % len(sig)] for i in range(32))
    a = AESGCM(key)
    segs, hashes = [], []
    for idx in (0, 1):
        p = os.path.join(PRIV, 'stage%d.html' % idx)
        raw = inject(open(p, encoding='utf-8').read(), dic).encode('utf-8')
        hashes.append(hashlib.sha256(raw).hexdigest())
        gz = gzip.compress(raw, 9, mtime=0)
        iv = os.urandom(12)
        aad = ('IKP4|%d|%s|%s' % (idx, PKG, SIG)).encode()
        ct = a.encrypt(iv, gz, aad)
        segs.append((iv, ct))
        print('stage%d plain=%d gz=%d ct=%d' % (idx, len(raw), len(gz), len(ct)))
    out = bytearray(b'IKP4')
    out += bytes([4, 12, len(segs), 0])
    for iv, ct in segs:
        out += struct.pack('>I', len(ct)) + iv + ct
    open(OUT, 'wb').write(bytes(out))
    print('bin=%d B -> %s' % (len(out), OUT))
    print('H0 = "%s"' % hashes[0])
    print('H1 = "%s"' % hashes[1])

    # 自检：重新解一遍，确认能和明文对上
    blob = open(OUT, 'rb').read()
    pos, cnt = 8, blob[6]
    assert blob[:4] == b'IKP4' and cnt == 2
    for i in range(cnt):
        ln = struct.unpack('>I', blob[pos:pos + 4])[0]; pos += 4
        iv = blob[pos:pos + 12]; ct = blob[pos + 12:pos + 12 + ln]; pos += 12 + ln
        aad = ('IKP4|%d|%s|%s' % (i, PKG, SIG)).encode()
        raw = gzip.decompress(a.decrypt(iv, ct, aad))
        assert hashlib.sha256(raw).hexdigest() == hashes[i]
    print('self-check OK')


if __name__ == '__main__':
    main()
