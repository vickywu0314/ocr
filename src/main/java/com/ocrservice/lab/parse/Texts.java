package com.ocrservice.lab.parse;

import java.text.Normalizer;
import java.util.regex.Pattern;

public final class Texts {
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}\\u200B\\uFEFF]+");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");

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

    static boolean hasHan(String text) {
        return HAN.matcher(text).find();
    }
}
