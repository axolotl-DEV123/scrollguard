package com.scrollguard;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

public class MainActivity extends Activity {
    private static final String[] RANGES = {"Hour", "Day", "Week", "Month", "Year"};
    private static final long[] RANGE_MINUTES = {60, 1440, 7 * 1440, 30 * 1440, 365 * 1440};
    private static final int[] RANGE_BARS = {12, 24, 7, 30, 12};
    /** Order matches the Store.OVERLAY_ constants. */
    private static final String[] OVERLAYS = {"Off", "Time", "Swipes", "Both"};

    private static final int BACKGROUND = 0xFF0F1115, CARD = 0xFF1A1D24, FIELD = 0xFF262A34,
            ACCENT = 0xFFFF4D5A, TEXT = 0xFFF2F3F5, MUTED = 0xFF8B93A3;

    private Store store;
    private LinearLayout page, setup;
    private TextView timeToday, swipesToday, blocked, rangeText, goalText, sessionText;
    private Button strict;
    private final Button[] rangeChips = new Button[RANGES.length];
    private final Button[] overlayChips = new Button[OVERLAYS.length];
    private ChartView chart;
    private EditText limitSwipes, limitMinutes, goalSwipes, goalMinutes, goalPercent;
    private int range = 1;
    private boolean detecting;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable live = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 2000);
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = Store.get(this);
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        page = column();
        page.setPadding(dp(16), dp(20), dp(16), dp(32));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.addView(page);
        setContentView(scroll);

        TextView title = text(page, "ScrollGuard", 28, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);

        setup = card("Detection is off");
        text(setup, "Tap below, open Installed apps and turn on ScrollGuard. If Android says \"restricted "
                + "setting\": Settings > Apps > ScrollGuard > \u22ee > Allow restricted settings.", 14, MUTED);
        primary(setup, "Enable detection", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        LinearLayout hero = card("Lost today");
        timeToday = text(hero, "", 52, TEXT);
        timeToday.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        timeToday.setFontFeatureSettings("tnum");
        swipesToday = text(hero, "", 18, ACCENT);
        blocked = text(hero, "BLOCKED until tomorrow", 14, ACCENT);
        goalText = text(hero, "", 14, MUTED);

        LinearLayout sessions = card("Sessions today");
        text(sessions, "Leaving for 5 minutes or less continues the session.", 14, MUTED);
        sessionText = text(sessions, "", 15, TEXT);

        LinearLayout history = card("History");
        chips(history, RANGES, rangeChips, i -> {
            range = i;
            refresh();
        });
        rangeText = text(history, "", 15, TEXT);
        chart = new ChartView(this);
        history.addView(chart, new LinearLayout.LayoutParams(-1, dp(140)));

        LinearLayout counter = card("On-screen counter");
        text(counter, "Shown on top of short videos.", 14, MUTED);
        chips(counter, OVERLAYS, overlayChips, i -> {
            store.prefs.edit().putInt("overlay", i).apply();
            refresh();
        });

        LinearLayout limit = card("Daily limit");
        text(limit, "0 = off. Tighter limits apply now, looser ones tomorrow.", 14, MUTED);
        limitSwipes = number(limit, "Max swipes per day", store.limitSwipes());
        limitMinutes = number(limit, "Max minutes per day", store.limitMinutes());
        primary(limit, "Save limit", v -> {
            boolean later = store.setLimits(value(limitSwipes), value(limitMinutes));
            toast(later ? "Looser limit starts tomorrow" : "Limit saved");
            refresh();
        });

        LinearLayout blocking = card("Blocking");
        secondary(blocking, "Choose tracked and blocked apps", v -> chooseApps());
        strict = secondary(blocking, "", v -> toggleStrict());

        LinearLayout goal = card("Weekly goal");
        text(goal, "Your target shrinks every week. 0 = off.", 14, MUTED);
        goalSwipes = number(goal, "Starting swipes per day", store.prefs.getInt("goalSwipes", 0));
        goalMinutes = number(goal, "Starting minutes per day", store.prefs.getInt("goalMin", 0));
        goalPercent = number(goal, "Reduce by % each week", store.prefs.getInt("goalPct", 10));
        primary(goal, "Save goal", v -> {
            store.prefs.edit()
                    .putInt("goalSwipes", value(goalSwipes))
                    .putInt("goalMin", value(goalMinutes))
                    .putInt("goalPct", Math.min(90, value(goalPercent)))
                    .putLong("goalDay", Store.today())
                    .apply();
            toast("Goal saved");
            refresh();
        });
    }

    @Override protected void onResume() {
        super.onResume();
        handler.post(live);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(live);
        super.onPause();
    }

    private void refresh() {
        store.applyPending();
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        detecting = enabled != null && enabled.contains(getPackageName() + "/");
        setup.setVisibility(detecting ? View.GONE : View.VISIBLE);

        long day = Store.today();
        long[] now = store.total(day, day + 1);
        timeToday.setText(Core.clock(now[1]));
        swipesToday.setText(now[0] + " swipes");
        blocked.setVisibility(store.blockedNow() ? View.VISIBLE : View.GONE);

        int startSwipes = store.prefs.getInt("goalSwipes", 0), startMinutes = store.prefs.getInt("goalMin", 0);
        int percent = store.prefs.getInt("goalPct", 10);
        long weeks = (day - store.prefs.getLong("goalDay", day)) / 7;
        StringBuilder goal = new StringBuilder();
        if (startSwipes > 0) {
            int target = Core.goal(startSwipes, percent, weeks);
            goal.append("Swipe goal ").append(target).append(now[0] <= target ? ": on track\n" : ": over\n");
        }
        if (startMinutes > 0) {
            int target = Core.goal(startMinutes, percent, weeks);
            goal.append("Time goal ").append(target).append(" min").append(now[1] <= target * 60L ? ": on track\n" : ": over\n");
        }
        long[] week = store.total(day - 6, day + 1), before = store.total(day - 13, day - 6);
        goal.append("Last 7 days: ").append(Core.clock(week[1])).append(", ").append(week[0])
                .append(" swipes\n7 days before: ").append(Core.clock(before[1])).append(", ").append(before[0])
                .append(" swipes");
        goalText.setText(goal);

        List<Store.Session> sessions = store.sessionsSince(Store.startMinute(day) * 60_000);
        StringBuilder list = new StringBuilder(sessions.size() + (sessions.size() == 1 ? " session" : " sessions"));
        for (Store.Session s : sessions.subList(0, Math.min(10, sessions.size()))) {
            list.append('\n').append(DateFormat.getTimeFormat(this).format(new Date(s.start)))
                    .append("  ").append(appName(s.app))
                    .append("  \u00b7  ").append(Core.clock(s.secs))
                    .append("  \u00b7  ").append(s.swipes).append(" swipes");
        }
        sessionText.setText(list);

        long minutes = RANGE_MINUTES[range];
        long start = System.currentTimeMillis() / 60_000 - minutes + 1;
        int[][] bars = Core.buckets(store.since(start), start, minutes, RANGE_BARS[range]);
        int swipes = 0, secs = 0;
        for (int i = 0; i < RANGE_BARS[range]; i++) {
            swipes += bars[0][i];
            secs += bars[1][i];
        }
        rangeText.setText("Past " + RANGES[range].toLowerCase() + ": " + Core.clock(secs) + ", " + swipes + " swipes");
        chart.set(bars[0]);

        select(rangeChips, range);
        select(overlayChips, store.prefs.getInt("overlay", Store.OVERLAY_OFF));
        strict.setText(!store.strict() ? "Turn on strict mode"
                : store.strictEnding() ? "Strict mode ends tomorrow (tap to keep it)" : "Strict mode is ON (tap to end tomorrow)");
    }

    private CharSequence appName(String pkg) {
        try {
            return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0));
        } catch (PackageManager.NameNotFoundException gone) {
            return pkg;
        }
    }

    private void toggleStrict() {
        if (store.strict()) {
            store.setStrict(store.strictEnding());
            refresh();
            return;
        }
        if (!detecting) {
            toast("Enable detection first");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Turn on strict mode?")
                .setMessage("Any Settings screen that shows ScrollGuard will close, so you cannot disable, force stop "
                        + "or uninstall it. This can include the accessibility and app lists. Turning strict mode off "
                        + "takes effect the next day. Automatic date, time and time zone must stay on.\n\n"
                        + "Emergency way out: restart in safe mode.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Turn on", (d, w) -> {
                    if (adminActive()) {
                        store.setStrict(true);
                        refresh();
                        return;
                    }
                    // Strict mode starts only afterwards, or its own guard would close this Settings screen.
                    startActivityForResult(new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, new ComponentName(this, AdminReceiver.class))
                            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Blocks uninstalling while strict mode is on."), 1);
                })
                .show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (adminActive()) store.setStrict(true);
        else toast("Strict mode needs the device admin permission");
        refresh();
    }

    private boolean adminActive() {
        return getSystemService(DevicePolicyManager.class).isAdminActive(new ComponentName(this, AdminReceiver.class));
    }

    private void chooseApps() {
        Set<String> chosen = store.apps();
        TreeMap<String, String> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : getPackageManager().queryIntentActivities(launcher, 0)) {
            String pkg = info.activityInfo.packageName;
            // Never offer this app, Settings or the dialer: blocking them could lock you out of the phone.
            if (pkg.equals(getPackageName()) || pkg.contains("settings") || pkg.contains("dialer")) continue;
            byName.put(info.loadLabel(getPackageManager()) + "\n" + pkg, pkg);
        }
        List<String> packages = new ArrayList<>(byName.values());
        String[] names = byName.keySet().toArray(new String[0]);
        boolean[] ticked = new boolean[names.length];
        for (int i = 0; i < names.length; i++) ticked[i] = chosen.contains(packages.get(i));
        new AlertDialog.Builder(this)
                .setTitle("Tracked and blocked apps")
                .setMultiChoiceItems(names, ticked, (d, which, is) -> {
                    if (is) chosen.add(packages.get(which));
                    else chosen.remove(packages.get(which));
                })
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    toast(store.setApps(chosen) ? "Removed apps stay until tomorrow" : "Saved");
                    refresh();
                })
                .show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private LinearLayout card(String heading) {
        LinearLayout card = column();
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setBackground(round(CARD, 20));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(14);
        page.addView(card, params);
        TextView h = text(card, heading.toUpperCase(), 12, MUTED);
        h.setLetterSpacing(0.12f);
        if (android.os.Build.VERSION.SDK_INT >= 28) h.setAccessibilityHeading(true);
        return card;
    }

    private TextView text(LinearLayout parent, String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(0, dp(3), 0, dp(3));
        parent.addView(t);
        return t;
    }

    private Button button(LinearLayout parent, String label, LinearLayout.LayoutParams params, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setStateListAnimator(null);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(4), 0, dp(4), 0);
        b.setOnClickListener(click);
        parent.addView(b, params);
        return b;
    }

    private void paint(Button b, int fill) {
        b.setTextColor(TEXT);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(fill, 14), null));
    }

    private Button wide(LinearLayout parent, String label, int fill, View.OnClickListener click) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(48));
        params.topMargin = dp(10);
        Button b = button(parent, label, params, click);
        paint(b, fill);
        return b;
    }

    private Button primary(LinearLayout parent, String label, View.OnClickListener click) {
        return wide(parent, label, 0xFFD6303E, click);
    }

    private Button secondary(LinearLayout parent, String label, View.OnClickListener click) {
        return wide(parent, label, FIELD, click);
    }

    private interface Pick {
        void at(int index);
    }

    private void chips(LinearLayout parent, String[] labels, Button[] out, Pick pick) {
        LinearLayout row = new LinearLayout(this);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.topMargin = dp(8);
        rowParams.bottomMargin = dp(8);
        parent.addView(row, rowParams);
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1);
            params.leftMargin = dp(2);
            params.rightMargin = dp(2);
            out[i] = button(row, labels[i], params, v -> pick.at(index));
            out[i].setSingleLine(true);
        }
    }

    private void select(Button[] chips, int chosen) {
        for (int i = 0; i < chips.length; i++) {
            paint(chips[i], i == chosen ? 0xFFD6303E : FIELD);
            chips[i].setSelected(i == chosen);
        }
    }

    private EditText number(LinearLayout parent, String label, int current) {
        text(parent, label, 13, MUTED).setPadding(0, dp(10), 0, dp(4));
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(current));
        e.setTextColor(TEXT);
        e.setContentDescription(label);
        e.setBackground(round(FIELD, 12));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        parent.addView(e);
        return e;
    }

    private static int value(EditText e) {
        try {
            return Integer.parseInt(e.getText().toString().trim());
        } catch (NumberFormatException empty) {
            return 0;
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
