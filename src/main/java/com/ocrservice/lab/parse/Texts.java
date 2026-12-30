package com.ocrservice.lab.parse;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.regex.Pattern;

public final class Texts {
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}\\u200B\\uFEFF]+");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");

    /** 数字,可带千分位。千分位必须是标准写法:1,23 和 0,123 可能是小数点误识,不接受。 */
    static final String NUMBER = "-?(?:[1-9]\\d{0,2}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?";

    private Texts() {
    }

    /** NFKC 规范化:全角转半角等。null 视为空串。 */
    public static String nfkc(String text) {
        return text == null ? "" : Normalizer.normalize(text, Normalizer.Form.NFKC);
    }

    /** NFKC 后去掉所有空白。 */
    public static String compact(String text) {
        return SPACES.matcher(nfkc(text)).replaceAll("");
    }

    public static boolean isBlank(String text) {
        return compact(text).isEmpty();
    }

    /** 入参须匹配 {@link #NUMBER}。 */
    static BigDecimal toNumber(String text) {
        return new BigDecimal(text.replace(",", ""));
    }

    static boolean hasHan(String text) {
        return HAN.matcher(text).find();
    }
}
