package dev.tearsmilk.prisonyfy.core;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Durations {

    private static final Pattern P = Pattern.compile("(\\d+)\\s*(mo|w|d|h|m|s)");

    private Durations() {
    }

    public static long parseSeconds(String text) {
        if (text == null) {
            return -1;
        }
        String t = text.toLowerCase(Locale.ROOT).replace(" ", "");
        if (t.isEmpty()) {
            return -1;
        }
        Matcher m = P.matcher(t);
        long total = 0;
        int end = 0;
        while (m.find()) {
            if (m.start() != end) {
                return -1;
            }
            end = m.end();
            long n = Long.parseLong(m.group(1));
            total += switch (m.group(2)) {
                case "mo" -> n * 30L * 86400L;
                case "w" -> n * 7L * 86400L;
                case "d" -> n * 86400L;
                case "h" -> n * 3600L;
                case "m" -> n * 60L;
                default -> n;
            };
        }
        return end == t.length() && total > 0 ? total : -1;
    }

    public static String format(long seconds) {
        if (seconds <= 0) {
            return "0с";
        }
        long d = seconds / 86400;
        long h = seconds % 86400 / 3600;
        long m = seconds % 3600 / 60;
        long s = seconds % 60;
        StringBuilder sb = new StringBuilder();
        if (d > 0) {
            sb.append(d).append("д ");
        }
        if (h > 0) {
            sb.append(h).append("ч ");
        }
        if (m > 0 && d == 0) {
            sb.append(m).append("м ");
        }
        if (s > 0 && d == 0 && h == 0) {
            sb.append(s).append("с ");
        }
        return sb.toString().trim();
    }
}
