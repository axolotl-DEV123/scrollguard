package com.scrollguard;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

public class MainActivity extends Activity {
    private static final String[] RANGES = {"Hour", "Day", "Week", "Month", "Year"};
    private static final long[] RANGE_MINUTES = {60, 1440, 7 * 1440, 30 * 1440, 365 * 1440};
    private static final int[] RANGE_BARS = {12, 24, 7, 30, 12};

    private Store store;
    private LinearLayout page;
    private TextView status, today, rangeText, goalText, lockText;
    private Button enable, strict;
    private ChartView chart;
    private EditText limitSwipes, limitMinutes, goalSwipes, goalMinutes, goalPercent;
    private int range = 1;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = Store.get(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        page.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(page);
        setContentView(scroll);

        status = text(page, "", 14);
        enable = button(page, "Enable detection", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        text(page, "Today", 22);
        today = text(page, "", 18);
        goalText = text(page, "", 14);

        text(page, "History", 22);
        LinearLayout ranges = new LinearLayout(this);
        page.addView(ranges);
        for (int i = 0; i < RANGES.length; i++) {
            int index = i;
            Button b = button(ranges, RANGES[i], v -> {
                range = index;
                refresh();
            });
            b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        }
        rangeText = text(page, "", 16);
        chart = new ChartView(this);
        page.addView(chart, new LinearLayout.LayoutParams(-1, pad * 10));

        text(page, "Daily limit (0 = off)", 22);
        lockText = text(page, "Tighter limits apply now. Looser ones apply tomorrow.", 14);
        limitSwipes = number("Max swipes per day", store.limitSwipes());
        limitMinutes = number("Max minutes per day", store.limitMinutes());
        button(page, "Save limit", v -> {
            boolean later = store.setLimits(value(limitSwipes), value(limitMinutes));
            toast(later ? "Looser limit starts tomorrow" : "Limit saved");
            refresh();
        });
        button(page, "Choose tracked and blocked apps", v -> chooseApps());
        strict = button(page, "", v -> toggleStrict());

        text(page, "Goal: scroll less every week (0 = off)", 22);
        goalSwipes = number("Starting swipes per day", store.prefs.getInt("goalSwipes", 0));
        goalMinutes = number("Starting minutes per day", store.prefs.getInt("goalMin", 0));
        goalPercent = number("Reduce by % each week", store.prefs.getInt("goalPct", 10));
        button(page, "Save goal", v -> {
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
        refresh();
    }

    private void refresh() {
        store.applyPending();
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean on = enabled != null && enabled.contains(getPackageName() + "/");
        status.setText(on ? "Detection is on." : "Detection is OFF. Tap the button, then turn on ScrollGuard.\n"
                + "If Android says \"restricted setting\": Settings > Apps > ScrollGuard > \u22ee > Allow restricted settings.");
        enable.setVisibility(on ? View.GONE : View.VISIBLE);

        long day = Store.today();
        long[] now = store.total(day, day + 1);
        today.setText(now[0] + " swipes, " + duration(now[1]) + " lost"
                + (store.blockedNow() ? "\nBLOCKED until tomorrow" : ""));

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
        goal.append("Last 7 days: ").append(week[0]).append(" swipes, ").append(duration(week[1]))
                .append("\n7 days before: ").append(before[0]).append(" swipes, ").append(duration(before[1]));
        goalText.setText(goal);

        long minutes = RANGE_MINUTES[range];
        long start = System.currentTimeMillis() / 60_000 - minutes + 1;
        int[][] bars = Core.buckets(store.since(start), start, minutes, RANGE_BARS[range]);
        int swipes = 0, secs = 0;
        for (int i = 0; i < RANGE_BARS[range]; i++) {
            swipes += bars[0][i];
            secs += bars[1][i];
        }
        rangeText.setText("Past " + RANGES[range].toLowerCase() + ": " + swipes + " swipes, " + duration(secs));
        chart.set(bars[0]);

        strict.setText(!store.strict() ? "Turn on strict mode"
                : store.strictEnding() ? "Strict mode ends tomorrow (tap to keep it)" : "Strict mode is ON (tap to end tomorrow)");
    }

    private void toggleStrict() {
        if (store.strict()) {
            store.setStrict(store.strictEnding());
            refresh();
            return;
        }
        if (enable.getVisibility() == View.VISIBLE) {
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

    private static String duration(long secs) {
        return secs < 3600 ? secs / 60 + " min " + secs % 60 + " s" : secs / 3600 + " h " + secs % 3600 / 60 + " min";
    }

    private TextView text(LinearLayout parent, String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setPadding(0, size, 0, size / 2);
        parent.addView(t);
        return t;
    }

    private Button button(LinearLayout parent, String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(click);
        parent.addView(b);
        return b;
    }

    private EditText number(String label, int current) {
        text(page, label, 14);
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(current));
        e.setContentDescription(label);
        page.addView(e);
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
