package com.ocrservice.lab.parse;

import java.util.Locale;
import java.util.regex.Pattern;

public enum Flag {
    NORMAL, HIGH, LOW, CRITICAL_HIGH, CRITICAL_LOW;

    private static final Pattern HIGH_MARKS = Pattern.compile("[↑▲H高]+");
    private static final Pattern LOW_MARKS = Pattern.compile("[↓▼L低]+");

    /** 解析印刷的标志;没有标志或不认识时返回 null。 */
    static Flag parse(String raw) {
        String s = Texts.compact(raw).toUpperCase(Locale.ROOT);
        if (HIGH_MARKS.matcher(s).matches()) {
            return s.contains("↑↑↑") || s.contains("▲") ? CRITICAL_HIGH : HIGH;
        }
        if (LOW_MARKS.matcher(s).matches()) {
            return s.contains("↓↓↓") || s.contains("▼") ? CRITICAL_LOW : LOW;
        }
        return null;
    }

    /** 不区分是否危急,只看方向。 */
    Flag direction() {
        return switch (this) {
            case CRITICAL_HIGH -> HIGH;
            case CRITICAL_LOW -> LOW;
            default -> this;
        };
    }
}
