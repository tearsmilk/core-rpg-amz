package dev.tearsmilk.taczyfy.data;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class GunData {

    @SerializedName("ammo")
    public String ammo = null;

    @SerializedName("ammo_amount")
    public int ammoAmount = 30;

    @SerializedName("bolt")
    public Bolt bolt = Bolt.OPEN_BOLT;

    @SerializedName("rpm")
    public int rpm = 300;

    @SerializedName("bullet")
    public BulletData bullet = new BulletData();

    @SerializedName("draw_time")
    public float drawTime = 0.4f;

    @SerializedName("put_away_time")
    public float putAwayTime = 0.4f;

    @SerializedName("sprint_time")
    public float sprintTime = 0.2f;

    @SerializedName("aim_time")
    public float aimTime = 0.2f;

    @SerializedName("bolt_action_time")
    public float boltActionTime = 0f;

    @SerializedName("fire_sound")
    public FireSound fireSound = new FireSound();

    @SerializedName("reload")
    public ReloadData reload = new ReloadData();

    @SerializedName("fire_mode")
    public List<FireMode> fireModes = new ArrayList<>(List.of(FireMode.SEMI));

    @SerializedName("burst_data")
    public BurstData burst = new BurstData();

    @SerializedName("crawl_recoil_multiplier")
    public float crawlRecoilMultiplier = 0.5f;

    @SerializedName("recoil")
    public Recoil recoil = new Recoil();

    @SerializedName("inaccuracy")
    public Map<InaccuracyType, Float> inaccuracy = null;

    @SerializedName("movement_speed")
    public MoveSpeed movementSpeed = new MoveSpeed();

    @SerializedName("weight")
    public float weight = 0f;

    public long shootIntervalMs() {
        int value = rpm <= 0 ? 300 : Math.min(rpm, 1200);
        return 60_000L / value;
    }

    public long burstIntervalMs() {
        if (burst == null || burst.bpm <= 0) {
            return 300;
        }
        return 60_000L / burst.bpm;
    }

    public float inaccuracy(InaccuracyType type) {
        Map<InaccuracyType, Float> map = inaccuracy == null ? InaccuracyType.defaults() : inaccuracy;
        Float value = map.get(type);
        if (value == null) {
            value = InaccuracyType.defaults().get(type);
        }
        return Math.max(value, 0f);
    }
}
