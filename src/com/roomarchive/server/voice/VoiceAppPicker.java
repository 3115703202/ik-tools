package com.roomarchive.server.voice;

import android.app.Dialog;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.roomarchive.server.Tools;
import com.roomarchive.server.UiKit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 选择要注入的目标 App：只列能启动的应用，支持搜索和多选。 */
public class VoiceAppPicker {

    public interface OnDone {
        void done(Set<String> packages);
    }

    private static class Entry {
        String label;
        String pkg;
    }

    public static void show(Context context, Set<String> selected, OnDone done) {
        final Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Tools.dp(context, 18), Tools.dp(context, 16),
                Tools.dp(context, 18), Tools.dp(context, 12));
        root.setBackground(Tools.liquidGlassCard(context, 24));

        TextView title = new TextView(context);
        title.setText("选择注入目标");
        title.setTextSize(17);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(context));
        root.addView(title);

        TextView sub = new TextView(context);
        sub.setText("目标 App 录音时会读到这里变声后的声音。可以多选，微信、QQ、游戏都支持。");
        sub.setTextSize(11);
        sub.setTextColor(Tools.subTextColor(context));
        sub.setPadding(0, Tools.dp(context, 6), 0, Tools.dp(context, 8));
        root.addView(sub);

        EditText search = new EditText(context);
        search.setHint("搜索应用名或包名");
        search.setSingleLine(true);
        search.setTextSize(13);
        search.setTextColor(Tools.textColor(context));
        search.setHintTextColor(Tools.subTextColor(context));
        search.setBackground(Tools.liquidGlassCard(context, 16));
        search.setPadding(Tools.dp(context, 12), Tools.dp(context, 8),
                Tools.dp(context, 12), Tools.dp(context, 8));
        root.addView(search, new LinearLayout.LayoutParams(-1, Tools.dp(context, 42)));

        final List<Entry> all = loadApps(context);
        final List<Entry> shown = new ArrayList<>(all);
        final Set<String> picked = new HashSet<>(selected);

        final ListView list = new ListView(context);
        list.setDividerHeight(0);
        list.setBackgroundColor(Color.TRANSPARENT);
        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int position) { return shown.get(position); }
            @Override public long getItemId(int position) { return position; }

            @Override public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, Tools.dp(context, 7), 0, Tools.dp(context, 7));
                CheckBox cb = new CheckBox(context);
                Entry e = shown.get(position);
                cb.setChecked(picked.contains(e.pkg));
                cb.setOnCheckedChangeListener((b, checked) -> {
                    if (checked) picked.add(e.pkg); else picked.remove(e.pkg);
                });
                row.addView(cb);
                LinearLayout text = new LinearLayout(context);
                text.setOrientation(LinearLayout.VERTICAL);
                TextView name = new TextView(context);
                name.setText(e.label);
                name.setTextSize(13);
                name.setTextColor(Tools.textColor(context));
                text.addView(name);
                TextView pkg = new TextView(context);
                pkg.setText(e.pkg);
                pkg.setTextSize(9);
                pkg.setTextColor(Tools.subTextColor(context));
                text.addView(pkg);
                row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
                row.setOnClickListener(v -> {
                    cb.setChecked(!cb.isChecked());
                });
                return row;
            }
        };
        list.setAdapter(adapter);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, 0, 1);
        llp.topMargin = Tools.dp(context, 8);
        root.addView(list, llp);

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                String q = s.toString().trim().toLowerCase(Locale.US);
                shown.clear();
                for (Entry e : all) {
                    if (q.isEmpty() || e.label.toLowerCase(Locale.US).contains(q)
                            || e.pkg.toLowerCase(Locale.US).contains(q)) {
                        shown.add(e);
                    }
                }
                adapter.notifyDataSetChanged();
            }
        });

        LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(0, Tools.dp(context, 10), 0, 0);
        TextView cancel = UiKit.button(context, "取消", false, dialog::dismiss);
        TextView ok = UiKit.button(context, "确定", true, () -> {
            if (done != null) done.done(new HashSet<>(picked));
            dialog.dismiss();
        });
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, Tools.dp(context, 42), 1));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, Tools.dp(context, 42), 1);
        olp.leftMargin = Tools.dp(context, 8);
        buttons.addView(ok, olp);
        root.addView(buttons);

        dialog.setContentView(root);
        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (context.getResources().getDisplayMetrics().widthPixels * 0.92f),
                    (int) (context.getResources().getDisplayMetrics().heightPixels * 0.78f));
            w.setGravity(Gravity.CENTER);
            w.setDimAmount(0.55f);
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
    }

    private static List<Entry> loadApps(Context context) {
        List<Entry> out = new ArrayList<>();
        PackageManager pm = context.getPackageManager();
        List<ApplicationInfo> apps = pm.getInstalledApplications(0);
        for (ApplicationInfo ai : apps) {
            if (ai.packageName.equals(context.getPackageName())) continue;
            boolean launchable = pm.getLaunchIntentForPackage(ai.packageName) != null;
            if (!launchable) continue;
            Entry e = new Entry();
            e.pkg = ai.packageName;
            e.label = pm.getApplicationLabel(ai).toString();
            out.add(e);
        }
        Collections.sort(out, Comparator.comparing(o -> o.label));
        return out;
    }
}
