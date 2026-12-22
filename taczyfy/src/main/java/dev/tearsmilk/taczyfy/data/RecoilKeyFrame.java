package dev.tearsmilk.taczyfy.data;

import com.google.gson.annotations.SerializedName;

public final class RecoilKeyFrame {

    @SerializedName("time")
    public float time = 0f;

    @SerializedName("value")
    public float[] value = new float[]{0f, 0f};
}
