package dev.tearsmilk.taczyfy.data;

import com.google.gson.annotations.SerializedName;

public final class Recoil {

    @SerializedName("pitch")
    public RecoilKeyFrame[] pitch;

    @SerializedName("yaw")
    public RecoilKeyFrame[] yaw;
}
