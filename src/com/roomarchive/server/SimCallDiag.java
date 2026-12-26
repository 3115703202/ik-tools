package com.roomarchive.server;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * 模拟来电的「这一通到底走了哪一档」记录器（v5.5.194）。
 *
 * 以前只把结果写进首页一行小字，用户看不出是系统来电界面响的、还是通知响的、
 * 还是 IK 自己画的浮层——三种都响铃，但表现差别很大，出问题也没法对着排查。
 * 现在每条通道切换都带一个原因码记下来，来电页上直接挂角标，自检里能整段复制。
 */
public final class SimCallDiag {

    /** 本次这通走的通道短名，来电页角标直接显示 */
    public static volatile String channel = "";
    /** 通道确定的时间点（毫秒），用来算「几秒后才弹出来」 */
    public static volatile long channelAt = 0;
    /** 原因码：OK / E-CH1..E-CH6，空表示没记 */
    public static volatile String code = "";
    /** 详情（系统原话或异常文本），可能为空 */
    public static volatile String detail = "";

    private static final int MAX = 24;
    private static final ArrayDeque<String> HIST = new ArrayDeque<>();

    private SimCallDiag() {}

    public static synchronized void set(String ch, String c, String why) {
        channel = ch == null ? "" : ch;
        code = c == null ? "" : c;
        detail = why == null ? "" : why;
        channelAt = System.currentTimeMillis();
        note(channel + (code.isEmpty() ? "" : " [" + code + "]")
                + (detail.isEmpty() ? "" : " " + detail));
    }

    /** 只追加一行历史，不改当前角标 */
    public static synchronized void note(String line) {
        try {
            String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
            HIST.addFirst(t + " " + line);
            while (HIST.size() > MAX) HIST.removeLast();
        } catch (Throwable ignored) {}
    }

    public static synchronized void clear() {
        HIST.clear();
        channel = "";
        code = "";
        detail = "";
        channelAt = 0;
    }

    /** 角标文字：没记录时给个中性的兜底，不假装成功 */
    public static String label() {
        String c = channel;
        if (c == null || c.isEmpty()) return I18n.t("通道未记录");
        return c;
    }

    /** 角标是否代表「这通真的进了系统」 */
    public static boolean inSystem() {
        return I18n.t("系统来电界面").equals(channel) || I18n.t("系统通知").equals(channel);
    }

    /** 自检里贴的那段 */
    public static synchronized String dump() {
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.t("【10 本次通道】")).append(channel.isEmpty() ? I18n.t("还没走过一通") : channel)
                .append(code.isEmpty() ? "" : " · " + code)
                .append(detail.isEmpty() ? "" : " · " + detail);
        if (channelAt > 0) {
            sb.append("（").append((System.currentTimeMillis() - channelAt) / 1000).append(I18n.t(" 秒前）"));
        }
        sb.append('\n');
        sb.append(I18n.t("【11 通道历史】\n"));
        if (HIST.isEmpty()) {
            sb.append(I18n.t("　无记录，先拨一通再看\n"));
        } else {
            int n = 0;
            for (String s : HIST) {
                sb.append("　").append(s).append('\n');
                if (++n >= 8) break;
            }
        }
        return sb.toString();
    }
}
