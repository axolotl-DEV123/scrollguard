package com.scrollguard;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

public class ScrollService extends AccessibilityService {
    private static final int TICK_SECONDS = 5;
    /** After this long without a swipe we assume you stopped scrolling. */
    private static final long IDLE_MS = 180_000;

    private final Core.SwipeCounter counter = new Core.SwipeCounter();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String feedApp;
    private long lastSwipe;
    private long lastKick;
    private long lastCheck;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            handler.postDelayed(this, TICK_SECONDS * 1000);
            if (feedApp == null || SystemClock.elapsedRealtime() - lastSwipe > IDLE_MS) return;
            if (!getSystemService(PowerManager.class).isInteractive()) return;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !feedApp.contentEquals(String.valueOf(root.getPackageName()))) return;
            Store.get(ScrollService.this).add(0, TICK_SECONDS);
            enforce(feedApp);
        }
    };

    @Override protected void onServiceConnected() {
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, TICK_SECONDS * 1000);
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        super.onDestroy();
    }

    @Override public void onInterrupt() {}

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getPackageName() == null) return;
        String pkg = event.getPackageName().toString();
        Store store = Store.get(this);

        if (pkg.contains("settings") || pkg.contains("packageinstaller") || pkg.contains("permissioncontroller")) {
            if (store.strict()) guardSettings();
            return;
        }
        if (!store.apps().contains(pkg)) return;

        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            enforce(pkg);
        } else if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            // Catches a blocked app that was not yet in front when its window event arrived.
            long now = SystemClock.elapsedRealtime();
            if (now - lastCheck > 1000) {
                lastCheck = now;
                enforce(pkg);
            }
        } else if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_SCROLLED && isFeedSized(event)
                && counter.onScroll(pkg, event.getFromIndex(), event.getToIndex(), event.getEventTime())) {
            feedApp = pkg;
            lastSwipe = SystemClock.elapsedRealtime();
            store.add(1, 0);
            enforce(pkg);
        }
    }

    /** Short-video feeds fill the screen; comment sheets and carousels do not. */
    private boolean isFeedSized(AccessibilityEvent event) {
        AccessibilityNodeInfo source = event.getSource();
        if (source == null) return true;
        Rect bounds = new Rect();
        source.getBoundsInScreen(bounds);
        return bounds.height() >= getResources().getDisplayMetrics().heightPixels * 0.6;
    }

    private void enforce(String pkg) {
        if (!Store.get(this).blockedNow()) return;
        // The limit check also runs from background events; only act if the app is really in front.
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && !pkg.contentEquals(String.valueOf(root.getPackageName()))) return;
        kick("Daily limit reached. Blocked until tomorrow.");
    }

    /** Strict mode: leave any system page that names this app (disable, force stop, uninstall). */
    private void guardSettings() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && !root.findAccessibilityNodeInfosByText("ScrollGuard").isEmpty()) {
            kick("Strict mode is on. Turn it off in ScrollGuard (takes effect tomorrow).");
        }
    }

    private void kick(String message) {
        performGlobalAction(GLOBAL_ACTION_HOME);
        long now = SystemClock.elapsedRealtime();
        if (now - lastKick > 3000) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        lastKick = now;
    }
}
