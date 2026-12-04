package org.chobit.ficwiki.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Arrays;

public enum EntityType {

    CHARACTER("character", "characters"),
    LOCATION("location", "locations"),
    FACTION("faction", "factions"),
    ITEM("item", "items"),
    EVENT("event", "events"),
    TIMELINE("timeline", "timeline");

    private final String code;
    private final String dirName;

    EntityType(String code, String dirName) {
        this.code = code;
        this.dirName = dirName;
    }

    @JsonValue
    public String code() {
        return code;
    }

    public String dirName() {
        return dirName;
    }

    @JsonCreator
    public static EntityType fromCode(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim();
        return Arrays.stream(values())
                .filter(t -> t.code.equalsIgnoreCase(v))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知词条类型: " + raw));
    }
}
