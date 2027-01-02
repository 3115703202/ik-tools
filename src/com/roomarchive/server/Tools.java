package com.roomarchive.server;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 功能注册表：全部功能的名称 / 图标 / 描述 / 板块 / 火爆标签 / 收藏状态。
 * 主界面、收藏页、插件管理共用这一份数据。
 */
public class Tools {

    public static class Tool {
        public String id;
        public String name;
        /** 图标键（= Tool.id），配合 Icons 代码绘制矢量图标使用 */
        public String icon;
        /** @Deprecated 兼容旧引用，恒为 ""；新代码一律用 icon + Icons */
        @Deprecated
        public String emoji;
        public String desc;
        public int color;
        public Class<?> activity;
        public boolean hot;
        public String section;

        Tool(String id, String name, String icon, String desc, int color,
             Class<?> activity, boolean hot, String section) {
            this.id = id;
            this.name = name;
            this.icon = icon;
            this.emoji = "";
            this.desc = desc;
            this.color = color;
            this.activity = activity;
            this.hot = hot;
            this.section = section;
        }
    }

    public static final String SEC_ENT = "娱乐";
    public static final String SEC_TOOL = "工具栏";
    public static final String SEC_SYS = "系统功能";

    /**
     * v5.5.46 功能分组与顺序：数组第一项是分组名，后面是该组的工具 id。
     * 不按字母排，按「高频先用、同类归组、低频沉底」排；列表和首页都读这一份顺序。
     */
    private static final String[][] GROUP_TABLE = {
            // 娱乐：游戏集中，模拟类合并，内容类沉底
            {"游戏大厅", "worldwar", "fps", "house3d", "gobang", "snake", "g2048", "tetris", "arcade", "jump", "duo"},
            {"整蛊与模拟", "hacker", "alipay", "simcall"},
            {"休闲与内容", "shikong", "naWa"},

            // 工具：严格按“常用 → 声音 → 视觉 → 屏幕 → 检测 → 生活 → 计算 → 文件 → 网络”走
            {"高频入口", "netdisk", "download", "cube", "image", "video", "qr",
                    "translate", "wifi", "speed", "screenrec", "autoclick"},
            {"声音与语音", "realtimevoice", "voicechanger", "recorder", "audiotrim", "db"},
            {"视觉与拍摄", "lens", "objdetect", "aicamera", "panorama"},
            {"屏幕与桌面", "screen", "longshot", "danmu", "rotate", "desktop", "island", "pet", "fpsmon", "shortcuts"},
            {"设备与检测", "bench", "sensor", "metal"},
            {"生活与查询", "weather", "express", "phonelookup", "almanac", "history", "daily"},
            {"计算与时间", "calc", "convert", "stopwatch", "timecalc"},
            {"文件与媒体", "medialab", "zip"},
            {"网络与安全", "adblock", "netcap", "shield"},

            // 系统：设备状态 → 应用安装 → 玩机调试 → AI/文件/网页
            {"设备与状态", "device", "sysinfo", "battery", "wall", "privacy", "clean", "usage"},
            {"应用与安装", "apps", "backup", "installer", "iconhide", "skin"},
            {"玩机与调试", "phonectrl", "phonehost", "sandbox", "fluidglass", "wldbg", "term", "playcmd", "privcore"},
            {"AI 与内容", "ai", "localai", "aiperm"},
            {"文件与文本", "files", "text", "devbox", "databk", "inbox"},
            {"网络与网页", "server", "browser", "webapp", "ikshare"},
    };

    private static final java.util.LinkedHashMap<String, String> GROUP_MAP =
            new java.util.LinkedHashMap<>();
    private static final java.util.LinkedHashMap<String, Integer> RANK_MAP =
            new java.util.LinkedHashMap<>();

    static {
        for (String[] row : GROUP_TABLE) {
            if (row == null || row.length < 2) continue;
            String group = row[0];
            for (int i = 1; i < row.length; i++) {
                if (row[i] == null || row[i].isEmpty()) continue;
                GROUP_MAP.put(row[i], group);
                RANK_MAP.put(row[i], RANK_MAP.size());
            }
        }
    }

    /**
     * v5.5.85 拼音检索表：id → 「全拼 声母首字母」。
     * 只覆盖功能名，手写维护；新加工具漏写不会报错，只是拼音搜不到，仍可按中文/描述/id 搜。
     */
    private static final java.util.HashMap<String, String> PINYIN = new java.util.HashMap<>();
    static {
        PINYIN.put("gobang", "aiwuziqi awzq");
        PINYIN.put("shikong", "shikongjinhua fangxingku skjhfxk");
        PINYIN.put("arcade", "huaijiujieji hjjj");
        PINYIN.put("jump", "xiangsutiaoyue xstj");
        PINYIN.put("naWa", "naiwa nw");
        PINYIN.put("hacker", "heike xitong hkxt");
        PINYIN.put("alipay", "daozhangtishiyin dztsy");
        PINYIN.put("worldwar", "shijiedazhan sjdz");
        PINYIN.put("fps", "qiangzhan 3dqiangzhan qz");
        PINYIN.put("house3d", "jianjiamoniqi 3djianjia jjmjq");
        PINYIN.put("snake", "tanchishe tcs");
        PINYIN.put("g2048", "2048");
        PINYIN.put("tetris", "eluosifangkuai elsfk");
        PINYIN.put("lens", "kanjian kj");
        PINYIN.put("objdetect", "wutishibie wtsb");
        PINYIN.put("simcall", "monitonghua mnth");
        PINYIN.put("island", "lingdongdao ldd");
        PINYIN.put("download", "xiazai chajian xzycj");
        PINYIN.put("netdisk", "wangpanjiexi wpjx");
        PINYIN.put("history", "lishishangdejintian lsdjt");
        PINYIN.put("timecalc", "shiguangjisuanqi sgjsq");
        PINYIN.put("danmu", "shouchidanmu scdm");
        PINYIN.put("image", "tupiangongjuxiang tpgjx");
        PINYIN.put("zip", "zipjieya jieya zipjy");
        PINYIN.put("duo", "shuangrentanqiu dsrtq");
        PINYIN.put("video", "shipingongjuxiang spgjx");
        PINYIN.put("db", "yinpinfenbei ypfb");
        PINYIN.put("qr", "erweima ewm");
        PINYIN.put("daily", "meiriyiqian mryq");
        PINYIN.put("almanac", "huangli hl");
        PINYIN.put("wifi", "juyuwangchuanwenjian jywcwj");
        PINYIN.put("speed", "wangluocesu wlcs");
        PINYIN.put("screen", "pingmujiance pmjc");
        PINYIN.put("bench", "xingnengpaofen xnpt");
        PINYIN.put("medialab", "wenjianshiyanshi wjsys");
        PINYIN.put("longshot", "changjietu cjt");
        PINYIN.put("audiotrim", "yinpinjianqie ypjq");
        PINYIN.put("metal", "jinshutance jstc");
        PINYIN.put("adblock", "guanggaolanjie gglj");
        PINYIN.put("netcap", "wangluozhuabao zhuabao wlzb");
        PINYIN.put("desktop", "shoujibiandiannao sjbdn");
        PINYIN.put("rotate", "qiangzhishuhengping qzshp");
        PINYIN.put("fpsmon", "zhenlvjiance zljc");
        PINYIN.put("shield", "anquanhudun aqhd");
        PINYIN.put("pet", "zhuomianchongwu zmcw");
        PINYIN.put("sensor", "chuanganqigongjuxiang cgqgjx");
        PINYIN.put("cube", "mofanghuanyuanqi mfhyq");
        PINYIN.put("server", "fuwuqi fwq");
        PINYIN.put("browser", "liulanqi llq");
        PINYIN.put("webapp", "wangyezhuanyingyong wyzyy");
        PINYIN.put("ai", "neizhixiaoai nzxa");
        PINYIN.put("aiperm", "aiquanxian aqx");
        PINYIN.put("localai", "bendiai bdai");
        PINYIN.put("databk", "beifenyuhuifu bfyhf");
        PINYIN.put("clean", "kongjianqingli kjql");
        PINYIN.put("usage", "shiyongtaizhang sytz");
        PINYIN.put("devbox", "kaifagongjuxiang kfgjx");
        PINYIN.put("text", "wenbenbianjiqi wbbjq");
        PINYIN.put("files", "wodewenjian wdwj");
        PINYIN.put("apps", "yingyongguanli yygl");
        PINYIN.put("wall", "bizhi bz");
        PINYIN.put("device", "shebeijiance sbjc");
        PINYIN.put("sysinfo", "xitongxinxi xtxx");
        PINYIN.put("translate", "fanyi fy");
        PINYIN.put("weather", "tianqi tq");
        PINYIN.put("express", "wuliuchaxun wlcx");
        PINYIN.put("screenrec", "luping lp");
        PINYIN.put("autoclick", "zidongdianji zddj");
        PINYIN.put("backup", "yingyongbeifen yybf");
        PINYIN.put("privacy", "yinsijiancha ysjc");
        PINYIN.put("battery", "dianchijiankang dcjk");
        PINYIN.put("installer", "anzhuangqi azq");
        PINYIN.put("skin", "yingyongwaiguan yywg");
        PINYIN.put("wldbg", "wuxiantiaoshi wxts");
        PINYIN.put("phonectrl", "shoujikongshouji sjksj");
        PINYIN.put("ikshare", "ikkuanchuan ikkc chuanwenjian fujin");
        PINYIN.put("inbox", "jieshouxiang jsx");
        PINYIN.put("shortcuts", "kuaijiefangshi kjfs");
        PINYIN.put("phonehost", "beikongduan bkd");
        PINYIN.put("sandbox", "xuniji xnj shaxiang");
        PINYIN.put("fluidglass", "liutiboli ltbl fluidglass");
        PINYIN.put("term", "zhongduan zd");
        PINYIN.put("playcmd", "wanjizhiling wjzl");
        PINYIN.put("privcore", "neizhitequan nztq");
        PINYIN.put("iconhide", "tubiaoyinshen tbys");
        PINYIN.put("convert", "danweihuansuan dwhs");
        PINYIN.put("calc", "jisuanqi jsq");
        PINYIN.put("stopwatch", "miaobiao mb");
        PINYIN.put("recorder", "luyinji lyj");
        PINYIN.put("phonelookup", "shoujiguishudi sjgsd");
        PINYIN.put("aicamera", "aipaizhao apz");
        PINYIN.put("panorama", "quanjingpaizhao qjpz");
        PINYIN.put("realtimevoice", "shishibianshengqi ssbsq");
        PINYIN.put("voicechanger", "xunimaikefeng xmkf");
    }

    /** 拼音索引（全拼 + 首字母，空格分隔）；没有登记返回空串。 */
    public static String pinyinOf(String id) {
        String s = PINYIN.get(id);
        return s == null ? "" : s;
    }

    /** 当前工具所属分组；未登记的新工具归入「其他」，不会从列表里消失。 */
    public static String groupOf(String id) {
        String g = GROUP_MAP.get(id);
        return g == null ? "其他" : g;
    }

    /** 全局顺序；未登记的按最后处理，保证新加工具仍能显示。 */
    public static int rankOf(String id) {
        Integer r = RANK_MAP.get(id);
        return r == null ? Integer.MAX_VALUE : r;
    }

    /**
     * 显示用：工具名。数据本体保持中文（静态初始化可能早于 Context），只在渲染点翻译，
     * 这样切换语言后重进首页立刻是英文，也不会把存档里的工具名/键值改掉。
     */
    public static String name(android.content.Context c, Tool t) {
        return t == null ? "" : I18n.t(c, t.name);
    }

    /** 显示用：工具描述。 */
    public static String desc(android.content.Context c, Tool t) {
        return t == null ? "" : I18n.t(c, t.desc);
    }

    /** 显示用：分组名（按 id 取分组再翻译）。 */
    public static String groupName(android.content.Context c, String id) {
        return I18n.t(c, groupOf(id));
    }

    public static final Tool[] ALL = {
            // ===== 娱乐 =====
            new Tool("gobang", "AI 五子棋", "gobang", "人机对战 · 五子连珠", 0xFF7C3AED,
                    AIGobangActivity.class, true, SEC_ENT),
            new Tool("shikong", "失控进化房型库", "shikong", "Rust 房型检索 · 内置浏览器直达", 0xFF8B5CF6,
                    ShikongActivity.class, true, SEC_ENT),
            new Tool("arcade", "怀旧街机", "arcade", "经典贪吃蛇 · 街机手感", 0xFFDB2777,
                    RetroArcadeActivity.class, true, SEC_ENT),
            new Tool("jump", "像素跳跃", "jump", "横版跳跃 · 躲避障碍", 0xFFEA580C,
                    PixelJumpActivity.class, true, SEC_ENT),
            new Tool("naWa", "奶蛙", "naWa", "养成小蛙 · 喂食玩耍", 0xFF16A34A,
                    NaWaActivity.class, false, SEC_ENT),
            new Tool("hacker", "黑客系统", "hacker", "模拟终端 · 绿码狂飙", 0xFF059669,
                    HackerSystemActivity.class, true, SEC_ENT),
            new Tool("alipay", "到账提示音", "alipay", "自定义金额 · 语音播报", 0xFF2563EB,
                    AlipaySoundActivity.class, true, SEC_ENT),
            new Tool("worldwar", "世界大战", "worldwar", "真实地图四时代 · 历史事件链 · 科技树 / 内政 / 将领 · 谈判与评级", 0xFFEF6C00,
                    WorldWarActivity.class, true, SEC_ENT),
            new Tool("fps", "3D 枪战", "fps", "Three.js 真 3D · 键鼠 / 摇杆 / 陀螺仪 · 三兵种 / 爆头 / 掉落 / 雷达", 0xFFE53935,
                    FPS3DActivity.class, false, SEC_ENT),
            new Tool("house3d", "3D 建家模拟器", "home", "Rust 真表 · 真 3D 蜂窝/炮塔/拆家 · 实战推演与施工清单", 0xFFF59E0B,
                    House3DActivity.class, true, SEC_ENT),
            new Tool("snake", "贪吃蛇", "snake", "触屏滑动 · 经典街机", 0xFF00d4ff,
                    SnakeGameActivity.class, true, SEC_ENT),
            new Tool("g2048", "2048", "g2048", "数字合并 · 益智消磨", 0xFFbbada0,
                    Game2048Activity.class, true, SEC_ENT),
            new Tool("tetris", "俄罗斯方块", "tetris", "经典下落 · 消除行", 0xFF00ff88,
                    TetrisGameActivity.class, true, SEC_ENT),

            // ===== 工具栏 =====
            new Tool("lens", "看见", "lens", "LENS 网页版 · 本机推理 · 摄像头", 0xFF14B8A6,
                    LensActivity.class, true, SEC_TOOL),
            new Tool("objdetect", "物体识别", "objdetect", "实时识别人物与车辆 · 上帝模式 HUD 可切换", 0xFF0EA5E9,
                    ObjectDetectActivity.class, true, SEC_TOOL),
            new Tool("simcall", "模拟通话", "phone", "系统通话账号真注册 · 来电可进系统 · 不扣话费", 0xFF16A34A,
                    SimCallActivity.class, true, SEC_ENT),
            new Tool("island", "灵动岛", "island", "顶部胶囊 · 时间 / 电量 / 展开卡片", 0xFF06B6D4,
                    IslandActivity.class, true, SEC_TOOL),
            new Tool("download", "下载与插件", "download", "模型 / 内核 / 更新包 / 全部扩展插件", 0xFF2563EB,
                    DownloadActivity.class, true, SEC_TOOL),
            new Tool("netdisk", "网盘解析", "netdisk", "蓝奏 / 夸克 / UC / 123 / 百度 / 115 / 迅雷 / 139 / 城通 / GitHub · 抖音 / 小红书 / B站 / 快手 / 微博 / AcFun / Pixiv · 内含解析插件入口", 0xFF0EA5E9,
                    NetDiskActivity.class, true, SEC_TOOL),
            new Tool("history", "历史上的今天", "history", "每天一个历史事件", 0xFF0891B2,
                    HistoryTodayActivity.class, false, SEC_TOOL),
            new Tool("timecalc", "时光计算器", "timecalc", "日期差 · 倒计时 · 年龄", 0xFF7C3AED,
                    TimeCalculatorActivity.class, false, SEC_TOOL),
            new Tool("danmu", "手持弹幕", "danmu", "全屏滚动弹幕 · 应援神器", 0xFFE11D48,
                    HandBulletActivity.class, true, SEC_TOOL),
            new Tool("image", "图片工具箱", "image", "12 项处理：压缩 / 转换 / 裁剪 / 滤镜 / 水印等", 0xFF9333EA,
                    ImageToolActivity.class, true, SEC_TOOL),
            new Tool("zip", "ZIP 解压", "zip", "解压 / 压缩 / 加密加锁", 0xFFEA580C,
                    ZipToolActivity.class, true, SEC_TOOL),
            new Tool("duo", "Duo 双人弹球", "duo", "双人同屏对战 · 谁先丢分", 0xFF0EA5E9,
                    DuoActivity.class, false, SEC_ENT),
            new Tool("video", "视频工具箱", "video", "提取封面 / 音频 / 信息", 0xFFDC2626,
                    VideoToolActivity.class, true, SEC_TOOL),
            new Tool("db", "音频分贝", "db", "实时音量检测 · 环境噪音", 0xFFD97706,
                    AudioDecibelActivity.class, true, SEC_TOOL),
            new Tool("qr", "二维码", "qr", "生成二维码 · 扫码识别", 0xFF2563EB,
                    QRCodeActivity.class, true, SEC_TOOL),
            new Tool("daily", "每日一签", "daily", "每日寄语 · 心情记录", 0xFF65A30D,
                    DailyYouActivity.class, false, SEC_TOOL),
            new Tool("almanac", "黄历", "almanac", "农历干支 · 宜忌冲煞 · 吉时方位", 0xFFB45309,
                    AlmanacActivity.class, false, SEC_TOOL),
            new Tool("wifi", "局域网传文件", "wifi", "手机开网页 · 电脑浏览器互传", 0xFF0EA5E9,
                    WifiTransferActivity.class, true, SEC_TOOL),
            new Tool("speed", "网络测速", "speed", "延迟 + 实测下载速度", 0xFF0891B2,
                    SpeedTestActivity.class, true, SEC_TOOL),
            new Tool("screen", "屏幕检测", "screen", "坏点亮点 · 触摸断触", 0xFF0891B2,
                    ScreenTestActivity.class, true, SEC_TOOL),
            new Tool("bench", "性能跑分", "bench", "CPU / 内存 / 存储跑分", 0xFFF59E0B,
                    PerformanceActivity.class, true, SEC_TOOL),
            new Tool("medialab", "文件实验室", "file", "读图片视频音频 · 一键转格式", 0xFF0891B2,
                    MediaLabActivity.class, true, SEC_TOOL),
            new Tool("longshot", "长截图", "longshot", "自动拼接滚动长图", 0xFF0EA5E9,
                    LongShotActivity.class, true, SEC_TOOL),
            new Tool("audiotrim", "音频剪切", "record", "无损截取 · 输出 m4a", 0xFF8B5CF6,
                    AudioTrimActivity.class, true, SEC_TOOL),
            new Tool("metal", "金属探测", "metal", "磁力计探测 · 声音 + 震动反馈", 0xFFF59E0B,
                    MetalDetectorActivity.class, true, SEC_TOOL),
            new Tool("adblock", "广告拦截", "adblock", "浏览器请求级 + 全局 DNS VPN", 0xFFEF4444,
                    AdBlockActivity.class, true, SEC_TOOL),
            new Tool("netcap", "网络抓包", "netcap", "网页请求全文 + 整机域名/SNI · 可导 HAR", 0xFF60A5FA,
                    NetCaptureActivity.class, true, SEC_TOOL),
            new Tool("desktop", "手机变电脑", "desktop", "横屏桌面矩阵 · 键鼠 / 触控", 0xFF3B82F6,
                    DesktopActivity.class, true, SEC_TOOL),
            new Tool("rotate", "强制竖横屏", "rotate", "竖屏 / 横屏 / 反向 · 改系统旋转锁", 0xFF0EA5E9,
                    ForceRotateActivity.class, true, SEC_TOOL),
            new Tool("fpsmon", "帧率监测", "fpsmon", "悬浮 FPS / 帧耗时 · 游戏用", 0xFF22C55E,
                    FpsActivity.class, true, SEC_TOOL),
            new Tool("shield", "安全中心", "shield", "命令网关 · 能力档位 · 自检 · 应用评分", 0xFFEF4444,
                    SecurityShieldActivity.class, true, SEC_TOOL),
            new Tool("pet", "桌面宠物", "pet", "液态小龙 · 桌面悬浮可拖动", 0xFF14B8A6,
                    PetActivity.class, true, SEC_TOOL),
            new Tool("sensor", "传感器工具箱", "sensor", "指南针 · 水平仪 · 手电筒", 0xFF0D9488,
                    SensorToolsActivity.class, true, SEC_TOOL),
            new Tool("cube", "魔方还原器", "cube", "3D 上色 · 六面拍照 · 实时扫描 · 自动求解", 0xFF0EA5E9,
                    CubeActivity.class, true, SEC_TOOL),
            new Tool("xq", "AI 象棋", "game", "中国象棋 · 三档人机 · 高等基本打不过", 0xFFB45309,
                    XiangqiActivity.class, true, SEC_TOOL),

            // ===== 系统功能 =====
            new Tool("server", "服务器", "server", "房型库网页一键分享", 0xFF2563EB,
                    ServerActivity.class, false, SEC_SYS),
            new Tool("browser", "浏览器", "browser", "轻量快速 · 无图省流", 0xFF3B82F6,
                    BrowserActivity.class, false, SEC_SYS),
            new Tool("webapp", "网页转应用", "webapp", "网页 / HTML 封装成应用", 0xFF7C3AED,
                    WebAppsActivity.class, false, SEC_SYS),
            new Tool("ai", "内置小AI", "ai", "离线问答 + 联网全能", 0xFF0891B2,
                    AiChatActivity.class, false, SEC_SYS),
            new Tool("aiperm", "AI 权限", "aiperm", "给本地 AI 开无障碍 / 媒体 / 文件权限", 0xFF64748B,
                    AiPermissionActivity.class, true, SEC_SYS),
            new Tool("localai", "本地 AI", "localai", "llama.cpp 离线模型 · 首次下载", 0xFF7C3AED,
                    LocalAiActivity.class, false, SEC_SYS),
            new Tool("text", "文本编辑器", "text", "写文本存成文件", 0xFF16A34A,
                    TextEditorActivity.class, false, SEC_SYS),
            new Tool("devbox", "开发工具箱", "devbox", "Base64 / URL / Hex / 哈希 / JSON / 时间戳 / 进制 / 正则 · 12 个本地小工具", 0xFF0D9488,
                    DevBoxActivity.class, false, SEC_SYS),
            new Tool("databk", "备份与恢复", "databk", "卡密 / 隐藏应用 / 快传设置导出成 zip，换机重装导回来", 0xFF0EA5E9,
                    BackupCenterActivity.class, false, SEC_SYS),
            new Tool("clean", "空间清理", "clean", "缓存 / 日志 / 半截文件一键放掉，设置与产物不动", 0xFF14B8A6,
                    StorageCleanActivity.class, false, SEC_SYS),
            new Tool("usage", "使用台账", "usage", "本月 / 累计打开次数、最近用过哪些工具 · 只存本机", 0xFF8B5CF6,
                    UsageActivity.class, false, SEC_SYS),
            new Tool("files", "我的文件", "files", "所有产物都在这里", 0xFF7C3AED,
                    MyFilesActivity.class, false, SEC_SYS),
            new Tool("apps", "应用管理", "apps", "提取 APK / 卸载 / 停用", 0xFF0D9488,
                    AppListActivity.class, false, SEC_SYS),
            new Tool("wall", "壁纸", "wall", "默认 / 自定义 / 图片 3D", 0xFF1E40AF,
                    WallpaperActivity.class, false, SEC_SYS),
            new Tool("device", "设备检测", "device", "机型 / 系统 / 传感器", 0xFFD97706,
                    DeviceInfoActivity.class, false, SEC_SYS),
            new Tool("sysinfo", "系统信息", "sysinfo", "电池 / Wi-Fi / 网速 / Ping", 0xFF0EA5E9,
                    SystemInfoActivity.class, true, SEC_SYS),
            new Tool("translate", "翻译", "translate", "中 ↔ 英互译", 0xFF7C3AED,
                    TranslateActivity.class, true, SEC_TOOL),
            new Tool("weather", "天气", "weather", "实时天气 + 3 天预报", 0xFF3B82F6,
                    WeatherActivity.class, true, SEC_TOOL),
            new Tool("express", "物流查询", "express", "快递单号查询", 0xFFF59E0B,
                    ExpressActivity.class, true, SEC_TOOL),
            new Tool("screenrec", "录屏", "screenrec", "屏幕录制 MP4", 0xFFE11D48,
                    ScreenRecordActivity.class, true, SEC_TOOL),
            new Tool("autoclick", "自动点击", "autoclick", "无障碍模拟点击", 0xFF059669,
                    AutoClickActivity.class, true, SEC_TOOL),
            new Tool("backup", "应用备份", "backup", "批量导出已装应用 APK", 0xFF0D9488,
                    AppBackupActivity.class, true, SEC_SYS),
            new Tool("privacy", "隐私检查", "privacy", "敏感权限 / 悬浮窗 / 无障碍盘点", 0xFFB91C1C,
                    PrivacyCheckActivity.class, true, SEC_SYS),
            new Tool("battery", "电池健康", "battery", "容量 / 健康度 / 电流 / 温度", 0xFF16A34A,
                    BatteryHealthActivity.class, true, SEC_SYS),
            new Tool("installer", "安装器", "installer", "Shizuku / Root 静默装", 0xFF0F766E,
                    InstallerActivity.class, false, SEC_SYS),
            new Tool("skin", "应用外观", "skin", "桌面名字 / 图标随心换", 0xFF6D28D9,
                    SkinActivity.class, false, SEC_SYS),
            new Tool("phonectrl", "手机控手机", "phonectrl", "先选主控/被控 · 投屏触控 · 传文件 · 脚本", 0xFF06B6D4,
                    RemotePickActivity.class, true, SEC_SYS),
            // 5.5.186：接收箱 + 快捷方式管理
            // 5.5.187 IK 快传
            new Tool("ikshare", "IK 快传", "ikshare", "发给附近的人 · 不用装对方也能收", 0xFF22D3EE,
                    IKShareActivity.class, true, SEC_SYS),
            new Tool("inbox", "接收箱", "inbox", "对方拉回的安装包自动认出来 · 一键装本机", 0xFF38BDF8,
                    RemoteInboxActivity.class, true, SEC_SYS),
            new Tool("shortcuts", "快捷方式", "shortcuts", "静态/动态/固定三类盘点 · 一键发到桌面", 0xFF0EA5E9,
                    ShortcutCenterActivity.class, false, SEC_SYS),
            new Tool("phonehost", "被控端", "phonehost", "把这台交给别人操控 · 一键开通道", 0xFF0891B2,
                    RemoteHostActivity.class, true, SEC_SYS),
            new Tool("sandbox", "虚拟机", "sandbox", "选 APK 进沙箱跑 · 不装进系统", 0xFF8B5CF6,
                    SandboxActivity.class, true, SEC_SYS),
            new Tool("fluidglass", "流体玻璃", "glass", "fluidglass-ui 原版引擎 · WebGL 实时流体", 0xFF22D3EE,
                    FluidGlassActivity.class, false, SEC_SYS),
            new Tool("wldbg", "无线调试", "wldbg", "Shizuku 免 root · 分步引导", 0xFF0EA5E9,
                    WirelessDebugActivity.class, true, SEC_SYS),
            new Tool("term", "终端", "code", "甲壳虫式 ADB · 输入 IP 直连", 0xFF22D3EE,
                    AdbTerminalActivity.class, false, SEC_SYS),
            new Tool("playcmd", "玩机指令", "playcmd", "动画 / 电量 / 显示 / 网络 · shell 一键调", 0xFF6EE7FF,
                    PlayCommandsActivity.class, true, SEC_SYS),
            new Tool("privcore", "内置特权", "privcore", "自带 ADB 核心 · 不依赖 Shizuku", 0xFF6366F1,
                    PrivilegeCoreActivity.class, false, SEC_SYS),
            new Tool("iconhide", "图标隐身", "iconhide", "删桌面图标 · IK 内部照样打开", 0xFF334155,
                    IconHideActivity.class, false, SEC_SYS),
            new Tool("convert", "单位换算", "convert", "长度 / 重量 / 温度 / 面积 / 存储", 0xFF0D9488,
                    UnitConvertActivity.class, false, SEC_TOOL),
            new Tool("calc", "计算器", "calc", "科学计算 · 四则运算", 0xFF7C3AED,
                    CalculatorActivity.class, false, SEC_TOOL),
            new Tool("stopwatch", "秒表", "stopwatch", "计时 · 暂停 · 重置", 0xFFEA580C,
                    StopwatchActivity.class, false, SEC_TOOL),
            new Tool("recorder", "录音机", "recorder", "录音保存为 M4A", 0xFFDB2777,
                    RecorderActivity.class, false, SEC_TOOL),
            new Tool("phonelookup", "手机归属地", "phonelookup", "离线号段库，秒查省市运营商", 0xFF2563EB,
                    PhoneLookupActivity.class, false, SEC_TOOL),
            new Tool("aicamera", "AI 拍照", "aicamera", "人脸检测 · 构图引导", 0xFF0EA5E9,
                    AICameraActivity.class, false, SEC_TOOL),
            new Tool("panorama", "全景拍照", "panorama", "360 度全景 · 多张拼接", 0xFF0EA5E9,
                    PanoramaActivity.class, false, SEC_TOOL),
            new Tool("realtimevoice", "实时变声器", "realtimevoice", "Shizuku 免 root · 普通变声 / RVC 音色", 0xFFDB2777,
                    RealtimeVoiceActivity.class, false, SEC_TOOL),
            new Tool("voicechanger", "虚拟麦克风", "voicechanger", "本机内放 / 录音库 / 替换录音", 0xFFDB2777,
                    VirtualMicActivity.class, false, SEC_TOOL),
    };

    private static final String SP = "ik_tools";
    private static final String KEY_FAV = "fav_set";

    /** 取某板块的全部功能 */
    public static List<Tool> ofSection(String section) {
        List<Tool> list = new ArrayList<>();
        for (Tool t : ALL) {
            if (t.section.equals(section)) list.add(t);
        }
        java.util.Collections.sort(list, (a, b) -> Integer.compare(rankOf(a.id), rankOf(b.id)));
        return list;
    }

    public static Tool byId(String id) {
        for (Tool t : ALL) {
            if (t.id.equals(id)) return t;
        }
        return null;
    }

    public static Set<String> favSet(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE)
                .getStringSet(KEY_FAV, new HashSet<String>());
    }

    public static void setFav(Context c, String id, boolean fav) {
        SharedPreferences.Editor e = c.getSharedPreferences(SP, Context.MODE_PRIVATE).edit();
        Set<String> s = new HashSet<>(favSet(c));
        if (fav) s.add(id); else s.remove(id);
        e.putStringSet(KEY_FAV, s);
        // 5.6.61：记下收藏时间。以前「按收藏」其实是按工具表顺序，跟文案说的不是一回事
        SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
        if (fav) sp.edit().putLong("fav_ts_" + id, System.currentTimeMillis()).apply();
        else sp.edit().remove("fav_ts_" + id).apply();
        e.apply();
    }

    /** 5.6.67：一次清空全部收藏，顺带把收藏时间一起清掉，不留下孤儿键 */
    public static void clearFav(Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
        android.content.SharedPreferences.Editor e = sp.edit();
        for (String id : favSet(c)) e.remove("fav_ts_" + id);
        e.remove(KEY_FAV);
        e.apply();
    }

    /** 收藏时间（毫秒），0 表示没有记录——老版本收藏的没有这个时间 */
    public static long favTs(Context c, String id) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE).getLong("fav_ts_" + id, 0L);
    }

    public static boolean isFav(Context c, String id) {
        return favSet(c).contains(id);
    }

    // ---------------------------------------------------- 5.6.64 首页 2×2 固定项

    /** 首页四个大卡里被钉住的那些，按钉的顺序排；存在 ik_tools 的 home_pins（逗号分隔） */
    public static List<String> homePins(Context c) {
        List<String> out = new ArrayList<>();
        try {
            String s = c.getSharedPreferences(SP, Context.MODE_PRIVATE).getString("home_pins", "");
            if (s == null || s.isEmpty()) return out;
            for (String p : s.split(",")) {
                String id = p.trim();
                if (!id.isEmpty() && !out.contains(id)) out.add(id);
                if (out.size() >= 4) break;
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static boolean isPinned(Context c, String id) {
        return homePins(c).contains(id);
    }

    /** 钉住 / 取消钉住。最多 4 个，钉第 5 个时挤掉最早钉的那个 */
    public static boolean togglePin(Context c, String id) {
        if (c == null || id == null || id.isEmpty()) return false;
        List<String> list = homePins(c);
        boolean now;
        if (list.remove(id)) {
            now = false;
        } else {
            list.add(id);
            now = true;
            while (list.size() > 4) list.remove(0);
        }
        StringBuilder sb = new StringBuilder();
        for (String x : list) {
            if (sb.length() > 0) sb.append(',');
            sb.append(x);
        }
        c.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().putString("home_pins", sb.toString()).apply();
        return now;
    }

    // 主题三档：0 浅色 / 1 深色 / 2 跟随系统
    public static final int THEME_LIGHT = 0, THEME_DARK = 1, THEME_SYSTEM = 2;

    /** 主题模式（兼容老版本：以前只存 0/1，读出来照旧当浅/深用） */
    public static int themeMode(Context c) {
        int m = c.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt("theme", 1);
        return (m < 0 || m > 2) ? 1 : m;
    }

    /** 设置主题档位；实际明暗变化或档位变化都递增 theme_epoch，各页面据此重建 */
    public static void setThemeMode(Context c, int mode) {
        if (mode < 0 || mode > 2) return;
        boolean before = isDark(c);
        boolean after = (mode == THEME_SYSTEM) ? systemDark(c) : mode == THEME_DARK;
        android.content.SharedPreferences.Editor e = c.getSharedPreferences(SP, Context.MODE_PRIVATE).edit();
        e.putInt("theme", mode);
        if (before != after || themeMode(c) != mode) e.putInt("theme_epoch", themeEpoch(c) + 1);
        e.apply();
        // 跟随系统时记下这次用的明暗，系统切换后好判断要不要重建
        syncSystemTheme(c);
    }

    public static void setDark(Context c, boolean dark) {
        setThemeMode(c, dark ? THEME_DARK : THEME_LIGHT);
    }

    public static boolean isDark(Context c) {
        int m = themeMode(c);
        if (m == THEME_SYSTEM) return systemDark(c);
        return m == THEME_DARK;
    }

    /** 系统是否处于深色（读不到就按深色，和默认档一致） */
    public static boolean systemDark(Context c) {
        try {
            int f = c.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            return f == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable e) {
            return true;
        }
    }

    /**
     * 5.6.66：跟随系统模式下，系统明暗变了就 bump 一次 theme_epoch，
     * BaseActivity.onResume 据此重建页面。首次没有记录时只记不动，避免一进来就重建。
     */
    public static void syncSystemTheme(Context c) {
        try {
            android.content.SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
            boolean now = systemDark(c);
            int last = sp.getInt("sys_dark_last", -1);
            if (last < 0) {
                sp.edit().putInt("sys_dark_last", now ? 1 : 0).apply();
                return;
            }
            if ((last == 1) == now) return;
            android.content.SharedPreferences.Editor e = sp.edit().putInt("sys_dark_last", now ? 1 : 0);
            // 只有「跟随系统」时系统明暗变化才值得重建；手选浅/深的用户不受影响
            if (themeMode(c) == THEME_SYSTEM) e.putInt("theme_epoch", themeEpoch(c) + 1);
            e.apply();
        } catch (Throwable ignored) {
        }
    }

    /** 主题版本号：切换一次 +1，页面在 onResume 里对比，发现变了就重建，避免退回旧配色 */
    public static int themeEpoch(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt("theme_epoch", 0);
    }

    public static int bgColor(Context c) {
        // 深色模式底色保持纯黑，避免偏蓝
        return isDark(c) ? 0xFF000000 : 0xFFE3EDFB;
    }

    // ================= v5.0.60 设计令牌 =================
    public static final int R_SMALL = 12, R_MID = 18, R_LARGE = 24;

    public static int space(Context c, int units) {
        return dp(c, units * 4);
    }

    /** 数字等宽：计数跳动不再左右抖 */
    public static void tabular(TextView t) {
        try {
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            if (android.os.Build.VERSION.SDK_INT >= 21) t.setFontFeatureSettings("tnum");
        } catch (Throwable ignored) {}
    }

    /** 触控热区兜底到 48dp */
    public static void touch48(View v) {
        try {
            int h = Math.max(v.getMinimumHeight(), dp(v.getContext(), 48));
            v.setMinimumHeight(h);
            // 宽度也要够 48dp：之前只补高度，图标按钮（24dp 方块）横向依然点不准
            int w = Math.max(v.getMinimumWidth(), dp(v.getContext(), 48));
            v.setMinimumWidth(w);
            if (v.getLayoutParams() != null && v.getLayoutParams().height > 0
                    && v.getLayoutParams().height < h) {
                v.getLayoutParams().height = h;
                v.requestLayout();
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 5.5.141：统一按压反馈基线。
     * 之前全工程没有 RippleDrawable，UiMotion.pressIn 只有一处调用，点下去有没有回弹
     * 全看页面作者当时写没写。这里给所有可点击控件挂一份 StateListAnimator：
     * 按下缩到 0.975、PRESS 200ms，松手 CARD 280ms 回到 1。
     * 只动 scale 属性，不换背景、不碰 OnClickListener，因此不影响既有触摸逻辑
     * （游戏摇杆、悬浮窗拖动、连点器这些自己接管 ACTION_DOWN 的地方照旧）。
     */
    public static void installPressFeedback(View root) {
        if (root == null || Build.VERSION.SDK_INT < 21) return;
        applyPressFeedback(root, 0);
    }

    private static void applyPressFeedback(View v, int depth) {
        if (v == null || depth > 12) return;
        try {
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                int n = g.getChildCount();
                for (int i = 0; i < n; i++) applyPressFeedback(g.getChildAt(i), depth + 1);
            }
            if (!v.isClickable()) return;
            if (v.getStateListAnimator() != null) return;
            // 必须有底：透明遮罩（点外部关闭那种全屏 View）缩一下会露边，不能动。
            if (v.getBackground() == null) return;
            // 只处理按钮/行/小卡片这一档高度；大面板和全屏容器不缩放。
            int h = v.getHeight();
            if (h <= 0 || h > dp(v.getContext(), 120)) return;
            if (v instanceof android.webkit.WebView || v instanceof android.widget.EditText
                    || v instanceof android.widget.CompoundButton
                    || v instanceof android.widget.SeekBar
                    || v instanceof android.widget.AbsListView
                    || v instanceof android.widget.ScrollView
                    || v instanceof android.widget.HorizontalScrollView) {
                return;
            }
            android.animation.StateListAnimator sla = new android.animation.StateListAnimator();
            sla.addState(new int[]{android.R.attr.state_pressed}, pressAnimator(v, 0.975f, UiMotion.PRESS));
            sla.addState(new int[]{}, pressAnimator(v, 1f, UiMotion.CARD));
            v.setStateListAnimator(sla);
        } catch (Throwable ignored) {}
    }

    private static android.animation.ObjectAnimator pressAnimator(View v, float scale, int duration) {
        android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofPropertyValuesHolder(v,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, scale),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, scale));
        a.setDuration(duration);
        a.setInterpolator(UiMotion.EASE_OUT);
        return a;
    }

    /** 轻量 Snackbar（带撤销），不引第三方库 */    public static void snackbar(Activity a, String msg, String actionText, final Runnable action) {
        try {
            final ViewGroup root = a.findViewById(android.R.id.content);
            if (root == null) return;
            LinearLayout bar = new LinearLayout(a);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(dp(a, 16), dp(a, 12), dp(a, 10), dp(a, 12));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(isDark(a) ? 0xFF1E2634 : 0xFF20262F);
            bg.setCornerRadius(dp(a, 16));
            bar.setBackground(bg);
            TextView tv = new TextView(a);
            tv.setText(msg); tv.setTextSize(13); tv.setTextColor(0xFFF2F6FC);
            bar.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(dp(a, 16), 0, dp(a, 16), dp(a, 20));
            final TextView act = new TextView(a);
            if (actionText != null) {
                act.setText(actionText);
                act.setTextSize(13);
                act.setTypeface(Typeface.DEFAULT_BOLD);
                act.setTextColor(accentColor(a));
                act.setPadding(dp(a, 12), dp(a, 6), dp(a, 6), dp(a, 6));
                act.setOnClickListener(v -> {
                    if (action != null) action.run();
                    bar.animate().alpha(0f).translationY(dp(a, 24)).setDuration(UiMotion.FADE).setInterpolator(UiMotion.EASE).withEndAction(() -> {
                        try { root.removeView(bar); } catch (Throwable ignored) {}
                    }).start();
                });
                bar.addView(act);
            }
            FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-1, -2);
            flp.gravity = Gravity.BOTTOM;
            flp.setMargins(dp(a, 12), 0, dp(a, 12), dp(a, 8));
            bar.setAlpha(0f);
            bar.setTranslationY(dp(a, 24));
            root.addView(bar, flp);
            bar.animate().alpha(1f).translationY(0f).setDuration(UiMotion.FADE).setInterpolator(UiMotion.EASE).start();
            bar.postDelayed(() -> bar.animate().alpha(0f).translationY(dp(a, 24)).setDuration(UiMotion.FADE).setInterpolator(UiMotion.EASE)
                    .withEndAction(() -> { try { root.removeView(bar); } catch (Throwable ignored) {} }).start(), 3600);
        } catch (Throwable ignored) {}
    }

    public static int cardColor(Context c) {
        return isDark(c) ? 0xFF0C0E12 : 0xFFFFFFFF;
    }

    public static int textColor(Context c) {
        return isDark(c) ? 0xFFE6E9F2 : 0xFF1E2634;
    }

    public static int subTextColor(Context c) {
        return isDark(c) ? 0xFF8A92A6 : 0xFF787E8C;
    }

    // ================= 玻璃立体风格 UI 助手 =================

    /** 渐变背景（毛玻璃质感基底）——浅色：雾蓝紫渐变 + 4 个彩色光斑（玻璃透出色彩，毛玻璃感知关键）；
     *  深色：深蓝紫渐变 + 幽蓝光斑 */
    public static GradientDrawable bgDrawable(Context c) {
        GradientDrawable g;
        if (isDark(c)) {
            g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFF0C1220, 0xFF182A44, 0xFF0E1A30});
        } else {
            g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFFE9F2FF, 0xFFDCEBFF, 0xFFEFE9FF});
        }
        return g;
    }

    /** 全屏背景：渐变底 + 彩色光斑层（玻璃卡片/导航透出光斑 → 真实毛玻璃观感） */
    public static android.graphics.drawable.Drawable bgWithGlow(Context c) {
        boolean dark = isDark(c);
        float dens = c.getResources().getDisplayMetrics().density;
        Glow[] glows = dark
                ? new Glow[]{
                    new Glow(0x593C7BFF, 0.08f, 0.06f, 0.42f),
                    new Glow(0x3D9D4EFF, 0.92f, 0.12f, 0.38f),
                    new Glow(0x408B5CF6, 0.86f, 0.60f, 0.45f),
                    new Glow(0x4027D9E0, 0.12f, 0.85f, 0.40f)}
                : new Glow[]{
                    new Glow(0x6638BDF8, 0.06f, 0.04f, 0.46f),
                    new Glow(0x6694A3FF, 0.95f, 0.10f, 0.40f),
                    new Glow(0x55C084FC, 0.90f, 0.66f, 0.44f),
                    new Glow(0x55FF8FD8, 0.10f, 0.88f, 0.42f)};
        android.graphics.drawable.Drawable[] layers = new android.graphics.drawable.Drawable[1 + glows.length];
        layers[0] = bgDrawable(c);
        System.arraycopy(glows, 0, layers, 1, glows.length);
        android.graphics.drawable.LayerDrawable ld =
                new android.graphics.drawable.LayerDrawable(layers);
        ld.setLayerInsetTop(0, 0);
        return ld;
    }

    /** 大半径彩色光斑（背景装饰层，玻璃透出它才有模糊感） */
    static class Glow extends android.graphics.drawable.Drawable {
        final android.graphics.Paint p = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        final int color;
        final float cx, cy, r;
        Glow(int color, float cx, float cy, float r) {
            this.color = color;
            this.cx = cx;
            this.cy = cy;
            this.r = r;
        }
        @Override public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect b = getBounds();
            float x = b.left + cx * b.width();
            float y = b.top + cy * b.height();
            float rr = r * Math.min(b.width(), b.height());
            android.graphics.RadialGradient g = new android.graphics.RadialGradient(
                    x, y, rr,
                    new int[]{color, 0x00000000},
                    new float[]{0f, 1f},
                    android.graphics.Shader.TileMode.CLAMP);
            p.setShader(g);
            canvas.drawCircle(x, y, rr, p);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** 玻璃卡片：半透明 + 高光描边 + 圆角 */
    public static GradientDrawable glassCard(Context c, float radiusDp) {
        boolean dark = isDark(c);
        GradientDrawable g = new GradientDrawable();
        g.setColor(dark ? 0xFF242C3C : 0xFFFFFFFF);
        g.setCornerRadius(radiusDp * c.getResources().getDisplayMetrics().density + 0.5f);
        g.setStroke((int) (1f * c.getResources().getDisplayMetrics().density + 0.5f),
                dark ? 0x38FFFFFF : 0x00FFFFFF);
        return g;
    }

    /** 立体阴影（玻璃悬浮感） */
    public static void setElevation(View v, float dp) {
        v.setElevation(dp * v.getResources().getDisplayMetrics().density);
    }

    /** 文字渐变着色 */
    public static void gradientText(TextView t, int[] colors) {
        float w = t.getPaint().measureText(t.getText().toString());
        if (w <= 0) w = t.getTextSize() * 4;
        t.getPaint().setShader(new LinearGradient(0, 0, w, 0,
                colors, null, Shader.TileMode.CLAMP));
        t.invalidate();
    }

    /** 液态玻璃卡片（参照开源项目 AndroidLiquidGlass 视觉自实现，v2.0.10 质感升级）：
     *  半透明底（更透，能透出背景渐变）+ 中部玻璃反光带 + 顶部高光 + 底部内阴影 + 白色边缘亮边
     *  零依赖、全版本兼容。 */
    public static android.graphics.drawable.Drawable liquidGlassCard(Context c, float radiusDp) {
        boolean dark = isDark(c);
        float dens = c.getResources().getDisplayMetrics().density;
        float r = radiusDp * dens + 0.5f;
        int strokePx = (int) (1.5f * dens + 0.5f);

        // 1. 半透明底（更通透：暗色 27% / 亮色 47%，让背景光透上来）
        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                dark ? new int[]{0x462A3246, 0x2A242B3B}
                     : new int[]{0x5CFFFFFF, 0x2BFFFFFF});
        base.setCornerRadius(r);

        // 1.1 v5.5.104 流体色团：青绿 → 蓝紫的斜向染色，和 Compose 侧 FluidLayer 同色系
        GradientDrawable fluid = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                dark ? new int[]{0x4D22E3C3, 0x3322D3EE, 0x3D8B5CF6, 0x00000000}
                     : new int[]{0x2422C7B0, 0x1E3B82F6, 0x1EA78BFA, 0x00000000});
        fluid.setCornerRadius(r);

        // 2. 中部玻璃反光带
        GradientDrawable midGlow = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                dark ? new int[]{0x00FFFFFF, 0x4AFFFFFF, 0x00FFFFFF}
                     : new int[]{0x00FFFFFF, 0x52FFFFFF, 0x00FFFFFF});
        midGlow.setCornerRadius(r);

        // 3. 顶部高光
        GradientDrawable topGlow = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                dark ? new int[]{0xB6FFFFFF, 0x00FFFFFF, 0x00FFFFFF}
                     : new int[]{0x8CFFFFFF, 0x00FFFFFF, 0x00FFFFFF});
        topGlow.setCornerRadius(r);

        // 4. 底部内阴影
        GradientDrawable bottomShade = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                dark ? new int[]{0x46FFFFFF, 0x00FFFFFF}
                     : new int[]{0x14FFFFFF, 0x00FFFFFF});
        bottomShade.setCornerRadius(r);

        // 5. 边缘亮边
        GradientDrawable stroke = new GradientDrawable();
        stroke.setColor(0x00000000);
        stroke.setCornerRadius(r);
        stroke.setStroke(strokePx, dark ? 0x8CFFFFFF : 0xFAFFFFFF);

        // 5.1 内圈彩色折射边：贴住内沿的极细冷光，立体感来自“玻璃有厚度”
        GradientDrawable innerEdge = new GradientDrawable();
        innerEdge.setColor(0x00000000);
        innerEdge.setCornerRadius(Math.max(0f, r - strokePx * 1.6f));
        innerEdge.setStroke((int) (1f * dens + 0.5f),
                dark ? 0x3A7DD3FC : 0x2E2F6BFF);

        // 6. 外层光晕（底部投影）
        GradientDrawable outer = new GradientDrawable();
        outer.setColor(0x00000000);
        outer.setCornerRadius(r);

        return new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{base, fluid, midGlow, topGlow, bottomShade, stroke, innerEdge});
    }

    /** 玻璃搜索栏：半透明白底 + 大圆角 + 细白描边（顶部搜索框） */
    public static GradientDrawable searchBar(Context c) {
        boolean dark = isDark(c);
        float dens = c.getResources().getDisplayMetrics().density;
        float r = 20f * dens + 0.5f;
        GradientDrawable g = new GradientDrawable();
        g.setColor(dark ? 0xB02A3246 : 0x8CFFFFFF);
        g.setCornerRadius(r);
        g.setStroke((int) (1f * dens + 0.5f), dark ? 0x66FFFFFF : 0xDFFFFFFF);
        return g;
    }

    /** 玻璃底部导航条（v2.1.1：5 层液态玻璃，与功能卡同款质感——更透 + 顶部高光 + 中部反光带 + 白边） */
    public static android.graphics.drawable.Drawable liquidGlassBar(Context c) {
        boolean dark = isDark(c);
        float dens = c.getResources().getDisplayMetrics().density;
        float r = 28f * dens + 0.5f;
        float[] radii = new float[]{r, r, r, r, r, r, r, r};

        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                dark ? new int[]{0x522A3246, 0x33242B3B}
                     : new int[]{0x8CFFFFFF, 0x52FFFFFF});
        base.setCornerRadii(radii);

        GradientDrawable midGlow = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                dark ? new int[]{0x00FFFFFF, 0x38FFFFFF, 0x00FFFFFF}
                     : new int[]{0x00FFFFFF, 0x4AFFFFFF, 0x00FFFFFF});
        midGlow.setCornerRadii(radii);

        GradientDrawable topGlow = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                dark ? new int[]{0xCCFFFFFF, 0x22FFFFFF, 0x00FFFFFF}
                     : new int[]{0x9EFFFFFF, 0x33FFFFFF, 0x00FFFFFF});
        topGlow.setCornerRadii(radii);

        GradientDrawable bottomShade = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                dark ? new int[]{0x40000000, 0x00000000}
                     : new int[]{0x22000000, 0x00000000});
        bottomShade.setCornerRadii(radii);

        GradientDrawable stroke = new GradientDrawable();
        stroke.setCornerRadii(radii);
        stroke.setStroke((int) (1.2f * dens + 0.5f), dark ? 0x7AFFFFFF : 0xFAFFFFFF);

        GradientDrawable innerEdge = new GradientDrawable();
        innerEdge.setColor(0x00000000);
        innerEdge.setCornerRadii(new float[]{
                r - 1.6f * dens, r - 1.6f * dens, r - 1.6f * dens, r - 1.6f * dens,
                r - 1.6f * dens, r - 1.6f * dens, r - 1.6f * dens, r - 1.6f * dens});
        innerEdge.setStroke((int) (1f * dens + 0.5f), dark ? 0x3381D4FA : 0x2E8185F8);

        return new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{base, midGlow, topGlow, bottomShade, stroke, innerEdge});
    }

    /** 底部导航选中图标：玻璃渐变圆底（渐变 + 顶部高光 + 白描边） */
    public static android.graphics.drawable.Drawable glassNavIconBg(Context c, boolean dark) {
        float dens = c.getResources().getDisplayMetrics().density;
        float r = 17.5f * dens + 0.5f;
        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                dark ? new int[]{0xFF2563EB, 0xFF8B5CF6}
                     : new int[]{0xFF2563EB, 0xFF7C3AED});
        base.setCornerRadius(r);
        GradientDrawable glow = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x59FFFFFF, 0x00FFFFFF});
        glow.setCornerRadius(r);
        GradientDrawable stroke = new GradientDrawable();
        stroke.setCornerRadius(r);
        stroke.setStroke((int) (1f * dens + 0.5f), 0xFFFFFFFF);
        return new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{base, glow, stroke});
    }

    /** 玻璃底部导航条（旧版，保留兼容） */
    public static GradientDrawable glassBar(Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadii(new float[]{
                dp(c, 20), dp(c, 20), dp(c, 20), dp(c, 20), 0, 0, 0, 0});
        if (isDark(c)) {
            g.setColor(0xCC131A29);
            g.setStroke(dp(c, 1), 0x40FFFFFF);
        } else {
            g.setColor(0xF2FFFFFF);
            g.setStroke(dp(c, 1), 0xB3FFFFFF);
        }
        return g;
    }

    // ================= 设计系统辅助（v3.0 UI 升级地基） =================

    /** dp 转 px（公开版，供各页面统一使用） */
    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 主题自适应状态栏：深色→深底深色图标；浅色→浅底浅色图标。
     *  供不继承 BaseActivity 的页面（Download/Update/WebApps/WebAppViewer 等）调用。 */
    public static void applyStatusBar(Activity a) {
        boolean dark = isDark(a);
        if (Build.VERSION.SDK_INT >= 21) {
            a.getWindow().setStatusBarColor(dark ? 0xFF0B1222 : 0xFFD5E4F8);
            a.getWindow().setNavigationBarColor(dark ? 0xFF04050A : 0xFFF7FAFF);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            // Android 9+ 的三键导航分隔线跟随玻璃底色，不再默认一条突兀的黑线
            a.getWindow().setNavigationBarDividerColor(dark ? 0x22FFFFFF : 0x22000000);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            a.getWindow().setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 23) {
            int flags = a.getWindow().getDecorView().getSystemUiVisibility();
            if (dark) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                if (dark) {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                } else {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            a.getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    /** 强调色：浅蓝 / 深蓝 */
    public static int accentColor(Context c) {
        return isDark(c) ? 0xFF60A5FA : 0xFF2563EB;
    }

    /** 强调渐变：按钮 / 选中态 / 渐变字统一蓝紫 */
    public static int[] accentGradient(Context c) {
        return isDark(c)
                ? new int[]{0xFF3B82F6, 0xFF8B5CF6}
                : new int[]{0xFF2563EB, 0xFF7C3AED};
    }

    /** 状态胶囊底：主题色 16% 透明填充 + 同色细描边。 */
    public static GradientDrawable tintPill(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor((0x28 << 24) | (color & 0x00FFFFFF));
        g.setCornerRadius(radiusDp * c.getResources().getDisplayMetrics().density + 0.5f);
        g.setStroke(dp(c, 1), (0x66 << 24) | (color & 0x00FFFFFF));
        return g;
    }

    /** 胶囊按钮底：filled=蓝紫渐变白字；非 filled=透明描边主题色。圆角=高度/2。 */
    public static GradientDrawable pillButton(Context c, int heightDp, boolean filled) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, heightDp) / 2f);
        if (filled) {
            g.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
            g.setColors(accentGradient(c));
        } else {
            g.setColor(0x00000000);
            g.setStroke(dp(c, 1), accentColor(c));
        }
        return g;
    }

    /** 内页统一标题：26sp bold + 左侧冷光竖条 + 深浅色自适应渐变字。 */
    public static TextView pageTitle(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(26);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(textColor(c));
        t.setLetterSpacing(0.01f);
        t.setIncludeFontPadding(false);
        GradientDrawable bar = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, accentGradient(c));
        bar.setSize(dp(c, 4), dp(c, 26));
        t.setCompoundDrawablesWithIntrinsicBounds(bar, null, null, null);
        t.setCompoundDrawablePadding(dp(c, 12));
        t.setPadding(0, dp(c, 2), 0, dp(c, 2));
        gradientText(t, isDark(c)
                ? new int[]{0xFFFFFFFF, 0xFFBFD2FF}
                : new int[]{0xFF0B1526, 0xFF2455C3});
        return t;
    }

    /** 卡片 3D 倾斜按压：手指落点决定左右倾斜，松开回弹，给液态卡片一点空间感。 */
    public static void addTiltPress(View v) {
        final float dens = v.getResources().getDisplayMetrics().density;
        try { v.setCameraDistance(8000f * dens); } catch (Throwable ignored) {}
        v.setOnTouchListener((view, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                float p = event.getX() / Math.max(1f, (float) view.getWidth());
                float ry = (p - 0.5f) * 10f;
                float rx = (event.getY() / Math.max(1f, (float) view.getHeight()) - 0.5f) * -4f;
                view.animate().rotationY(ry).rotationX(rx)
                        .scaleX(0.98f).scaleY(0.98f)
                        .setDuration(UiMotion.PRESS)
                        .setInterpolator(UiMotion.EASE_OUT)
                        .start();
            } else if (event.getAction() == android.view.MotionEvent.ACTION_UP
                    || event.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                view.animate().rotationY(0f).rotationX(0f)
                        .scaleX(1f).scaleY(1f)
                        .setDuration(UiMotion.CARD)
                        .setInterpolator(UiMotion.EASE_OUT)
                        .start();
            }
            return false;
        });
    }

    /** 给View加按压缩放动画（按压时缩小，松开恢复） */
    public static void addPressAnimation(View v) {
        v.setOnTouchListener((view, event) -> {
            switch (event.getAction()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                    UiMotion.pressIn(view);
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    UiMotion.pressOut(view);
                    break;
            }
            return false;
        });
    }

    /** 板块标题：16sp bold + 左侧 4dp 蓝紫渐变竖条装饰 */
    public static TextView sectionTitle(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(textColor(c));
        GradientDrawable bar = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, accentGradient(c));
        bar.setSize(dp(c, 4), dp(c, 18));
        t.setCompoundDrawablesWithIntrinsicBounds(bar, null, null, null);
        t.setCompoundDrawablePadding(dp(c, 8));
        return t;
    }

    /** 图标衬底：color 的 18% 透明度圆角方块，配合 Icons 图标使用 */
    public static GradientDrawable iconTile(Context c, int color, int sizeDp, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor((0x2E << 24) | (color & 0x00FFFFFF));
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }
}
