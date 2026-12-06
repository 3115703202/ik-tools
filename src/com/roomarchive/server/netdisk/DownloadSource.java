package com.roomarchive.server.netdisk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 交给下载引擎的最小任务描述。
 * 现在只做模型，第 1 步再让 PanDownloader/TaskStore 消费。
 */
public final class DownloadSource {
    public String url = "";
    public String fileName = "";
    public long size = 0;
    public String referer = "";
    public String cookie = "";
    public final Map<String, String> headers = new LinkedHashMap<>();
    public String sha256 = "";
    public long expiresAt = 0;
    public String cleanupId = "";
    public String refreshRef = "";
    public String sourceAccountId = "";
    /** 下载内核：ik=IK 分片，compat=兼容单线程。 */
    public String kernel = "";
    /** 用户选择的目标连接数；0 表示按默认 16。 */
    public int connections = 0;
    /** 分片大小；0 表示按默认 4MB。老任务保留原 2MB。 */
    public long chunkSize = 0;

    /** 多源回退：每个源可以有自己的 headers。 */
    public final List<DownloadSource> altSources = new ArrayList<>();
    /** HLS/DASH 音视频分离时的音频地址。 */
    public String mergeAudioUrl = "";
    public final Map<String, String> mergeAudioHeaders = new LinkedHashMap<>();
    /** 抖音等动态照片的视频部分。 */
    public String motionUrl = "";
    public boolean audioOnly = false;

    public DownloadSource copy() {
        DownloadSource d = new DownloadSource();
        d.url = url;
        d.fileName = fileName;
        d.size = size;
        d.referer = referer;
        d.cookie = cookie;
        d.headers.putAll(headers);
        d.sha256 = sha256;
        d.expiresAt = expiresAt;
        d.cleanupId = cleanupId;
        d.refreshRef = refreshRef;
        d.sourceAccountId = sourceAccountId;
        d.kernel = kernel;
        d.connections = connections;
        d.chunkSize = chunkSize;
        d.mergeAudioUrl = mergeAudioUrl;
        d.mergeAudioHeaders.putAll(mergeAudioHeaders);
        d.motionUrl = motionUrl;
        d.audioOnly = audioOnly;
        return d;
    }
}
