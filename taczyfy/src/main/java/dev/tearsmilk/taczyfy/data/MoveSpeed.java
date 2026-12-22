package dev.tearsmilk.taczyfy.data;

import com.google.gson.annotations.SerializedName;

public final class MoveSpeed {

    @SerializedName("base")
    public float base = 0f;

    @SerializedName("aim")
    public float aim = 0f;

    @SerializedName("reload")
    public float reload = 0f;
}
