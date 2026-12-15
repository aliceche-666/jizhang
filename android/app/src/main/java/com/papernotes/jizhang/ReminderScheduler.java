package com.papernotes.jizhang;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 备忘提醒的原生排程：AlarmManager + 通知。
 * 同时在 SharedPreferences 里留一份镜像，供开机自启（BootReceiver）重排。
 * 数据真源仍是网页 localStorage，应用每次启动会 cancelAll 后整体重排。
 */
final class ReminderScheduler {
    private static final String PREFS = "papernotes_prefs";
    private static final String KEY = "memo_alarms";

    private ReminderScheduler() {}

    private static PendingIntent intentFor(Context c, String id, String title, String body) {
        Intent i = new Intent(c, ReminderReceiver.class).putExtra("id", id);
        if (title != null) {
            i.putExtra("title", title);
            i.putExtra("body", body == null ? "" : body);
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, id.hashCode(), i, flags);
    }

    static void schedule(Context c, String id, long ts, String title, String body) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent p = intentFor(c, id, title, body);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ts, p);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                // 未获得「闹钟和提醒」权限时退化为允许休眠期触发的非精确闹钟（可能延迟几分钟）
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ts, p);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, ts, p);
            }
            remember(c, id, ts, title, body);
        } catch (Exception ignored) {}
    }

    static void cancel(Context c, String id) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(intentFor(c, id, null, null));
            forget(c, id);
        } catch (Exception ignored) {}
    }

    static void cancelAll(Context c) {
        try {
            JSONArray arr = load(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
                if (am != null) am.cancel(intentFor(c, o.optString("id"), null, null));
            }
            prefs(c).edit().remove(KEY).apply();
        } catch (Exception ignored) {}
    }

    /** 开机/覆盖安装后重排未到期的提醒。 */
    static void rearm(Context c) {
        try {
            JSONArray arr = load(c);
            long now = System.currentTimeMillis();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                long ts = o.optLong("ts");
                if (ts > now) schedule(c, o.optString("id"), ts, o.optString("title"), o.optString("body"));
            }
        } catch (Exception ignored) {}
    }

    static boolean needsExactPermission(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        return am != null && !am.canScheduleExactAlarms();
    }

    static void openExactSettings(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + c.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception e) {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + c.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            } catch (Exception ignored) {}
        }
    }

    /* ---------- 镜像存储 ---------- */

    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static JSONArray load(Context c) {
        try {
            return new JSONArray(prefs(c).getString(KEY, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void remember(Context c, String id, long ts, String title, String body) {
        try {
            JSONArray arr = load(c);
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && !id.equals(o.optString("id"))) next.put(o);
            }
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("ts", ts);
            o.put("title", title == null ? "" : title);
            o.put("body", body == null ? "" : body);
            next.put(o);
            prefs(c).edit().putString(KEY, next.toString()).apply();
        } catch (Exception ignored) {}
    }

    private static void forget(Context c, String id) {
        try {
            JSONArray arr = load(c);
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && !id.equals(o.optString("id"))) next.put(o);
            }
            prefs(c).edit().putString(KEY, next.toString()).apply();
        } catch (Exception ignored) {}
    }
}
