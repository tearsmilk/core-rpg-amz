package dev.tearsmilk.taczyfy.data;

import com.google.gson.annotations.SerializedName;

public final class BulletData {

    @SerializedName("life")
    public float life = 10f;

    @SerializedName("bullet_amount")
    public int bulletAmount = 1;

    @SerializedName("damage")
    public float damage = 5f;

    @SerializedName("extra_damage")
    public ExtraDamage extraDamage = null;

    @SerializedName("speed")
    public float speed = 5f;

    @SerializedName("gravity")
    public float gravity = 0f;

    @SerializedName("knockback")
    public float knockback = 0f;

    @SerializedName("friction")
    public float friction = 0.01f;

    @SerializedName("pierce")
    public int pierce = 1;

    @SerializedName("ignite")
    public Ignite ignite = new Ignite(false, false);

    @SerializedName("ignite_entity_time")
    public int igniteEntityTime = 2;

    @SerializedName("tracer_count_interval")
    public int tracerCountInterval = -1;

    @SerializedName("explosion")
    public ExplosionData explosion = null;
}
