package com.ocrservice.lab.parse;

import java.math.BigDecimal;

/**
 * 结果列的解析结果,此时还不知道匹配到哪个项目。
 *
 * @param text        NUMBER 时为 null,其余为去掉首尾空白的原文(空则为 null)
 * @param unitSuffix  粘在数字后面的单位,没有时为 null
 * @param flagSuffix  粘在末尾的箭头,没有时为 null
 * @param qualitative 文字对应的定性结果,是否采用由项目类型决定
 */
record ParsedResult(Kind kind, String comparator, BigDecimal value, String text, String unitSuffix,
                    String flagSuffix, Qualitative qualitative) {

    enum Kind {
        NUMBER,
        TEXT,
        EMPTY,
        /** 单个 "-":定性项目表示阴性,定量项目表示没有结果。 */
        DASH,
        UNPARSED
    }
}
