package dev.tearsmilk.taczyfy.gun;

import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

final class ShooterData {

    enum Reload { NONE, FEEDING, LOOP, FINISHING }

    static final class ActiveRecoil {
        final RecoilCurve pitch;
        final RecoilCurve yaw;
        final long start;

        ActiveRecoil(RecoilCurve pitch, RecoilCurve yaw, long start) {
            this.pitch = pitch;
            this.yaw = yaw;
            this.start = start;
        }
    }

    GunState state;
    int slot = -1;
    long drawUntil;
    long lastShot;
    long nextShot;
    long semiBuffered;
    boolean pendingPress;
    boolean wasUsing;
    int burstLeft;
    long nextBurst;
    long burstReady;
    Reload reload = Reload.NONE;
    long feedAt;
    long reloadStart;
    long endAt;
    long nextRound;
    long boltUntil;
    long lastDry;
    long lastLeft;
    long lastActivity;
    int tracerCounter;
    int hudTick;
    String lastHud;
    String anim;
    boolean animReverse;
    String pose = "hip";
    long animStart;
    String lastCmd;
    long cooldownFor = -1;
    double speedApplied = Double.NaN;
    Vector lastPos;
    Vector moveDelta = new Vector();
    boolean moving;
    final List<ActiveRecoil> recoils = new ArrayList<>();

    boolean reloading() {
        return reload != Reload.NONE;
    }
}
