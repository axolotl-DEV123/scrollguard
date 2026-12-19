package com.scrollguard;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure logic, no Android imports, so it runs in plain JUnit. */
final class Core {
    private Core() {}

    /** Turns the stream of scroll events (many per swipe) into one count per swipe. */
    static final class SwipeCounter {
        private String app = "";
        private int lastIndex = -1;
        private long lastEvent = -10_000, lastCount = -10_000;

        /** from/to are the visible item indexes, -1 if the app does not report them. */
        boolean onScroll(String pkg, int from, int to, long now) {
            if (!pkg.equals(app)) {
                app = pkg;
                lastIndex = -1;
                lastEvent = -10_000;
            }
            long quiet = now - lastEvent;
            lastEvent = now;
            boolean swipe;
            if (from >= 0) {
                // Two items visible means mid-swipe (or an ordinary list): wait until one page has settled.
                if (to != from) return false;
                swipe = from != lastIndex;
                lastIndex = from;
            } else {
                // No indexes: one burst of events followed by quiet is one swipe.
                swipe = quiet > 600;
            }
            if (!swipe || now - lastCount < 300) return false;
            lastCount = now;
            return true;
        }
    }

    /** Counts pages from scroll distances: only a move that ends one page further is a swipe. */
    static final class Pager {
        private long offset, lastEvent = -10_000;

        /** Returns how many pages were completed by this scroll step. */
        int onScroll(int dy, int pageHeight, long now) {
            // A leftover from an unfinished drag or a lost event must not leak into the next swipe.
            if (now - lastEvent > 2000) offset = 0;
            lastEvent = now;
            if (pageHeight <= 0) return 0;
            offset += dy;
            long pages = Math.round((double) offset / pageHeight);
            if (pages == 0 || Math.abs(offset - pages * pageHeight) > pageHeight / 10) return 0;
            offset -= pages * pageHeight;
            return (int) Math.abs(pages);
        }
    }

    /** Coming back within five minutes continues the session. */
    static boolean sameSession(long lastSeenMs, long nowMs) {
        return nowMs - lastSeenMs <= 5 * 60_000;
    }

    private static final Pattern SHORT_URL = Pattern.compile("(?:https?://)?(?:www\\.|m\\.)?(?:"
            + "youtube\\.com/shorts/|tiktok\\.com/(?:@[^/]+/video/|foryou/?)|instagram\\.com/reels?/|facebook\\.com/reel/"
            + ")(?:(?<=foryou/?)|[^?#\\s]+)");

    /** The address without its query if it is a short-video page, otherwise null. */
    static String shortPage(String url) {
        Matcher m = SHORT_URL.matcher(url.trim());
        return m.lookingAt() ? m.group() : null;
    }

    static String clock(long secs) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d", secs / 3600, secs % 3600 / 60, secs % 60);
    }

    static boolean overLimit(int swipes, long secs, int maxSwipes, int maxMinutes) {
        return maxSwipes > 0 && swipes >= maxSwipes || maxMinutes > 0 && secs >= maxMinutes * 60L;
    }

    /** A limit of 0 means off. Loosening is what has to wait until tomorrow. */
    static boolean loosens(int oldLimit, int newLimit) {
        return oldLimit > 0 && (newLimit == 0 || newLimit > oldLimit);
    }

    static int goal(int start, int percentPerWeek, long weeks) {
        return (int) Math.round(start * Math.pow(1 - percentPerWeek / 100.0, Math.max(0, weeks)));
    }

    /** rows are {minute, swipes, seconds}; returns [0]=swipes and [1]=seconds per bar. */
    static int[][] buckets(List<long[]> rows, long startMinute, long minutes, int bars) {
        int[][] out = new int[2][bars];
        for (long[] row : rows) {
            long offset = row[0] - startMinute;
            if (offset < 0 || offset >= minutes) continue;
            int bar = (int) (offset * bars / minutes);
            out[0][bar] += (int) row[1];
            out[1][bar] += (int) row[2];
        }
        return out;
    }
}
