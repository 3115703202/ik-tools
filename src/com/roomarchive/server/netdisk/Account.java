package com.roomarchive.server.netdisk;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 多账号模型占位。第 2 步才接加密存储和各平台登录。
 */
public final class Account {
    public String id = "";
    public String platformId = "";
    public String displayName = "";
    public String nickname = "";
    public String remark = "";
    public boolean primary = false;
    public String cookie = "";
    public String accessToken = "";
    public String refreshToken = "";
    public long expiresAt = 0;
    public long quotaUsed = 0;
    public long quotaTotal = 0;
    public final Map<String, String> extra = new LinkedHashMap<>();
}
