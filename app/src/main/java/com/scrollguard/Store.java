package com.scrollguard;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.provider.Settings;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Settings (SharedPreferences) and per-minute history (SQLite). */
final class Store extends SQLiteOpenHelper {
    static final List<String> DEFAULT_APPS = Arrays.asList(
            "com.google.android.youtube", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
            "com.instagram.android", "com.facebook.katana", "com.snapchat.android");

    static final int OVERLAY_OFF = 0, OVERLAY_TIME = 1, OVERLAY_SWIPES = 2, OVERLAY_BOTH = 3;

    private static Store instance;
    private final Context context;
    final SharedPreferences prefs;

    static synchronized Store get(Context c) {
        if (instance == null) instance = new Store(c.getApplicationContext());
        return instance;
    }

    private Store(Context c) {
        super(c, "history.db", null, 1);
        context = c;
        prefs = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE usage(minute INTEGER PRIMARY KEY, swipes INTEGER NOT NULL, secs INTEGER NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {}

    void add(int swipes, int secs) {
        long minute = System.currentTimeMillis() / 60_000;
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("INSERT OR IGNORE INTO usage VALUES(?,0,0)", new Object[]{minute});
        db.execSQL("UPDATE usage SET swipes=swipes+?, secs=secs+? WHERE minute=?", new Object[]{swipes, secs, minute});
    }

    List<long[]> since(long minute) {
        List<long[]> rows = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT minute,swipes,secs FROM usage WHERE minute>=?", new String[]{String.valueOf(minute)})) {
            while (c.moveToNext()) rows.add(new long[]{c.getLong(0), c.getLong(1), c.getLong(2)});
        }
        return rows;
    }

    /** {swipes, seconds} in [fromDay, toDay), days counted from the epoch in local time. */
    long[] total(long fromDay, long toDay) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT TOTAL(swipes),TOTAL(secs) FROM usage WHERE minute>=? AND minute<?",
                new String[]{String.valueOf(startMinute(fromDay)), String.valueOf(startMinute(toDay))})) {
            c.moveToFirst();
            return new long[]{c.getLong(0), c.getLong(1)};
        }
    }

    private static long startMinute(long day) {
        return LocalDate.ofEpochDay(day).atStartOfDay(ZoneId.systemDefault()).toEpochSecond() / 60;
    }

    static long today() {
        return LocalDate.now().toEpochDay();
    }

    private boolean clockTrusted() {
        // Time zone too: jumping to UTC+14 would also start a new day.
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.AUTO_TIME, 1) == 1
                && Settings.Global.getInt(context.getContentResolver(), Settings.Global.AUTO_TIME_ZONE, 1) == 1;
    }

    Set<String> apps() {
        return new HashSet<>(prefs.getStringSet("apps", new HashSet<>(DEFAULT_APPS)));
    }

    int limitSwipes() { return prefs.getInt("limitSwipes", 0); }
    int limitMinutes() { return prefs.getInt("limitMin", 0); }
    boolean strict() { return prefs.getBoolean("strict", false); }

    private boolean locked() {
        return strict() || limitSwipes() > 0 || limitMinutes() > 0;
    }

    boolean blockedNow() {
        applyPending();
        if (limitSwipes() == 0 && limitMinutes() == 0) return false;
        // Strict mode: a manual clock would hand out a fresh day, so block until it is automatic again.
        if (strict() && !clockTrusted()) return true;
        long[] t = total(today(), today() + 1);
        return Core.overLimit((int) t[0], t[1], limitSwipes(), limitMinutes());
    }

    /** Stricter values apply now, looser ones tomorrow. Returns true if something was postponed. */
    boolean setLimits(int swipes, int minutes) {
        applyPending();
        SharedPreferences.Editor e = prefs.edit();
        boolean later = false;
        if (Core.loosens(limitSwipes(), swipes)) {
            e.putInt("next_limitSwipes", swipes);
            later = true;
        } else {
            e.putInt("limitSwipes", swipes).remove("next_limitSwipes");
        }
        if (Core.loosens(limitMinutes(), minutes)) {
            e.putInt("next_limitMin", minutes);
            later = true;
        } else {
            e.putInt("limitMin", minutes).remove("next_limitMin");
        }
        if (later) e.putLong("next_day", today() + 1);
        e.apply();
        return later;
    }

    boolean setApps(Set<String> wanted) {
        applyPending();
        Set<String> now = apps();
        boolean later = locked() && !wanted.containsAll(now);
        if (later) {
            now.addAll(wanted);
            prefs.edit().putStringSet("apps", now).putStringSet("next_apps", new HashSet<>(wanted))
                    .putLong("next_day", today() + 1).apply();
        } else {
            prefs.edit().putStringSet("apps", new HashSet<>(wanted)).remove("next_apps").apply();
        }
        return later;
    }

    void setStrict(boolean on) {
        applyPending();
        if (on) prefs.edit().putBoolean("strict", true).remove("next_strict").apply();
        else if (strict()) prefs.edit().putBoolean("next_strict", false).putLong("next_day", today() + 1).apply();
    }

    boolean strictEnding() {
        return prefs.contains("next_strict");
    }

    void applyPending() {
        long due = prefs.getLong("next_day", 0);
        if (due == 0 || today() < due || strict() && !clockTrusted()) return;
        SharedPreferences.Editor e = prefs.edit();
        if (prefs.contains("next_limitSwipes")) e.putInt("limitSwipes", prefs.getInt("next_limitSwipes", 0));
        if (prefs.contains("next_limitMin")) e.putInt("limitMin", prefs.getInt("next_limitMin", 0));
        if (prefs.contains("next_apps")) e.putStringSet("apps", prefs.getStringSet("next_apps", null));
        if (prefs.contains("next_strict")) e.putBoolean("strict", false);
        e.remove("next_limitSwipes").remove("next_limitMin").remove("next_apps")
                .remove("next_strict").remove("next_day").apply();
    }
}
