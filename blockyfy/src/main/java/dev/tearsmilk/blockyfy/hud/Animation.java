package dev.tearsmilk.blockyfy.hud;

import java.util.List;
import java.util.Locale;

public final class Animation {

    private Animation() {
    }

    public static double phase(long frame, double step) {
        double v = (frame * step) % 2.0;
        if (v < 0) {
            v += 2.0;
        }
        return v - 1.0;
    }

    public static String apply(String text, long frame, double step) {
        if (text == null || !text.contains("{phase}")) {
            return text;
        }
        return text.replace("{phase}", String.format(Locale.ROOT, "%.2f", phase(frame, step)));
    }

    public static String frame(List<String> frames, long frame) {
        if (frames == null || frames.isEmpty()) {
            return "";
        }
        return frames.get((int) Math.floorMod(frame, (long) frames.size()));
    }

    public static String teamName(int weight, String player) {
        int w = Math.max(0, Math.min(9999, weight));
        return String.format(Locale.ROOT, "bf%04d_%s", 9999 - w, player.toLowerCase(Locale.ROOT));
    }
}
