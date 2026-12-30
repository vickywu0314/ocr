package com.ocrservice.lab.parse;

import com.ocrservice.config.OcrProperties;
import com.ocrservice.lab.dict.LabItem;
import com.ocrservice.lab.dict.LabItemDictionary;
import com.ocrservice.lab.parse.LabItemMatcher.Match;
import com.ocrservice.provider.RawField;
import com.ocrservice.provider.RawLabReport;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 把识别原文转成标准化数据。 */
@Component
public class LabReportParser {
    public static final String TYPE = "LAB_REPORT";
    private static final Logger unmatchedLog = LoggerFactory.getLogger("unmatched-items");

    private final LabItemDictionary dictionary;
    private final LabItemMatcher matcher;
    private final BigDecimal minConfidence;

    public LabReportParser(LabItemDictionary dictionary, LabItemMatcher matcher, OcrProperties properties) {
        this.dictionary = dictionary;
        this.matcher = matcher;
        this.minConfidence = properties.minConfidence();
    }

    public LabReportData parse(RawLabReport raw) {
        RawLabReport.Header h = raw.header();
        Specimen specimen = Specimen.detect(h.specimen(), h.reportName(), h.checkItems());
        Set<String> knownUnits = dictionary.findAll().stream()
                .flatMap(item -> item.unitKeys().stream()).filter(u -> !u.isEmpty()).collect(Collectors.toSet());

        List<Draft> drafts = mergeRangeOnlyRows(raw.rows()).stream()
                .map(row -> interpret(row, specimen, knownUnits)).toList();
        markDuplicates(drafts);

        List<LabReportData.Item> items = drafts.stream().map(Draft::toItem).toList();
        LabReportData.Summary summary = new LabReportData.Summary(items.size(),
                (int) items.stream().filter(i -> i.matchStatus() == MatchStatus.MATCHED).count(),
                (int) items.stream().filter(LabReportData.Item::needsReview).count());
        return new LabReportData(TYPE,
                new LabReportData.Report(h.hospital(), h.reportName(), h.patientName(),
                        stripLeadingColon(h.gender()), stripLeadingColon(h.age()),
                        h.department(), h.specimen(), specimen.label(), h.diagnosis(), h.time()),
                items, summary);
    }

    /** 厂商有时把标签后的冒号带进内容,如 ":8个月";只去冒号,其余原样保留。 */
    private static String stripLeadingColon(String text) {
        if (text == null) {
            return null;
        }
        String stripped = text.replaceFirst("^\\s*[:\\uFF1A]+\\s*", "");
        return stripped.isBlank() ? null : stripped;
    }

    /** 多档参考值会占多行,把只有参考区间的行并回上一行;完全空白的行丢弃。 */
    private static List<RawLabReport.Row> mergeRangeOnlyRows(List<RawLabReport.Row> rows) {
        List<RawLabReport.Row> merged = new ArrayList<>();
        for (RawLabReport.Row row : rows) {
            boolean othersBlank = Stream.of(row.name(), row.code(), row.result(), row.unit(), row.flag(), row.method())
                    .allMatch(RawField::isBlank);
            if (othersBlank && row.range().isBlank()) {
                continue;
            }
            if (!othersBlank || merged.isEmpty()) {
                merged.add(row);
                continue;
            }
            RawLabReport.Row previous = merged.remove(merged.size() - 1);
            String range = previous.range().isBlank()
                    ? row.range().text() : previous.range().text() + "\n" + row.range().text();
            merged.add(new RawLabReport.Row(previous.name(), previous.code(), previous.result(), previous.unit(),
                    new RawField(range, previous.range().confidence()), previous.flag(), previous.method()));
        }
        return merged;
    }

    private Draft interpret(RawLabReport.Row row, Specimen specimen, Set<String> knownUnits) {
        Draft draft = new Draft(row);
        ParsedResult result = ResultParser.parse(row.result().text(), knownUnits);

        String columnUnit = UnitNormalizer.key(row.unit().text());
        String attachedUnit = UnitNormalizer.key(result.unitSuffix());
        if (!columnUnit.isEmpty() && !attachedUnit.isEmpty() && !columnUnit.equals(attachedUnit)) {
            draft.reasons.add(ReviewReason.UNIT_CONFLICT);
        }
        String unitKey = columnUnit.isEmpty() ? attachedUnit : columnUnit;
        String unitText = columnUnit.isEmpty() ? result.unitSuffix() : row.unit().text().strip();

        draft.match = matcher.match(row.name().text(), row.code().text(), unitKey, specimen);
        draft.reasons.addAll(draft.match.reasons());
        if (specimen == Specimen.UNKNOWN) {
            draft.reasons.add(ReviewReason.SPECIMEN_UNKNOWN);
        }
        logForDictionary(row, unitText, specimen, draft);

        LabItem item = draft.match.item();
        applyResult(draft, result, item);
        draft.range = ReferenceRange.parse(row.range().text(), unitKey);
        applyUnit(draft, unitKey, unitText, item);
        applyFlag(draft, Flag.parse(row.flag().text()), Flag.parse(result.flagSuffix()));

        draft.confidence = Stream.of(row.name(), row.result(), row.unit())
                .filter(f -> !f.isBlank()).map(RawField::confidence).filter(Objects::nonNull)
                .min(BigDecimal::compareTo).orElse(null);
        if (draft.confidence == null || draft.confidence.compareTo(minConfidence) < 0) {
            draft.reasons.add(ReviewReason.LOW_CONFIDENCE);
        }
        return draft;
    }

    private static void applyResult(Draft draft, ParsedResult result, LabItem item) {
        boolean qualitative = item != null && item.resultType() == LabItem.ResultType.QUALITATIVE;
        draft.comparator = result.comparator();
        draft.value = result.value();
        draft.textValue = result.text();
        switch (result.kind()) {
            case EMPTY -> draft.reasons.add(ReviewReason.RESULT_EMPTY);
            case UNPARSED -> draft.reasons.add(ReviewReason.RESULT_UNPARSED);
            case DASH -> {
                if (item != null && !qualitative) {
                    draft.textValue = null;
                    draft.reasons.add(ReviewReason.RESULT_EMPTY);
                }
            }
            default -> { }
        }
        if (qualitative) {
            draft.qualitative = result.qualitative();
        }
    }

    /** 标准单位直接采用;可换算的单位连同参考区间一起换算;其余保留原值原单位并标记。 */
    private static void applyUnit(Draft draft, String unitKey, String unitText, LabItem item) {
        draft.unit = unitKey.isEmpty() ? null : unitText;
        if (item == null) {
            return;
        }
        if (unitKey.equals(UnitNormalizer.key(item.unit()))) {
            draft.unit = item.unit();
            return;
        }
        if (unitKey.isEmpty()) {
            draft.reasons.add(ReviewReason.UNIT_MISSING);
            return;
        }
        for (LabItem.Conversion conversion : item.conversions()) {
            if (unitKey.equals(UnitNormalizer.key(conversion.from()))) {
                draft.unit = item.unit();
                draft.value = scale(draft.value, conversion.factor());
                draft.range = new ReferenceRange(scale(draft.range.low(), conversion.factor()),
                        scale(draft.range.high(), conversion.factor()), draft.range.strict());
                return;
            }
        }
        for (String accepted : item.acceptUnits()) {
            if (unitKey.equals(UnitNormalizer.key(accepted))) {
                draft.unit = accepted;
                draft.reasons.add(ReviewReason.UNIT_DIFFERENT);
                return;
            }
        }
        draft.reasons.add(ReviewReason.UNIT_UNKNOWN);
    }

    private static BigDecimal scale(BigDecimal value, BigDecimal factor) {
        if (value == null) {
            return null;
        }
        BigDecimal scaled = value.multiply(factor).stripTrailingZeros();
        return scaled.scale() < 0 ? scaled.setScale(0) : scaled;
    }

    private static void applyFlag(Draft draft, Flag columnFlag, Flag attachedFlag) {
        Flag printed = columnFlag != null ? columnFlag : attachedFlag;
        // 结果带 < > 时真实值未知,不计算也不比对
        Flag computed = draft.value == null || draft.comparator != null ? null : draft.range.evaluate(draft.value);
        draft.flag = printed != null ? printed : computed;

        boolean printedConflict = columnFlag != null && attachedFlag != null
                && columnFlag.direction() != attachedFlag.direction();
        boolean computedConflict = computed != null
                && computed != (printed == null ? Flag.NORMAL : printed.direction());
        if (printedConflict || computedConflict) {
            draft.reasons.add(ReviewReason.FLAG_MISMATCH);
        }
    }

    private static void markDuplicates(List<Draft> drafts) {
        Map<String, List<Draft>> byCode = new HashMap<>();
        for (Draft draft : drafts) {
            if (draft.match.item() != null) {
                byCode.computeIfAbsent(draft.match.item().code(), k -> new ArrayList<>()).add(draft);
            }
        }
        byCode.values().stream().filter(same -> same.size() > 1).flatMap(List::stream)
                .forEach(draft -> draft.reasons.add(ReviewReason.DUPLICATE_ITEM));
    }

    /** 只记名称、代号、单位、标本,不记结果和患者信息。 */
    private static void logForDictionary(RawLabReport.Row row, String unit, Specimen specimen, Draft draft) {
        boolean nameUnknown = draft.reasons.contains(ReviewReason.NAME_UNKNOWN);
        if (draft.match.status() == MatchStatus.MATCHED && !nameUnknown) {
            return;
        }
        unmatchedLog.info("status={} name=[{}] code=[{}] unit=[{}] specimen=[{}]",
                nameUnknown ? ReviewReason.NAME_UNKNOWN : draft.match.status(),
                oneLine(row.name().text()), oneLine(row.code().text()), oneLine(unit), specimen);
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("\\p{Cntrl}+", " ").strip();
    }

    /** 一行的中间状态。 */
    private static final class Draft {
        final RawLabReport.Row row;
        final Set<ReviewReason> reasons = EnumSet.noneOf(ReviewReason.class);
        Match match;
        String comparator;
        BigDecimal value;
        String textValue;
        Qualitative qualitative;
        String unit;
        ReferenceRange range;
        Flag flag;
        BigDecimal confidence;

        Draft(RawLabReport.Row row) {
            this.row = row;
        }

        LabReportData.Item toItem() {
            LabItem item = match.item();
            return new LabReportData.Item(
                    row.name().text(), row.code().text(), row.result().text(), row.unit().text(), row.range().text(),
                    row.flag().text(), row.method().text(),
                    match.status(), item == null ? null : item.code(), item == null ? null : item.name(),
                    match.candidates().stream().map(c -> new LabReportData.Candidate(c.code(), c.name())).toList(),
                    comparator, value, textValue, qualitative, unit, range.low(), range.high(), flag,
                    confidence, !reasons.isEmpty(), List.copyOf(reasons));
        }
    }
}
