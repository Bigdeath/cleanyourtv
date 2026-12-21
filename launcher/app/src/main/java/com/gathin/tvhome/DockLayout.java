package com.gathin.tvhome;

/** Shared, unit-testable geometry and preference bounds for the dock. */
final class DockLayout {
    private DockLayout() {}
    static boolean valid(int value) { return value >= 0 && value <= 100; }
    static int position(int percent, int minimum, int maximum) {
        int max = Math.max(0, maximum);
        int min = Math.max(0, Math.min(minimum, max));
        return min + Math.round((max - min) * Math.max(0, Math.min(100, percent)) / 100f);
    }
    static int alpha(int percent) {
        return Math.round(255 * Math.max(0, Math.min(100, percent)) / 100f);
    }
}
