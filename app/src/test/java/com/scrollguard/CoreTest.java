package com.scrollguard;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Arrays;

public class CoreTest {
    @Test public void indexedFeedCountsEachNewItemOnce() {
        Core.SwipeCounter c = new Core.SwipeCounter();
        assertTrue(c.onScroll("a", 0, 0, 1000));
        assertFalse(c.onScroll("a", 0, 1, 1100));
        assertTrue(c.onScroll("a", 1, 1, 2000));
        assertFalse(c.onScroll("a", 1, 1, 3000));
        assertFalse(c.onScroll("a", 0, 1, 4000)); // half swipe back
        assertTrue(c.onScroll("a", 0, 0, 4100));
        assertFalse(c.onScroll("a", 3, 9, 5000)); // ordinary list
    }

    @Test public void unindexedBurstIsOneSwipe() {
        Core.SwipeCounter c = new Core.SwipeCounter();
        assertTrue(c.onScroll("a", -1, -1, 1000));
        assertFalse(c.onScroll("a", -1, -1, 1200));
        assertFalse(c.onScroll("a", -1, -1, 1700));
        assertTrue(c.onScroll("a", -1, -1, 2500));
    }

    @Test public void limitsAndLoosening() {
        assertFalse(Core.overLimit(9, 0, 10, 0));
        assertTrue(Core.overLimit(10, 0, 10, 0));
        assertTrue(Core.overLimit(0, 60, 0, 1));
        assertFalse(Core.overLimit(999, 999, 0, 0));
        assertTrue(Core.loosens(10, 0));
        assertTrue(Core.loosens(10, 11));
        assertFalse(Core.loosens(10, 9));
        assertFalse(Core.loosens(0, 50));
    }

    @Test public void shortPagesAreRecognisedByAddress() {
        assertEquals("m.youtube.com/shorts/jl-5M-gZ_Z0", Core.shortPage("m.youtube.com/shorts/jl-5M-gZ_Z0?feature=share"));
        assertNotNull(Core.shortPage("https://www.instagram.com/reels/abc/"));
        assertNotNull(Core.shortPage("tiktok.com/@a.b/video/123"));
        assertNull(Core.shortPage("m.youtube.com/watch?v=x"));
        assertNull(Core.shortPage("m.youtube.com/shorts/")); // loading, not a video yet
        assertNotNull(Core.shortPage("tiktok.com/foryou"));
        assertNull(Core.shortPage("google.com/search?q=youtube.com/shorts/"));
        assertNull(Core.shortPage("youtube shorts"));
    }

    @Test public void pagerCountsOnlyCompletedSwipes() {
        Core.Pager p = new Core.Pager();
        // Distances captured from YouTube Shorts on a Galaxy S22+.
        assertEquals(0, p.onScroll(0, 2014, 1000));
        assertEquals(0, p.onScroll(851, 2014, 2000));
        assertEquals(1, p.onScroll(980, 2014, 2100)); // 1831 of 2014 is close enough
        assertEquals(0, p.onScroll(183, 2014, 2200));
        // Half swipe that snaps back.
        assertEquals(0, p.onScroll(900, 2014, 6000));
        assertEquals(0, p.onScroll(-900, 2014, 6300));
        // Backwards is a swipe too.
        assertEquals(1, p.onScroll(-2014, 2014, 9000));
        // An abandoned drag does not add up with the next one.
        assertEquals(0, p.onScroll(900, 2014, 12_000));
        assertEquals(0, p.onScroll(900, 2014, 20_000));
    }

    @Test public void sessionsSurviveShortBreaks() {
        assertTrue(Core.sameSession(0, 300_000));
        assertFalse(Core.sameSession(0, 300_001));
    }

    @Test public void clockFormat() {
        assertEquals("00:00:25", Core.clock(25));
        assertEquals("01:02:03", Core.clock(3723));
    }

    @Test public void goalShrinksWeekly() {
        assertEquals(100, Core.goal(100, 10, 0));
        assertEquals(81, Core.goal(100, 10, 2));
    }

    @Test public void bucketsIgnoreRowsOutsideTheRange() {
        int[][] b = Core.buckets(Arrays.asList(
                new long[]{99, 5, 5}, new long[]{100, 1, 10}, new long[]{159, 2, 20}, new long[]{160, 7, 7}),
                100, 60, 2);
        assertArrayEquals(new int[]{1, 2}, b[0]);
        assertArrayEquals(new int[]{10, 20}, b[1]);
    }
}
