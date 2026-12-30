package com.ocrservice.lab.parse;

import java.util.regex.Pattern;

/** 标本大类。 */
public enum Specimen {
    BLOOD("血"),
    URINE("尿"),
    /** 标本明确,但不在字典范围内,如脑脊液。 */
    OTHER(null),
    /** 判断不了。 */
    UNKNOWN(null);

    /** 这些词里的"尿""血"不表示标本:尿素、尿酸是血液项目,隐血是粪便项目。 */
    private static final Pattern NOT_SPECIMEN = Pattern.compile("尿素氮?|尿酸|隐血|潜血");

    private final String label;

    Specimen(String label) {
        this.label = label;
    }

    /** 与字典 specimen 字段一致的写法;不在字典范围内时为 null。 */
    public String label() {
        return label;
    }

    static Specimen detect(String specimen, String reportName, String checkItems) {
        String text = Texts.compact(specimen);
        if (Texts.hasHan(text)) {
            Specimen found = fromText(text);
            return found == null ? OTHER : found;
        }
        Specimen found = fromText(Texts.compact(reportName) + " " + Texts.compact(checkItems));
        return found == null ? UNKNOWN : found;
    }

    /** 都不含时返回 null。 */
    private static Specimen fromText(String text) {
        String s = NOT_SPECIMEN.matcher(text).replaceAll("");
        boolean blood = s.contains("血");
        boolean urine = s.contains("尿");
        if (blood && urine) {
            return UNKNOWN;
        }
        return blood ? BLOOD : urine ? URINE : null;
    }
}
