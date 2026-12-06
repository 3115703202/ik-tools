# IK工具箱 5.5.9 扩展插件说明

本体只带主壳和小资源。下面 8 个扩展包都是 zip，在应用内「扩展插件」页下载，解压到 `files/plugins/<id>/`，**不安装 APK、不在桌面生成图标**。

## 列表

| id | 名称 | 压缩大小 | 解压后用途 | 下载 |
|---|---|---:|---|---|
| lens | 看见 LENS 视觉包 | 33.0 MB | 看见 / 上帝之眼网页、coco-ssd、mobilenet、movenet 模型 | https://aka.doubaocdn.com/s/E3M3XEnJ6V |
| objdetect | 物体识别模型包 | 5.9 MB | detect.tflite、mobilenet_v2.tflite、标签表 | https://aka.doubaocdn.com/s/oi9Ooh5ALF |
| shikong | 失控进化房型库 | 4.4 MB | 内置房型库单页 | https://aka.doubaocdn.com/s/s5yIZ1NnZK |
| core | 内置特权核心 | 4.3 MB | ik_core.apk 与版本号 | https://aka.doubaocdn.com/s/cigaaVNB76 |
| almanac | 黄历 1900–2100 | 1.9 MB | 201 年黄历数据 | https://aka.doubaocdn.com/s/5HTa2Eprul |
| worldwar | 世界大战 | 0.5 MB | 地图、事件、科技树、将领 | https://aka.doubaocdn.com/s/1FlH2Zf94F |
| fps | 3D 枪战 | 0.5 MB | 游戏页、Three.js、素材 | https://aka.doubaocdn.com/s/vPOvxIwPmk |
| phonelookup | 手机归属地库 | 1.1 MB | 离线号段 phone.dat | https://aka.doubaocdn.com/s/597pLMhiM6 |

## MD5

```
lens        6cdfbc27c402bcf8a76a1f60a064cdd5
objdetect   872499cad5a415e219ffe30ac2347208
shikong     43e9ab680bbcbaeabc100cb74976329f
core        ea5907aaa54cc5230dc20616782e688e
almanac     015656c5f30d02ac1d07ab252b3934ec
worldwar    684a7c0f8c0d4171f8292c094c11fd4f
fps         5b471ea1396818f48998033e1bbded8a
phonelookup af8fe5de8603785dd80db0f22630c629
```

## 行为

- 入口会先检查 `files/plugins/<id>/.installed`，没有就弹下载提示。
- 下载写 `.part`，完成后校验 MD5，再解压到临时目录，整体替换目标目录。
- 下载失败可重试；删除只删对应插件目录，不动本体数据。
- 下载是单线程，退出应用会中断；LENS 33 MB 中断后要重下，暂不支持断点续传。

## 哪些功能必须装

看见、物体识别、房型库、内置特权、黄历、手机归属地、世界大战、3D 枪战。其余 70 多个入口、网盘解析、下载器、安装器、终端、无线调试、本地小 AI 不需要任何扩展包。
