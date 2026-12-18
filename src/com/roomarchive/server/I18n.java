package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

/**
 * 轻量英文界面（壳层）。
 *
 * 这个 App 的文案大量硬编码在 185 个 Java 页面里，一次性抽 strings.xml 不现实；
 * 这里用「精确匹配词典 + 挂载后统一替换」的方式，把通用按钮、标题、空态、导航、
 * 桌面分类等高频文案换成英文，其余长句保持中文（不猜、不机翻）。
 * 选择「英文」后需要重建页面才生效，所以切换语言统一走 recreate。
 */
public class I18n {

    private static final String SP = "ik";
    private static final String KEY_LANG = "lang_en";

    private static Map<String, String> DICT;

    private static Map<String, String> dict() {
        if (DICT != null) return DICT;
        Map<String, String> d = new HashMap<>();
        // 导航 / 壳层
        d.put("首页", "Home");
        d.put("工具", "Tools");
        d.put("收藏", "Favorites");
        d.put("游戏库", "Games");
        d.put("我的", "Mine");
        d.put("全部", "All");
        d.put("最近使用", "Recent");
        d.put("清空", "Clear");
        d.put("搜索", "Search");
        d.put("搜索功能", "Search tools");
        d.put("设置", "Settings");
        d.put("更多", "More");
        d.put("详情", "Details");
        d.put("返回", "Back");
        d.put("刷新", "Refresh");
        d.put("重试", "Retry");
        d.put("关闭", "Close");
        d.put("打开", "Open");
        d.put("取消", "Cancel");
        d.put("确定", "OK");
        d.put("确认", "Confirm");
        d.put("保存", "Save");
        d.put("删除", "Delete");
        d.put("编辑", "Edit");
        d.put("添加", "Add");
        d.put("复制", "Copy");
        d.put("粘贴", "Paste");
        d.put("分享", "Share");
        d.put("导出", "Export");
        d.put("导入", "Import");
        d.put("下载", "Download");
        d.put("安装", "Install");
        d.put("卸载", "Uninstall");
        d.put("更新", "Update");
        d.put("重置", "Reset");
        d.put("默认", "Default");
        d.put("开始", "Start");
        d.put("停止", "Stop");
        d.put("暂停", "Pause");
        d.put("继续", "Resume");
        d.put("完成", "Done");
        d.put("历史", "History");
        d.put("记录", "Records");
        d.put("清空记录", "Clear history");
        d.put("已复制", "Copied");
        d.put("加载中", "Loading");
        d.put("加载中…", "Loading…");
        d.put("暂无数据", "No data");
        d.put("暂无记录", "No records");
        d.put("没有数据", "No data");
        d.put("失败", "Failed");
        d.put("成功", "Success");
        d.put("已完成", "Done");
        d.put("进行中", "In progress");
        d.put("等待中", "Waiting");
        d.put("已开启", "On");
        d.put("已关闭", "Off");
        d.put("开启", "On");
        d.put("开启中", "Enabling");
        d.put("关于", "About");
        d.put("关于与更新", "About & updates");
        d.put("帮助", "Help");
        d.put("使用说明", "Guide");
        d.put("常见问题", "FAQ");
        d.put("反馈", "Feedback");
        d.put("隐私政策", "Privacy policy");
        d.put("用户协议", "Terms");
        d.put("版本", "Version");
        d.put("语言", "Language");
        d.put("深色主题", "Dark theme");
        d.put("匿名使用统计", "Anonymous usage stats");
        d.put("公告", "Notices");
        d.put("通知", "Notifications");
        d.put("权限", "Permissions");
        d.put("需要权限", "Permission required");
        d.put("去授权", "Grant");
        d.put("已授权", "Granted");
        d.put("未授权", "Not granted");
        // 桌面 / 列表
        d.put("找到", "Found");
        d.put("个功能", "tools");
        d.put("没有找到相关功能", "No matching tools");
        d.put("换个关键词试试", "Try another keyword");
        d.put("这个分类还没有功能", "No tools in this category");
        d.put("看全部功能", "Show all tools");
        d.put("最近用过的功能会出现在这里", "Recently used tools show up here");
        // 插件 / 下载中心
        d.put("插件中心", "Plugin center");
        d.put("下载中心", "Downloads");
        d.put("下载中", "Downloading");
        d.put("已暂停", "Paused");
        d.put("已安装", "Installed");
        d.put("未安装", "Not installed");
        d.put("可更新", "Update available");
        d.put("检查更新", "Check for updates");
        d.put("插件", "Plugin");
        d.put("扩展", "Extension");
        d.put("内核", "Kernel");
        // 相机 / 媒体
        d.put("拍照", "Photo");
        d.put("相册", "Gallery");
        d.put("视频", "Video");
        d.put("音频", "Audio");
        d.put("图片", "Image");
        d.put("录音", "Record");
        d.put("播放", "Play");
        d.put("停止播放", "Stop");
        // 网络 / 调试
        d.put("无线调试", "Wireless debugging");
        d.put("已连接", "Connected");
        d.put("未连接", "Disconnected");
        d.put("连接中", "Connecting");
        d.put("断开", "Disconnect");
        d.put("连接", "Connect");
        d.put("扫描", "Scan");
        d.put("二维码", "QR code");
        d.put("端口", "Port");
        d.put("地址", "Address");
        d.put("状态", "Status");
        d.put("正常", "OK");
        d.put("异常", "Abnormal");
        // 时间 / 单位
        d.put("今天", "Today");
        d.put("昨天", "Yesterday");
        d.put("明天", "Tomorrow");
        d.put("小时", "h");
        d.put("分钟", "min");
        d.put("秒", "s");
        d.put("毫秒", "ms");
        DICT = d;
        return d;
    }

    public static boolean isEn(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
            return sp.getBoolean(KEY_LANG, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void setEn(Context c, boolean en) {
        try {
            c.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().putBoolean(KEY_LANG, en).apply();
        } catch (Throwable ignored) {}
    }

    /** 精确匹配翻译；没命中就原样返回（长句不猜）。 */
    public static String t(Context c, String zh) {
        if (zh == null || zh.isEmpty()) return zh;
        if (!isEn(c)) return zh;
        String en = dict().get(zh);
        return en == null ? zh : en;
    }

    /** 把一棵视图树里的 TextView 文案换成英文（只换词典里有的，避免半句英文半句中文）。 */
    public static void apply(View root) {
        if (root == null) return;
        Context c = root.getContext();
        if (c == null || !isEn(c)) return;
        walk(root, 0);
    }

    private static void walk(View v, int depth) {
        if (v == null || depth > 80) return;
        try {
            if (v instanceof TextView && !(v instanceof EditText)) {
                TextView tv = (TextView) v;
                CharSequence cur = tv.getText();
                if (cur != null) {
                    String s = cur.toString();
                    String en = dict().get(s);
                    if (en != null && !en.equals(s)) {
                        tv.setText(en);
                        // 已经替换成英文的控件，无障碍描述也同步，避免朗读中文
                        tv.setContentDescription(en);
                    }
                }
            } else if (v instanceof EditText) {
                EditText e = (EditText) v;
                CharSequence hint = e.getHint();
                if (hint != null) {
                    String en = dict().get(hint.toString());
                    if (en != null) e.setHint(en);
                }
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), depth + 1);
            }
        } catch (Throwable ignored) {}
    }
}
