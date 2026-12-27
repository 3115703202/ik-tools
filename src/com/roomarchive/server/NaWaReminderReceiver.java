package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** 奶蛙饿了/心情低落时的本地提醒 */
public class NaWaReminderReceiver extends BroadcastReceiver {

    public static final String CH = "nawa_remind";

    @Override public void onReceive(Context c, Intent i) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CH, I18n.t("奶蛙提醒"), NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription(I18n.t("奶蛙饿了或心情低落时提醒"));
                nm.createNotificationChannel(ch);
            }
            int hunger = i.getIntExtra("hunger", 0);
            int mood = i.getIntExtra("mood", 0);
            String text = hunger <= 20 ? I18n.t("奶蛙饿坏了，回来喂一口吧") : I18n.t("奶蛙有点想你，回来陪它玩会儿");
            if (hunger > 20 && mood <= 20) text = I18n.t("奶蛙心情低落，回来逗逗它");
            Intent open = new Intent(c, NaWaActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(c, 7, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            Notification n = (Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, CH) : new Notification.Builder(c))
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(I18n.t("奶蛙"))
                    .setContentText(text)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(7301, n);
        } catch (Throwable ignored) {}
    }
}
