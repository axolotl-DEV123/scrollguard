package com.scrollguard;

import android.accessibilityservice.AccessibilityService;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashMap;
import java.util.Map;

public class ScrollService extends AccessibilityService {
    /** After this long without a swipe we assume you stopped scrolling (apps we cannot look into). */
    private static final long IDLE_MS = 180_000;
    private static final String YOUTUBE = "com.google.android.youtube";
    private static final String SHORTS_PAGER = YOUTUBE + ":id/reel_recycler";

    /** Browsers send no usable scroll events, so their address bar is read instead. */
    private static final Map<String, String> URL_BARS = new HashMap<>();
    static {
        for (String chromium : new String[]{"com.android.chrome", "com.brave.browser", "com.microsoft.emmx"}) {
            URL_BARS.put(chromium, chromium + ":id/url_bar");
        }
        URL_BARS.put("com.sec.android.app.sbrowser", "com.sec.android.app.sbrowser:id/location_bar_edit_text");
        URL_BARS.put("org.mozilla.firefox", "org.mozilla.firefox:id/mozac_browser_toolbar_url_view");
    }

    private final Core.SwipeCounter counter = new Core.SwipeCounter();
    private final Core.Pager pager = new Core.Pager();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String feedApp;
    private String lastShort;
    private long lastSwipe;
    private long lastKick;
    private long lastToast;
    private long lastCheck;
    private boolean heard;
    private TextView overlay;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            handler.postDelayed(this, 1000);
            // Screen off: skip before fetching the window tree, to save battery.
            if (!getSystemService(PowerManager.class).isInteractive()) {
                hideOverlay();
                return;
            }
            AccessibilityNodeInfo root = getRootInActiveWindow();
            String pkg = root == null ? "" : String.valueOf(root.getPackageName());
            if (!watching(root, pkg)) {
                hideOverlay();
                return;
            }
            // A paused video is not time lost. The session still stays alive while it is on screen.
            // Silence only means "paused" once this video has made sound: muted web videos still count.
            // shortcut: any app's audio counts (e.g. music over a paused video); per-app playback needs notification access.
            boolean sound = getSystemService(AudioManager.class).isMusicActive();
            heard |= sound;
            boolean playing = sound || !heard;
            Store.get(ScrollService.this).record(pkg, 0, playing ? 1 : 0);
            showOverlay();
            enforce(pkg);
        }
    };

    /** True while a short-video feed is what you are looking at. */
    private boolean watching(AccessibilityNodeInfo root, String pkg) {
        if (root == null) return false;
        if (URL_BARS.containsKey(pkg)) return shortPage(root, pkg) != null;
        if (!Store.get(this).apps().contains(pkg)) return false;
        if (pkg.equals(YOUTUBE)) return onShorts(root);
        return pkg.equals(feedApp) && SystemClock.elapsedRealtime() - lastSwipe < IDLE_MS;
    }

    private static boolean onShorts(AccessibilityNodeInfo root) {
        for (AccessibilityNodeInfo pager : root.findAccessibilityNodeInfosByViewId(SHORTS_PAGER)) {
            if (pager.isVisibleToUser()) return true;
        }
        return false;
    }

    private static String shortPage(AccessibilityNodeInfo root, String browser) {
        for (AccessibilityNodeInfo bar : root.findAccessibilityNodeInfosByViewId(URL_BARS.get(browser))) {
            // A focused bar is being typed into, not showing the page.
            if (!bar.isFocused() && bar.getText() != null) return Core.shortPage(bar.getText().toString());
        }
        return null;
    }

    @Override protected void onServiceConnected() {
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        hideOverlay();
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
        if (URL_BARS.containsKey(pkg)) countBrowser(pkg);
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
        } else if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_SCROLLED && isSwipeSource(pkg, event)) {
            if (pkg.equals(YOUTUBE) && Build.VERSION.SDK_INT >= 28) {
                // Shorts reports distances, so count only pages that really changed, not half swipes.
                AccessibilityNodeInfo source = event.getSource();
                if (source == null) return;
                Rect page = new Rect();
                source.getBoundsInScreen(page);
                int pages = pager.onScroll(event.getScrollDeltaY(), page.height(), event.getEventTime());
                for (int i = 0; i < pages; i++) swiped(pkg);
            } else if (counter.onScroll(pkg, event.getFromIndex(), event.getToIndex(), event.getEventTime())) {
                swiped(pkg);
            }
        }
    }

    /** Every new short has its own address, so an address change is one swipe. */
    private void countBrowser(String pkg) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !pkg.contentEquals(String.valueOf(root.getPackageName()))) return;
        String page = shortPage(root, pkg);
        if (page == null) return;
        page = pkg + " " + page;
        // Only a change within the same browser is a swipe; switching browsers is not.
        if (lastShort != null && lastShort.startsWith(pkg + " ") && !page.equals(lastShort)) {
            lastShort = page;
            swiped(pkg);
        }
        lastShort = page;
    }

    private void swiped(String pkg) {
        feedApp = pkg;
        heard = false;
        lastSwipe = SystemClock.elapsedRealtime();
        Store.get(this).record(pkg, 1, 0);
        if (overlay != null) showOverlay();
        enforce(pkg);
    }

    private boolean isSwipeSource(String pkg, AccessibilityEvent event) {
        AccessibilityNodeInfo source = event.getSource();
        if (pkg.equals(YOUTUBE)) {
            // Only the Shorts pager. It also reports a zero-distance scroll when it merely loads.
            return source != null && SHORTS_PAGER.equals(source.getViewIdResourceName());
        }
        if (source == null) return true;
        // Short-video feeds fill the screen; comment sheets and carousels do not.
        Rect bounds = new Rect();
        source.getBoundsInScreen(bounds);
        return bounds.height() >= getResources().getDisplayMetrics().heightPixels * 0.6;
    }

    private void showOverlay() {
        Store store = Store.get(this);
        int mode = store.prefs.getInt("overlay", Store.OVERLAY_OFF);
        if (mode == Store.OVERLAY_OFF) {
            hideOverlay();
            return;
        }
        long[] today = store.total(Store.today(), Store.today() + 1);
        String text = mode == Store.OVERLAY_TIME ? Core.clock(today[1])
                : mode == Store.OVERLAY_SWIPES ? today[0] + " swipes"
                : Core.clock(today[1]) + "  \u00b7  " + today[0] + " swipes";
        if (overlay == null) {
            float dp = getResources().getDisplayMetrics().density;
            overlay = new TextView(this);
            overlay.setTextColor(0xFFFFFFFF);
            overlay.setTextSize(15);
            overlay.setFontFeatureSettings("tnum");
            overlay.setPadding((int) (12 * dp), (int) (6 * dp), (int) (12 * dp), (int) (6 * dp));
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(0xCC000000);
            pill.setCornerRadius(100 * dp);
            overlay.setBackground(pill);
            WindowManager.LayoutParams where = new WindowManager.LayoutParams(-2, -2,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            where.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            where.y = (int) (48 * dp);
            getSystemService(WindowManager.class).addView(overlay, where);
        }
        overlay.setText(text);
    }

    private void hideOverlay() {
        if (overlay == null) return;
        getSystemService(WindowManager.class).removeView(overlay);
        overlay = null;
    }

    private void enforce(String pkg) {
        if (!Store.get(this).blockedNow()) return;
        // The limit check also runs from background events; only act if the app is really in front.
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && !pkg.contentEquals(String.valueOf(root.getPackageName()))) return;
        // A browser is only blocked on short-video pages, unless you ticked the whole browser.
        if (URL_BARS.containsKey(pkg) && !Store.get(this).apps().contains(pkg)
                && (root == null || shortPage(root, pkg) == null)) return;
        // YouTube is only blocked on Shorts. Leave with Back: Home would pop the video into picture-in-picture.
        boolean youtube = pkg.equals(YOUTUBE);
        if (youtube) {
            if (root == null || !onShorts(root)) return;
            // Events arrive faster than the screen changes; a second Back would close the app.
            if (SystemClock.elapsedRealtime() - lastKick < 1000) return;
        }
        kick(youtube ? GLOBAL_ACTION_BACK : GLOBAL_ACTION_HOME, "Daily limit reached. Blocked until tomorrow.");
    }

    /** Strict mode: leave any system page that names this app (disable, force stop, uninstall). */
    private void guardSettings() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && !root.findAccessibilityNodeInfosByText("ScrollGuard").isEmpty()) {
            kick(GLOBAL_ACTION_HOME, "Strict mode is on. Turn it off in ScrollGuard (takes effect tomorrow).");
        }
    }

    private void kick(int action, String message) {
        performGlobalAction(action);
        long now = SystemClock.elapsedRealtime();
        if (now - lastToast > 3000) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            lastToast = now;
        }
        lastKick = now;
    }
}
