package dev.tearsmilk.taczyfy.data;

import com.google.gson.annotations.SerializedName;

public final class ExplosionData {

    public boolean explode = false;
    public float delay = 30f;
    public float radius = 5f;
    public float damage = 5f;
    public boolean knockback = false;

    @SerializedName("destroy_block")
    public boolean destroyBlock = false;
}
