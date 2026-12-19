package dev.tearsmilk.taczyfy.gun;

import dev.tearsmilk.taczyfy.data.FireMode;

public final class GunState {

    public final String uid;
    public final GunDefinition gun;
    public int magazine;
    public boolean barrel;
    public FireMode mode;
    public boolean dirty;

    public GunState(String uid, GunDefinition gun, int magazine, boolean barrel, FireMode mode) {
        this.uid = uid;
        this.gun = gun;
        this.magazine = magazine;
        this.barrel = barrel;
        this.mode = mode;
    }

    public int total() {
        return magazine + (barrel ? 1 : 0);
    }
}
