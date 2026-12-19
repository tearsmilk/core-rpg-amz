package dev.tearsmilk.taczyfy.data;

import com.google.gson.annotations.SerializedName;

public final class BurstData {

    @SerializedName("continuous_shoot")
    public boolean continuousShoot = false;

    @SerializedName("count")
    public int count = 3;

    @SerializedName("bpm")
    public int bpm = 200;

    @SerializedName("min_interval")
    public double minInterval = 1;
}
