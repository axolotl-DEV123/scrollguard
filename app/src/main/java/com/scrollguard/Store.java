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
        super(c, "history.db", null, 2);
        context = c;
        prefs = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE usage(minute INTEGER PRIMARY KEY, swipes INTEGER NOT NULL, secs INTEGER NOT NULL)");
        createSessions(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        createSessions(db);
    }

    private static void createSessions(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE sessions(id INTEGER PRIMARY KEY, app TEXT NOT NULL, start INTEGER NOT NULL, "
                + "last INTEGER NOT NULL, swipes INTEGER NOT NULL, secs INTEGER NOT NULL)");
    }

    static final class Session {
        String app;
        long start, swipes, secs;
    }

    /** Adds to the history and to the app's session; (0,0) only keeps the session alive. */
    void record(String app, int swipes, int secs) {
        if (swipes != 0 || secs != 0) add(swipes, secs);
        long now = System.currentTimeMillis();
        SQLiteDatabase db = getWritableDatabase();
        long id = 0;
        try (Cursor c = db.rawQuery("SELECT id,last FROM sessions WHERE app=? ORDER BY id DESC LIMIT 1", new String[]{app})) {
            if (c.moveToFirst() && Core.sameSession(c.getLong(1), now)) id = c.getLong(0);
        }
        if (id == 0) {
            db.execSQL("INSERT INTO sessions(app,start,last,swipes,secs) VALUES(?,?,?,?,?)",
                    new Object[]{app, now, now, swipes, secs});
        } else {
            db.execSQL("UPDATE sessions SET last=?, swipes=swipes+?, secs=secs+? WHERE id=?",
                    new Object[]{now, swipes, secs, id});
        }
    }

    /** Newest first. Glances with neither a swipe nor played time are left out. */
    List<Session> sessionsSince(long millis) {
        List<Session> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT app,start,swipes,secs FROM sessions WHERE start>=? AND (swipes>0 OR secs>0) ORDER BY start DESC",
                new String[]{String.valueOf(millis)})) {
            while (c.moveToNext()) {
                Session s = new Session();
                s.app = c.getString(0);
                s.start = c.getLong(1);
                s.swipes = c.getLong(2);
                s.secs = c.getLong(3);
                out.add(s);
            }
        }
        return out;
    }

    private void add(int swipes, int secs) {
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

    static long startMinute(long day) {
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
