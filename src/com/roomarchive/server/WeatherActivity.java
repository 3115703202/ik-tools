package com.roomarchive.server;

import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 天气：Open-Meteo，支持城市搜索、记忆、刷新、空气质量 */
public class WeatherActivity extends BaseActivity {

    private TextView info;
    private EditText cityInput;
    private final Handler h = new Handler(Looper.getMainLooper());
    private static final String SP = "weather_city";

    private double lat = 21.66, lon = 110.93;
    private String cityName = "茂名";
    private String lastText = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P2.attach(this, "天气");
        android.content.SharedPreferences sp = getSharedPreferences(SP, MODE_PRIVATE);
        lat = Double.longBitsToDouble(sp.getLong("lat", Double.doubleToLongBits(21.66)));
        lon = Double.longBitsToDouble(sp.getLong("lon", Double.doubleToLongBits(110.93)));
        cityName = sp.getString("name", "茂名");

        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(20));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, "天气"));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        cityInput = new EditText(this);
        cityInput.setSingleLine(true);
        cityInput.setText(cityName);
        cityInput.setTextSize(15);
        cityInput.setTextColor(Tools.textColor(this));
        cityInput.setHintTextColor(Tools.subTextColor(this));
        cityInput.setHint("输入城市，如 广州");
        android.graphics.drawable.GradientDrawable ibg = new android.graphics.drawable.GradientDrawable();
        ibg.setColor(Tools.cardColor(this));
        ibg.setCornerRadius(dp(12));
        cityInput.setBackground(ibg);
        cityInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        row.addView(cityInput, ilp);

        Button search = new Button(this);
        search.setText("查询");
        search.setAllCaps(false);
        search.setTextColor(Color.WHITE);
        search.setBackground(Tools.pillButton(this, 46, true));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(88), dp(48));
        blp.leftMargin = dp(8);
        row.addView(search, blp);
        root.addView(row);

        root.addView(spacer(12));

        info = new TextView(this);
        info.setText("加载中…");
        info.setTextSize(14);
        info.setLineSpacing(dp(4), 1f);
        info.setTextColor(Tools.textColor(this));
        info.setPadding(dp(16), dp(16), dp(16), dp(16));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Tools.cardColor(this));
        bg.setCornerRadius(dp(16));
        info.setBackground(bg);
        root.addView(info);
        String cached = P2.get(this, "天气", "cache." + cityName, "");
        if (!cached.isEmpty()) {
            lastText = cached;
            info.setText(cached + "\n\n（离线缓存，正在更新…）");
        }

        Button refresh = new Button(this);
        refresh.setText("刷新");
        refresh.setAllCaps(false);
        refresh.setTextColor(Color.WHITE);
        refresh.setBackground(Tools.pillButton(this, 48, true));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        rlp.topMargin = dp(12);
        root.addView(refresh, rlp);

        Button share = new Button(this);
        share.setText("分享天气");
        share.setAllCaps(false);
        share.setTextColor(Tools.textColor(this));
        share.setBackground(Tools.pillButton(this, 48, false));
        LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        shp.topMargin = dp(8);
        root.addView(share, shp);
        share.setOnClickListener(v -> {
            if (lastText.isEmpty()) {
                P2.toast(this, "等天气加载完成后再分享");
                return;
            }
            P2.shareText(this, cityName + "天气", lastText);
        });

        search.setOnClickListener(v -> searchCity());
        refresh.setOnClickListener(v -> loadWeather());
        cityInput.setOnEditorActionListener((v, actionId, event) -> {
            searchCity();
            return true;
        });

        setContentView(sv);
        loadWeather();
    }

    private void searchCity() {
        String name = cityInput.getText().toString().trim();
        if (TextUtils.isEmpty(name)) {
            Toast.makeText(this, "先输入城市名", Toast.LENGTH_SHORT).show();
            return;
        }
        info.setText("正在查找「" + name + "」…");
        new Thread(() -> {
            try {
                String api = "https://geocoding-api.open-meteo.com/v1/search?name="
                        + URLEncoder.encode(name, "UTF-8") + "&count=1&language=zh&format=json";
                JSONObject jo = new JSONObject(get(api));
                JSONArray arr = jo.optJSONArray("results");
                if (arr == null || arr.length() == 0) {
                    postFail("没有找到「" + name + "」，换个城市名试试");
                    return;
                }
                JSONObject c = arr.getJSONObject(0);
                lat = c.getDouble("latitude");
                lon = c.getDouble("longitude");
                cityName = c.optString("name", name);
                getSharedPreferences(SP, MODE_PRIVATE).edit()
                        .putLong("lat", Double.doubleToLongBits(lat))
                        .putLong("lon", Double.doubleToLongBits(lon))
                        .putString("name", cityName).apply();
                h.post(() -> cityInput.setText(cityName));
                loadWeather();
            } catch (Exception e) {
                postFail("城市查找失败：" + friendly(e));
            }
        }).start();
    }

    private void loadWeather() {
        if (lastText.isEmpty()) info.setText("加载中…");
        else info.setText(lastText + "\n\n（正在更新…）");
        new Thread(() -> {
            try {
                String api = String.format(Locale.US,
                        "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                                + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m"
                                + "&daily=temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max"
                                + "&timezone=Asia/Shanghai&forecast_days=3",
                        lat, lon);
                String body = get(api);
                String aqi = "";
                try {
                    String aqApi = String.format(Locale.US,
                            "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=%.4f&longitude=%.4f&current=pm2_5,pm10,us_aqi",
                            lat, lon);
                    JSONObject aq = new JSONObject(get(aqApi)).getJSONObject("current");
                    aqi = String.format(Locale.US, "\n🍃 空气质量：US AQI %d（PM2.5 %.0f）",
                            aq.optInt("us_aqi"), aq.optDouble("pm2_5"));
                } catch (Exception ignored) {
                }
                postOk(parse(body) + aqi + "\n\n更新：" +
                        new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date()));
            } catch (Exception e) {
                postFail("加载失败：" + friendly(e));
            }
        }).start();
    }

    private String parse(String json) throws Exception {
        JSONObject jo = new JSONObject(json);
        JSONObject cur = jo.getJSONObject("current");
        double temp = cur.getDouble("temperature_2m");
        double feels = cur.getDouble("apparent_temperature");
        int hum = cur.getInt("relative_humidity_2m");
        double wind = cur.getDouble("wind_speed_10m");
        int wcode = cur.getInt("weather_code");

        JSONObject daily = jo.getJSONObject("daily");
        JSONArray tmax = daily.getJSONArray("temperature_2m_max");
        JSONArray tmin = daily.getJSONArray("temperature_2m_min");
        JSONArray times = daily.getJSONArray("time");
        JSONArray codes = daily.getJSONArray("weather_code");
        JSONArray rains = daily.optJSONArray("precipitation_probability_max");

        StringBuilder sb = new StringBuilder();
        sb.append("📍 ").append(cityName).append("\n");
        sb.append(String.format(Locale.US, "🌡️ 当前 %.0f°C（体感 %.0f°C）\n", temp, feels));
        sb.append(String.format(Locale.US, "💧 湿度 %d%%　💨 风速 %.0f km/h\n", hum, wind));
        sb.append("☁️ ").append(wmo(wcode)).append("\n\n未来 3 天：\n");
        for (int i = 0; i < times.length(); i++) {
            sb.append(String.format(Locale.US, "  %s  %.0f°~%.0f°  %s",
                    times.getString(i), tmin.getDouble(i), tmax.getDouble(i), wmo(codes.getInt(i))));
            if (rains != null && i < rains.length()) {
                sb.append("  降水 ").append(rains.optInt(i)).append("%");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    private String get(String api) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", "IKToolbox/5.5.3");
        BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        c.disconnect();
        return sb.toString();
    }

    private void postOk(String s) {
        h.post(() -> {
            if (isFinishing()) return;
            lastText = s;
            info.setText(s);
            info.setContentDescription(s);
            P2.put(this, "天气", "cache." + cityName, s);
            DiagLog.mark("天气", "load-ok", cityName);
        });
    }

    private void postFail(String s) {
        h.post(() -> {
            if (isFinishing()) return;
            String msg = s + "\n\n可检查网络后点“刷新”重试";
            if (lastText.isEmpty()) info.setText(msg);
            else info.setText(lastText + "\n\n⚠️ " + msg);
            DiagLog.mark("天气", "load-fail", s);
        });
    }

    private String friendly(Exception e) {
        String m = e == null || e.getMessage() == null ? "" : e.getMessage();
        String low = m.toLowerCase(Locale.US);
        if (low.contains("unable to resolve host") || low.contains("unknownhost")) return "域名解析失败，请检查网络";
        if (low.contains("timeout") || low.contains("timed out")) return "连接超时，请稍后重试";
        if (low.contains("network is unreachable") || low.contains("failed to connect")) return "网络不可用";
        return m.isEmpty() ? "网络请求异常" : m;
    }

    private String wmo(int code) {
        if (code == 0) return "晴";
        if (code <= 3) return "多云";
        if (code <= 48) return "雾";
        if (code <= 67) return "雨";
        if (code <= 77) return "雪";
        if (code <= 82) return "阵雨";
        if (code <= 99) return "雷暴";
        return "未知";
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }
}
