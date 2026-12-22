package dev.tearsmilk.taczyfy.data;

import com.google.gson.annotations.SerializedName;

import java.util.EnumMap;
import java.util.Map;

public enum InaccuracyType {
    @SerializedName("stand") STAND,
    @SerializedName("move") MOVE,
    @SerializedName("sneak") SNEAK,
    @SerializedName("lie") LIE,
    @SerializedName("aim") AIM;

    public static Map<InaccuracyType, Float> defaults() {
        Map<InaccuracyType, Float> map = new EnumMap<>(InaccuracyType.class);
        map.put(STAND, 5f);
        map.put(MOVE, 5.75f);
        map.put(SNEAK, 3.5f);
        map.put(LIE, 2.5f);
        map.put(AIM, 0.15f);
        return map;
    }
}
