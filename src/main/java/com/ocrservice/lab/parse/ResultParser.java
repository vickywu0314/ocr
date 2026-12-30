package com.ocrservice.lab.parse;

import com.ocrservice.lab.parse.ParsedResult.Kind;
import java.math.BigDecimal;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ResultParser {
    private static final Pattern TRAILING_ARROWS = Pattern.compile("\\s*([↑↓▲▼]+)$");
    private static final Pattern DASHES = Pattern.compile("[-‐–—−]");
    private static final Pattern NUMBER =
            Pattern.compile("^(<=|>=|[<>≤≥])?\\s*(-?\\d+(?:\\.\\d+)?)\\s*(.*)$", Pattern.DOTALL);
    private static final Pattern NO_RESULT = Pattern.compile("-{2,}|/+|未做|未检|未测|未查");
    private static final Pattern TITER = Pattern.compile(Qualitative.TITER);
    private static final Pattern DIGIT = Pattern.compile("\\d");

    private ResultParser() {
    }

    /** @param knownUnits 字典中出现过的单位(规范化后)。数字后面的内容只有是已知单位才拆开,否则视为解析失败。 */
    static ParsedResult parse(String raw, Set<String> knownUnits) {
        String original = raw == null ? "" : raw.strip();
        if (Texts.isBlank(original)) {
            return new ParsedResult(Kind.EMPTY, null, null, null, null, null, null);
        }
        String arrows = null;
        // 数字部分用 NFKC 后的文本判断;粘着的单位要取原文,否则上标会丢失
        String body = original.replace('≦', '≤').replace('≧', '≥').replace('⩽', '≤').replace('⩾', '≥');
        Matcher arrowMatcher = TRAILING_ARROWS.matcher(body);
        if (arrowMatcher.find()) {
            arrows = arrowMatcher.group(1);
            body = body.substring(0, arrowMatcher.start());
        }

        ParsedResult number = parseNumber(body, arrows, knownUnits);
        if (number != null) {
            return number;
        }

        String text = DASHES.matcher(Texts.compact(body)).replaceAll("-");
        if (text.isEmpty() || NO_RESULT.matcher(text).matches()) {
            return new ParsedResult(Kind.EMPTY, null, null, original, null, arrows, null);
        }
        if (text.equals("-")) {
            return new ParsedResult(Kind.DASH, null, null, original, null, arrows, Qualitative.NEGATIVE);
        }
        Qualitative qualitative = Qualitative.parse(text);
        boolean plainWords = Texts.hasHan(text) && !DIGIT.matcher(text).find();
        boolean understood = qualitative != null || TITER.matcher(text).matches() || plainWords;
        return new ParsedResult(understood ? Kind.TEXT : Kind.UNPARSED, null, null, original, null, arrows, qualitative);
    }

    private static ParsedResult parseNumber(String body, String arrows, Set<String> knownUnits) {
        Matcher m = NUMBER.matcher(widthFolded(body).strip());
        if (!m.matches()) {
            return null;
        }
        String unit = m.group(3).strip();
        if (!unit.isEmpty() && (UnitNormalizer.key(unit).isEmpty() || !knownUnits.contains(UnitNormalizer.key(unit)))) {
            return null;
        }
        String comparator = m.group(1);
        if (comparator != null) {
            comparator = comparator.replace("<=", "≤").replace(">=", "≥");
        }
        return new ParsedResult(Kind.NUMBER, comparator, new BigDecimal(m.group(2)), null,
                unit.isEmpty() ? null : unit, arrows, null);
    }

    /** 全角 ASCII 转半角;不用 NFKC,以保留单位中的上标。 */
    private static String widthFolded(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            out.append(c >= '\uFF01' && c <= '\uFF5E' ? (char) (c - 0xFEE0) : c == '\u3000' || c == '\u00A0' ? ' ' : c);
        }
        return out.toString();
    }
}
