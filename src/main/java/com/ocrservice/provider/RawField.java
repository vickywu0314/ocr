package com.ocrservice.provider;

import com.ocrservice.lab.parse.Texts;
import java.math.BigDecimal;

/**
 * 厂商返回的一个字段。
 *
 * @param text       原文;字段缺失时为 null
 * @param confidence 最低置信度;厂商没有给出时为 null
 */
public record RawField(String text, BigDecimal confidence) {
    public static final RawField MISSING = new RawField(null, null);

    public boolean isBlank() {
        return Texts.isBlank(text);
    }
}
