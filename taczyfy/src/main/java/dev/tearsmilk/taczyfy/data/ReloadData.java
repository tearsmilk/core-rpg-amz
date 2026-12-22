package dev.tearsmilk.taczyfy.data;

import com.google.gson.annotations.SerializedName;

public final class ReloadData {

    @SerializedName("type")
    public FeedType type = FeedType.MAGAZINE;

    @SerializedName("infinite")
    public boolean infinite = false;

    @SerializedName("feed")
    public ReloadTime feed = new ReloadTime();

    @SerializedName("cooldown")
    public ReloadTime cooldown = new ReloadTime();
}
