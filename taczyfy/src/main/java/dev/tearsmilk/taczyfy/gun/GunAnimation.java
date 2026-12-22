package dev.tearsmilk.taczyfy.gun;

public record GunAnimation(String name, int frames, double fps, double length, boolean loop, boolean client) {

    public long durationMs() {
        return (long) Math.ceil(frames * 1000.0 / fps);
    }

    public int frameAt(long elapsedMs) {
        int f = (int) Math.floor(elapsedMs * fps / 1000.0);
        if (loop) {
            return Math.floorMod(f, Math.max(1, frames));
        }
        return Math.max(0, Math.min(frames - 1, f));
    }

    public boolean finished(long elapsedMs) {
        return !loop && elapsedMs >= durationMs();
    }
}
