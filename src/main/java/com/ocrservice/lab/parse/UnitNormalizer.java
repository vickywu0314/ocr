package com.ocrservice.lab.parse;

import java.util.Locale;
import java.util.regex.Pattern;

public final class UnitNormalizer {
    private static final String SUPERSCRIPTS = "⁰¹²³⁴⁵⁶⁷⁸⁹";
    private static final Pattern SUPERSCRIPT_RUN = Pattern.compile("[" + SUPERSCRIPTS + "]+");
    private static final Pattern LEADING_MULTIPLY = Pattern.compile("^[*×✕x]+");
    private static final Pattern POWER_OF_TEN = Pattern.compile("^10\\*(?=\\d)");
    /** 升被误识:mg/1、IU/m1、mg/I。 */
    private static final Pattern MISREAD_LITRE = Pattern.compile("/([mudnf]?)[1i|]$");
    private static final Pattern PLACEHOLDER = Pattern.compile("^[-–—/]+$");

    private UnitNormalizer() {
    }

    /** 用于比较的形式;单位为空或只是占位符时返回空串。 */
    public static String key(String raw) {
        if (raw == null) {
            return "";
        }
        // 先转上标再做 NFKC,否则 10⁹/L 会变成 109/L
        String s = SUPERSCRIPT_RUN.matcher(raw).replaceAll(run -> {
            StringBuilder digits = new StringBuilder("^");
            run.group().chars().forEach(c -> digits.append(SUPERSCRIPTS.indexOf(c)));
            return digits.toString();
        });
        s = Texts.compact(s).toLowerCase(Locale.ROOT).replace('μ', 'u').replace('µ', 'u');
        s = LEADING_MULTIPLY.matcher(s).replaceFirst("");
        s = POWER_OF_TEN.matcher(s).replaceFirst("10^");
        if (PLACEHOLDER.matcher(s).matches()) {
            return "";
        }
        if (s.equals("f1") || s.equals("fi")) {
            return "fl";
        }
        return MISREAD_LITRE.matcher(s).replaceFirst("/$1l");
    }
}
