package com.ocrservice.lab.parse;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 项目名称、代号和字典别名共用的清洗规则。 */
public final class NameNormalizer {
    private static final Pattern QUOTES = Pattern.compile("[\"'`“”„‟‘’‚‛′″「」『』]");
    /** 开头的互认标记:★ ☆ * ▲ 和【晋HR】一类。 */
    private static final Pattern LEADING_MARKS =
            Pattern.compile("^(?:[★☆*▲]|[【\\[(][\\p{IsHan}\\d]{0,4}[-–—]?(?:HR|互认)[】\\])])+");
    /** 结尾的互认标记:(8-HR)、(HR) 一类。 */
    private static final Pattern TRAILING_MARKS =
            Pattern.compile("(?:[【\\[(][\\p{IsHan}\\d]{0,4}[-–—]?(?:HR|互认)[】\\])]?)+$");
    private static final Pattern CONNECTORS = Pattern.compile("[-‐–—−·・_]");
    /** 行号后面必须有分隔符或空格,所以 "25-羟基维生素D" 不会命中。 */
    private static final Pattern LINE_NUMBER =
            Pattern.compile("^[\\s★☆*▲]*\\d{1,3}(?:\\s*[.、]\\s*(?!\\d)|\\s+)(?=\\S)");
    /** 结尾括号,允许缺少右括号。 */
    private static final Pattern TRAILING_BRACKET = Pattern.compile("^(.+?)[(\\[【]([^()\\[\\]【】]+)[)\\]】]?$");

    public record NameAndCode(String name, String code) {
    }

    private NameNormalizer() {
    }

    /** 用于比较的形式。保留 % 和 #,它们区分百分比和绝对值。 */
    public static String key(String raw) {
        String s = Texts.compact(raw).toUpperCase(Locale.ROOT);
        s = QUOTES.matcher(s).replaceAll("");
        s = LEADING_MARKS.matcher(s).replaceFirst("");
        s = TRAILING_MARKS.matcher(s).replaceFirst("");
        return CONNECTORS.matcher(s).replaceAll("");
    }

    /** 去掉开头行号后的 key;没有行号时为空。行号要在去空白之前判断。 */
    static Optional<String> keyWithoutLineNumber(String raw) {
        Matcher m = LINE_NUMBER.matcher(Texts.nfkc(raw));
        return m.find() ? Optional.of(key(m.replaceFirst(""))) : Optional.empty();
    }

    /** 把 "白细胞(WBC)" 形式的 key 拆成名称和代号。 */
    static Optional<NameAndCode> splitBracket(String key) {
        Matcher m = TRAILING_BRACKET.matcher(key);
        return m.matches() ? Optional.of(new NameAndCode(m.group(1), m.group(2))) : Optional.empty();
    }

    /** 易混字符折叠:1/l/I 视为相同,0/O 视为相同。入参为 key(已统一大写)。 */
    static String foldConfusable(String key) {
        return key.replace('L', '1').replace('I', '1').replace('O', '0');
    }
}
