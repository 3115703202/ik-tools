package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** 用 Android Keystore 的 AES/GCM 保护本机 API Key；旧明文首次读取时自动迁移。 */
public final class SecureStore {
    private static final String KS = "AndroidKeyStore";
    private static final String ALIAS = "ik_secure_prefs_v1";
    private static final String PREFIX = "enc:";

    private SecureStore() {}

    public static String get(Context c, String prefs, String key) {
        SharedPreferences sp = c.getSharedPreferences(prefs, Context.MODE_PRIVATE);
        String v = sp.getString(key, "");
        if (v == null || v.isEmpty()) return "";
        if (!v.startsWith(PREFIX)) {
            // 旧版明文：读到时立刻加密写回，避免继续留明文。
            put(c, prefs, key, v);
            return v;
        }
        try {
            byte[] all = Base64.decode(v.substring(PREFIX.length()), Base64.NO_WRAP);
            if (all.length < 13) return "";
            byte[] iv = new byte[12];
            System.arraycopy(all, 0, iv, 0, 12);
            byte[] body = new byte[all.length - 12];
            System.arraycopy(all, 12, body, 0, body.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(body), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    public static void put(Context c, String prefs, String key, String value) {
        SharedPreferences.Editor e = c.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit();
        if (value == null || value.isEmpty()) {
            e.remove(key).apply();
            return;
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey());
            byte[] iv = cipher.getIV();
            byte[] body = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + body.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(body, 0, all, iv.length, body.length);
            e.putString(key, PREFIX + Base64.encodeToString(all, Base64.NO_WRAP)).apply();
        } catch (Throwable t) {
            // Keystore 不可用时宁可清掉，也不把明文写回。
            e.remove(key).apply();
        }
    }

    private static SecretKey secretKey() throws Exception {
        KeyStore ks = KeyStore.getInstance(KS);
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KS);
        kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return kg.generateKey();
    }
}
