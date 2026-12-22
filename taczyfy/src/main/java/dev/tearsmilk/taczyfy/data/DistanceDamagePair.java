package dev.tearsmilk.taczyfy.data;

public final class DistanceDamagePair {

    private final float distance;
    private final float damage;

    public DistanceDamagePair(float distance, float damage) {
        this.distance = distance;
        this.damage = damage;
    }

    public float distance() {
        return distance;
    }

    public float damage() {
        return damage;
    }
}
