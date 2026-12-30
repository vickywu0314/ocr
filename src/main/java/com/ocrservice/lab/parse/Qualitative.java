package com.ocrservice.lab.parse;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public enum Qualitative {
    POSITIVE, NEGATIVE, BORDERLINE;

    static final String TITER = "[<>≤≥]?1:\\d+";
    private static final Pattern PLUS = Pattern.compile("\\+{1,4}|[1-4]\\+");
    private static final Pattern PLUS_OR_TITER = Pattern.compile("\\+{1,4}|[1-4]\\+|" + TITER);
    private static final Pattern MINUS_OR_TITER = Pattern.compile("-|" + TITER);
    private static final Pattern BORDERLINE_SIGN = Pattern.compile("±|\\+/?-");
    private static final Pattern BORDERLINE_DETAIL = Pattern.compile("±|\\+/?-|\\+|" + TITER);
    private static final Pattern WORD = Pattern.compile("(弱阳性|阳性|阴性|可疑)\\(?([^()]*)\\)?");

    /** 识别不了时返回 null;只有滴度或只有数字时不推断。入参为去掉空白、破折号统一为 - 的文本。 */
    static Qualitative parse(String text) {
        String sign = text.startsWith("(") && text.endsWith(")") ? text.substring(1, text.length() - 1) : text;
        if (PLUS.matcher(sign).matches()) {
            return POSITIVE;
        }
        if (sign.equals("-")) {
            return NEGATIVE;
        }
        if (BORDERLINE_SIGN.matcher(sign).matches()) {
            return BORDERLINE;
        }
        Matcher m = WORD.matcher(text);
        if (!m.matches()) {
            return null;
        }
        // 括号内与文字矛盾,如 "阳性(-)",不作判断
        String detail = m.group(2);
        return switch (m.group(1)) {
            case "阳性" -> detail.isEmpty() || PLUS_OR_TITER.matcher(detail).matches() ? POSITIVE : null;
            case "阴性" -> detail.isEmpty() || MINUS_OR_TITER.matcher(detail).matches() ? NEGATIVE : null;
            default -> detail.isEmpty() || BORDERLINE_DETAIL.matcher(detail).matches() ? BORDERLINE : null;
        };
    }
}
