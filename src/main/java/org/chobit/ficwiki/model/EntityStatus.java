package org.chobit.ficwiki.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Arrays;

public enum EntityStatus {

    DRAFT("draft"),
    PUBLISHED("published"),
    ARCHIVED("archived");

    private final String code;

    EntityStatus(String code) {
        this.code = code;
    }

    @JsonValue
    public String code() {
        return code;
    }

    @JsonCreator
    public static EntityStatus fromCode(String raw) {
        if (raw == null) {
            return DRAFT;
        }
        String v = raw.trim();
        return Arrays.stream(values())
                .filter(s -> s.code.equalsIgnoreCase(v))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知词条状态: " + raw));
    }
}
