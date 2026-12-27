package com.roomarchive.server.netdisk;

import com.roomarchive.server.I18n;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 网盘账号库：只存 Keystore AES-GCM 密文，不落明文 Cookie / token。
 * 第 2 步先接夸克、UC、123；WebView 登录后由 AccountLoginActivity 导入。
 */
public final class AccountStore extends SQLiteOpenHelper {
    private static final String DB = "ik_netdisk_accounts.db";
    private static final int VERSION = 1;
    private static final String TABLE = "account";
    private static final String ALIAS = "ik.netdisk.account.v1";
    private static final String PREFIX = "ik1:";

    private static volatile AccountStore instance;

    private AccountStore(Context c) {
        super(c.getApplicationContext(), DB, null, VERSION);
    }

    public static void init(Context c) {
        if (c == null) return;
        if (instance == null) {
            synchronized (AccountStore.class) {
                if (instance == null) instance = new AccountStore(c);
            }
        }
    }

    public static AccountStore get(Context c) {
        if (instance == null) init(c);
        return instance;
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                + "id TEXT PRIMARY KEY,"
                + "platform TEXT NOT NULL,"
                + "display_name TEXT NOT NULL DEFAULT '',"
                + "nickname TEXT NOT NULL DEFAULT '',"
                + "remark TEXT NOT NULL DEFAULT '',"
                + "primary_account INTEGER NOT NULL DEFAULT 0,"
                + "secret TEXT NOT NULL DEFAULT '',"
                + "expires_at INTEGER NOT NULL DEFAULT 0,"
                + "quota_used INTEGER NOT NULL DEFAULT 0,"
                + "quota_total INTEGER NOT NULL DEFAULT 0,"
                + "updated_at INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_account_platform ON " + TABLE + "(platform, primary_account)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // 第 1 版只有 account 表，后续新增字段走 ALTER。
        if (oldVersion < 2) {
            try { db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN avatar TEXT NOT NULL DEFAULT ''"); } catch (Throwable ignored) {}
        }
    }

    public List<Account> list(String platform) {
        List<Account> out = new ArrayList<>();
        Cursor c = null;
        try {
            String where = platform == null || platform.length() == 0 ? null : "platform=?";
            String[] args = where == null ? null : new String[]{platform};
            c = getReadableDatabase().query(TABLE, null, where, args,
                    null, null, "primary_account DESC, updated_at DESC");
            while (c.moveToNext()) out.add(read(c));
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return out;
    }

    public Account primary(String platform) {
        if (platform == null || platform.length() == 0) return null;
        List<Account> all = list(platform);
        for (Account a : all) if (a.primary) return a;
        return all.isEmpty() ? null : all.get(0);
    }

    public boolean has(String platform) {
        return primary(platform) != null;
    }

    public String cookieFor(String platform) {
        Account a = primary(platform);
        return a == null || a.cookie == null ? "" : a.cookie;
    }

    public String tokenFor(String platform) {
        Account a = primary(platform);
        return a == null || a.accessToken == null ? "" : a.accessToken;
    }

    public String secretFor(String platform) {
        Account a = primary(platform);
        if (a == null) return "";
        JSONObject o = new JSONObject();
        try {
            o.put("cookie", a.cookie == null ? "" : a.cookie);
            o.put("token", a.accessToken == null ? "" : a.accessToken);
            o.put("refresh", a.refreshToken == null ? "" : a.refreshToken);
        } catch (Throwable ignored) {}
        return o.toString();
    }

    public Account save(String platform, String nickname, String cookie, String token, boolean makePrimary) {
        if (platform == null || platform.length() == 0) return null;
        Account old = null;
        for (Account a : list(platform)) {
            if ((a.cookie == null ? "" : a.cookie).equals(cookie == null ? "" : cookie)
                    && (a.accessToken == null ? "" : a.accessToken).equals(token == null ? "" : token)) {
                old = a;
                break;
            }
        }
        String id = old == null ? UUID.randomUUID().toString() : old.id;
        JSONObject secret = new JSONObject();
        try {
            secret.put("cookie", cookie == null ? "" : cookie);
            secret.put("token", token == null ? "" : token);
        } catch (Throwable ignored) {}
        String enc;
        try {
            enc = encrypt(secret.toString());
        } catch (Throwable t) {
            return null;
        }
        ContentValues v = new ContentValues();
        v.put("id", id);
        v.put("platform", platform);
        v.put("display_name", nickname == null || nickname.length() == 0 ? platform + I18n.t(" 账号") : nickname);
        v.put("nickname", nickname == null ? "" : nickname);
        v.put("remark", "");
        v.put("primary_account", makePrimary || old == null);
        v.put("secret", enc);
        v.put("updated_at", System.currentTimeMillis());
        if (makePrimary || old == null) {
            ContentValues clear = new ContentValues();
            clear.put("primary_account", 0);
            getWritableDatabase().update(TABLE, clear, "platform=?", new String[]{platform});
        }
        getWritableDatabase().insertWithOnConflict(TABLE, null, v, SQLiteDatabase.CONFLICT_REPLACE);
        return primary(platform);
    }

    public void setPrimary(String id, String platform) {
        ContentValues clear = new ContentValues();
        clear.put("primary_account", 0);
        getWritableDatabase().update(TABLE, clear, "platform=?", new String[]{platform});
        ContentValues one = new ContentValues();
        one.put("primary_account", 1);
        getWritableDatabase().update(TABLE, one, "id=?", new String[]{id});
    }

    public void delete(String id) {
        getWritableDatabase().delete(TABLE, "id=?", new String[]{id});
    }

    public void clear(String platform) {
        getWritableDatabase().delete(TABLE, "platform=?", new String[]{platform});
    }

    private Account read(Cursor c) {
        Account a = new Account();
        a.id = c.getString(c.getColumnIndexOrThrow("id"));
        a.platformId = c.getString(c.getColumnIndexOrThrow("platform"));
        a.displayName = c.getString(c.getColumnIndexOrThrow("display_name"));
        a.nickname = c.getString(c.getColumnIndexOrThrow("nickname"));
        a.remark = c.getString(c.getColumnIndexOrThrow("remark"));
        a.primary = c.getInt(c.getColumnIndexOrThrow("primary_account")) == 1;
        a.expiresAt = c.getLong(c.getColumnIndexOrThrow("expires_at"));
        a.quotaUsed = c.getLong(c.getColumnIndexOrThrow("quota_used"));
        a.quotaTotal = c.getLong(c.getColumnIndexOrThrow("quota_total"));
        String raw = c.getString(c.getColumnIndexOrThrow("secret"));
        try {
            JSONObject o = new JSONObject(decrypt(raw));
            a.cookie = o.optString("cookie");
            a.accessToken = o.optString("token");
            a.refreshToken = o.optString("refresh");
        } catch (Throwable ignored) {}
        return a;
    }

    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            KeyStore.Entry e = ks.getEntry(ALIAS, null);
            if (e instanceof KeyStore.SecretKeyEntry) return ((KeyStore.SecretKeyEntry) e).getSecretKey();
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build());
        return kg.generateKey();
    }

    private String encrypt(String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = c.getIV();
        byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] all = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, all, 0, iv.length);
        System.arraycopy(ct, 0, all, iv.length, ct.length);
        return PREFIX + Base64.encodeToString(all, Base64.NO_WRAP);
    }

    private String decrypt(String raw) throws Exception {
        if (raw == null || !raw.startsWith(PREFIX)) throw new Exception(I18n.t("账号密文格式不支持"));
        byte[] all = Base64.decode(raw.substring(PREFIX.length()), Base64.NO_WRAP);
        if (all.length < 13) throw new Exception(I18n.t("账号密文长度异常"));
        byte[] iv = new byte[12];
        byte[] ct = new byte[all.length - 12];
        System.arraycopy(all, 0, iv, 0, 12);
        System.arraycopy(all, 12, ct, 0, ct.length);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        return new String(c.doFinal(ct), StandardCharsets.UTF_8);
    }
}
