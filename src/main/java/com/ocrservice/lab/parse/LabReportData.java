package com.ocrservice.lab.parse;

import java.math.BigDecimal;
import java.util.List;

/** 返回给调用方的检验报告。 */
public record LabReportData(String type, Report report, List<Item> items, Summary summary) {

    public record Report(String hospital, String reportName, String patientName, String gender, String age,
                         String department, String specimenRaw, String specimen, String diagnosis, String time) {
    }

    public record Item(
            String rawName, String rawCode, String rawResult, String rawUnit, String rawRange, String rawFlag,
            String method,
            MatchStatus matchStatus, String code, String name, List<Candidate> candidates,
            String comparator, BigDecimal value, String textValue, Qualitative qualitative, String unit,
            BigDecimal rangeLow, BigDecimal rangeHigh, Flag flag,
            BigDecimal confidence, boolean needsReview, List<ReviewReason> reviewReasons) {
    }

    public record Candidate(String code, String name) {
    }

    public record Summary(int total, int matched, int needsReview) {
    }
}
