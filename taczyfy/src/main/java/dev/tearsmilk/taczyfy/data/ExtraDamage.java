package dev.tearsmilk.taczyfy.data;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

public final class ExtraDamage {

    @SerializedName("armor_ignore")
    public float armorIgnore = 0f;

    @SerializedName("head_shot_multiplier")
    public float headShotMultiplier = 1f;

    @SerializedName("damage_adjust")
    public List<DistanceDamagePair> damageAdjust = new ArrayList<>();
}
