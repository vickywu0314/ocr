package com.ocrservice.lab.parse;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 参考区间。strict 表示不含边界,来自 {@code >1.15}、{@code <2.59} 这类写法。 */
record ReferenceRange(BigDecimal low, BigDecimal high, boolean strict) {
    static final ReferenceRange NONE = new ReferenceRange(null, null, false);

    private static final String NUM = "(" + Texts.NUMBER + ")";
    private static final Pattern BETWEEN = Pattern.compile(NUM + "(?:-{1,2}|[~〜∼—–−]+)" + NUM);
    private static final Pattern ONE_SIDED = Pattern.compile("(<=|>=|[<>≤≥])" + NUM);
    private static final Pattern WRAPPED = Pattern.compile("^[(\\[](.*)[)\\]]$");

    /** 多档说明等无法解析的内容返回 {@link #NONE}。unitKey 为本行单位,区间末尾带相同单位时忽略它。 */
    static ReferenceRange parse(String raw, String unitKey) {
        // 多行说明:去掉换行会把两行数字拼到一起,必须先排除
        if (raw == null || raw.strip().contains("\n")) {
            return NONE;
        }
        String text = Texts.compact(raw);
        ReferenceRange range = parseCompact(text);
        for (int i = 1; range == NONE && !unitKey.isEmpty() && i < text.length(); i++) {
            if (!Character.isDigit(text.charAt(i)) && Character.isDigit(text.charAt(i - 1))
                    && UnitNormalizer.key(text.substring(i)).equals(unitKey)) {
                range = parseCompact(text.substring(0, i));
            }
        }
        return range;
    }

    private static ReferenceRange parseCompact(String text) {
        Matcher wrapped = WRAPPED.matcher(text);
        String s = wrapped.matches() ? wrapped.group(1) : text;
        Matcher between = BETWEEN.matcher(s);
        if (between.matches()) {
            BigDecimal low = Texts.toNumber(between.group(1));
            BigDecimal high = Texts.toNumber(between.group(2));
            return low.compareTo(high) > 0 ? NONE : new ReferenceRange(low, high, false);
        }
        Matcher oneSided = ONE_SIDED.matcher(s);
        if (oneSided.matches()) {
            String op = oneSided.group(1);
            BigDecimal bound = Texts.toNumber(oneSided.group(2));
            boolean strict = op.equals("<") || op.equals(">");
            return op.startsWith(">") || op.equals("≥")
                    ? new ReferenceRange(bound, null, strict)
                    : new ReferenceRange(null, bound, strict);
        }
        return NONE;
    }

    /** 没有上下限时返回 null。 */
    Flag evaluate(BigDecimal value) {
        if (low == null && high == null) {
            return null;
        }
        int limit = strict ? 0 : -1;
        if (low != null && value.compareTo(low) <= limit) {
            return Flag.LOW;
        }
        if (high != null && high.compareTo(value) <= limit) {
            return Flag.HIGH;
        }
        return Flag.NORMAL;
    }
}
