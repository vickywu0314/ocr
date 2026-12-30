package com.ocrservice.lab;

import static com.ocrservice.TestData.report;
import static com.ocrservice.TestData.row;
import static com.ocrservice.lab.parse.ReviewReason.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.ocrservice.TestData;
import com.ocrservice.lab.dict.YamlLabItemDictionary;
import com.ocrservice.lab.parse.Flag;
import com.ocrservice.lab.parse.LabItemMatcher;
import com.ocrservice.lab.parse.LabReportData;
import com.ocrservice.lab.parse.LabReportData.Item;
import com.ocrservice.lab.parse.LabReportParser;
import com.ocrservice.lab.parse.MatchStatus;
import com.ocrservice.lab.parse.Qualitative;
import com.ocrservice.provider.RawField;
import com.ocrservice.provider.RawLabReport;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

/** 编号对应需求文档第 9 节的验收用例。 */
class LabReportParserTest {
    private static final YamlLabItemDictionary DICT =
            new YamlLabItemDictionary(new ClassPathResource("lab-items.yml"));
    private static final LabReportParser PARSER =
            new LabReportParser(DICT, new LabItemMatcher(DICT), TestData.properties("http://unused"));

    private static Item one(String specimen, String name, String code, String result, String unit, String range,
                            String flag) {
        List<Item> items = PARSER.parse(report(specimen, null, row(name, code, result, unit, range, flag))).items();
        assertThat(items).hasSize(1);
        return items.get(0);
    }

    private static Item blood(String name, String code, String unit) {
        return one("全血", name, code, "1", unit, "", "");
    }

    private static Item result(String name, String result, String unit) {
        return one("血清", name, "", result, unit, "", "");
    }

    private static List<String> candidates(Item item) {
        return item.candidates().stream().map(LabReportData.Candidate::code).toList();
    }

    private static void assertClean(Item item, String code) {
        assertThat(item.code()).isEqualTo(code);
        assertThat(item.matchStatus()).isEqualTo(MatchStatus.MATCHED);
        assertThat(item.reviewReasons()).isEmpty();
        assertThat(item.needsReview()).isFalse();
    }

    private static void assertUnmatched(Item item) {
        assertThat(item.matchStatus()).isEqualTo(MatchStatus.UNMATCHED);
        assertThat(item.code()).isNull();
        assertThat(item.reviewReasons()).contains(UNMATCHED);
    }

    @DisplayName("1-2, 4-9, 11, 21, 23, 24, 26-29 唯一匹配且无需复核")
    @ParameterizedTest(name = "#{0} {1} / {2} / {3}")
    @CsvSource(quoteCharacter = '~', value = {
            "1, ★白细胞计数, WBC, 10^9/L, BLD_WBC",
            "2, *白细胞(WBC), ~~, *10^9/L, BLD_WBC",
            "4, 【晋HR】葡萄糖, Glu, mmol/L, BLD_GLU",
            "5, 丙氨酸氨基转移酶(8-HR), ALT, U/L, BLD_ALT",
            "6, 平均红细胞血红蛋白含量[MC, ~~, pg, BLD_MCH",
            "7, 平均红细胞血红蛋白浓度[MC, ~~, g/L, BLD_MCHC",
            "8, 中性粒细胞计数[NEUT#], ~~, 10^9/L, BLD_NEUT_ABS",
            "8, 中性粒细胞百分率[NEUT%], ~~, %, BLD_NEUT_PCT",
            "9, 网织红细胞计数[RET], ~~, %, BLD_RET_PCT",
            "10, ~~, PCT, %, BLD_PLT_PCT",
            "10, ~~, PCT, ng/mL, BLD_PROCALCITONIN",
            "11, 脂蛋白a, Lp(a), mg/L, BLD_LPA",
            "21, 糖化血红蛋白, HbA1c, %, BLD_HBA1C",
            "23, 免疫球蛋白G4, IgG4, g/L, BLD_IGG4",
            "24, BUN/CREA, ~~, ~~, BLD_BUN_CREA",
            "24, AST/ALT, ~~, ~~, BLD_AST_ALT",
            "26, 肌钙蛋白I, ~~, ng/mL, BLD_CTNI",
            "27, 肌酸激酶同工酶, CK-MB, U/L, BLD_CKMB_ACT",
            "27, 肌酸激酶同工酶, CK-MB, ng/mL, BLD_CKMB_MASS",
            "28, HSCRP, ~~, mg/L, BLD_HSCRP",
            "28, hs-CRP, ~~, mg/L, BLD_HSCRP",
            "29, 1. *白细胞(WBC), ~~, 10^9/L, BLD_WBC",
            "29, 18 白细胞, ~~, 10^9/L, BLD_WBC"})
    void matches(int id, String name, String code, String unit, String expected) {
        assertClean(blood(name, code, unit), expected);
    }

    @Test
    void case3_urineWbc() {
        assertClean(one("尿液", "白细胞", "", "5", "/μL", "", ""), "URN_WBC");
    }

    @Test
    void case10_pctWithoutUnitIsAmbiguous() {
        Item item = blood("", "PCT", "");
        assertThat(item.matchStatus()).isEqualTo(MatchStatus.AMBIGUOUS);
        assertThat(item.code()).isNull();
        assertThat(candidates(item)).containsExactlyInAnyOrder("BLD_PLT_PCT", "BLD_PROCALCITONIN");
    }

    @Test
    void case12_confusableCode() {
        Item item = blood("", "A1b", "g/L");
        assertThat(item.code()).isEqualTo("BLD_ALB");
        assertThat(item.reviewReasons()).containsExactly(CODE_CONFUSABLE);
    }

    @Test
    void case13_convertsResultAndRange() {
        Item item = one("全血", "红细胞压积", "HCT", "0.397", "L/L", "0.35-0.45", "");
        assertClean(item, "BLD_HCT");
        assertThat(item.value()).isEqualTo(new BigDecimal("39.7"));
        assertThat(item.rangeLow()).isEqualTo(new BigDecimal("35"));
        assertThat(item.rangeHigh()).isEqualTo(new BigDecimal("45"));
        assertThat(item.unit()).isEqualTo("%");
        assertThat(item.flag()).isEqualTo(Flag.NORMAL);
        assertThat(item.rawResult()).isEqualTo("0.397");
        assertThat(item.rawUnit()).isEqualTo("L/L");
        assertThat(item.rawRange()).isEqualTo("0.35-0.45");
    }

    @Test
    void case14_acceptedUnitIsNotConverted() {
        Item item = result("血小板分布宽度", "7.2", "%");
        assertThat(item.code()).isEqualTo("BLD_PDW");
        assertThat(item.value()).isEqualTo(new BigDecimal("7.2"));
        assertThat(item.unit()).isEqualTo("%");
        assertThat(item.reviewReasons()).containsExactly(UNIT_DIFFERENT);
    }

    @Test
    void case15_comparatorIsKeptAndNotCompared() {
        for (String quotes : List.of("\"\"", "\u201C\u201D", "\uFF02\uFF02")) {
            Item item = one("血清", "抗链" + quotes.charAt(0) + "O" + quotes.charAt(1) + "抗体[ASO]", "",
                    "<25.00", "IU/mL", "25~116", "");
            assertClean(item, "BLD_ASO");
            assertThat(item.comparator()).isEqualTo("<");
            assertThat(item.value()).isEqualTo(new BigDecimal("25.00"));
            assertThat(item.flag()).isNull();
        }
    }

    @Test
    void case16_oneSidedRange() {
        Item item = one("血清", "高密度脂蛋白胆固醇", "", "1.03", "mmol/L", ">1.15", "↓");
        assertClean(item, "BLD_HDLC");
        assertThat(item.flag()).isEqualTo(Flag.LOW);
        assertThat(item.rangeLow()).isEqualTo(new BigDecimal("1.15"));
        assertThat(item.rangeHigh()).isNull();
    }

    @Test
    void case17_flagMismatch() {
        Item item = one("血清", "肌酐", "", "569", "μmol/L", "41-111", "");
        assertThat(item.flag()).isEqualTo(Flag.HIGH);
        assertThat(item.reviewReasons()).containsExactly(FLAG_MISMATCH);
    }

    @Test
    void case18_multiLineRangeIsMerged() {
        List<Item> items = PARSER.parse(report("血清", null,
                row("低密度脂蛋白胆固醇", "LDL-C", "2.10", "mmol/L", "<2.59", ""),
                row("", "", "", "", "3.37-4.12", ""),
                row(null, null, null, null, "高值:≥4.14", null),
                row("葡萄糖", "GLU", "5.0", "mmol/L", "3.9-6.1", ""))).items();
        assertThat(items).extracting(Item::code).containsExactly("BLD_LDLC", "BLD_GLU");
        assertThat(items.get(0).rangeLow()).isNull();
        assertThat(items.get(0).rangeHigh()).isNull();
        assertThat(items.get(0).rawRange()).isEqualTo("<2.59\n3.37-4.12\n高值:≥4.14");
    }

    @Test
    void case19_nameAndCodeDisagree() {
        Item item = blood("总胆红素", "DBIL", "μmol/L");
        assertThat(item.matchStatus()).isEqualTo(MatchStatus.AMBIGUOUS);
        assertThat(candidates(item)).containsExactlyInAnyOrder("BLD_TBIL", "BLD_DBIL");
    }

    @DisplayName("20, 22, 26, 29 不在字典中的项目保留该行")
    @ParameterizedTest
    @CsvSource({"虚构项目,XYZ,mg/L", "极低密度脂蛋白胆固醇,VLDL-C,mmol/L", "肌钙蛋白,,ng/mL", "25-羟基维生素D,,ng/mL"})
    void unmatchedRowsAreKept(String name, String code, String unit) {
        Item item = blood(name, code, unit);
        assertUnmatched(item);
        assertThat(item.rawName()).isEqualTo(name);
        assertThat(item.value()).isEqualTo(BigDecimal.ONE);
        assertThat(item.unit()).isEqualTo(unit);
    }

    @Test
    void case25_urineItemsNeverFillBloodItems() {
        assertUnmatched(one("尿", "尿肌酐", "", "5", "μmol/L", "", ""));
        assertUnmatched(one("尿", "尿肌酐", "CREA", "5", "μmol/L", "", ""));
        assertUnmatched(one("尿", "葡萄糖", "GLU", "5", "mmol/L", "", ""));
    }

    @Test
    void case30_unknownUnitIsNotConverted() {
        Item item = result("肌酐", "0.8", "mg/dL");
        assertThat(item.code()).isEqualTo("BLD_CREA");
        assertThat(item.value()).isEqualTo(new BigDecimal("0.8"));
        assertThat(item.unit()).isEqualTo("mg/dL");
        assertThat(item.reviewReasons()).containsExactly(UNIT_UNKNOWN);
    }

    @Test
    void case31_unitAttachedToResult() {
        Item item = result("类风湿因子", "184.30IU/mL", "");
        assertClean(item, "BLD_RF");
        assertThat(item.value()).isEqualTo(new BigDecimal("184.30"));
        assertThat(item.unit()).isEqualTo("IU/mL");

        assertThat(result("类风湿因子", "184.30mg/L", "IU/mL").reviewReasons()).containsExactly(UNIT_CONFLICT);
        Item superscript = result("白细胞", "5.6×10⁹/L", "");
        assertClean(superscript, "BLD_WBC");
        assertThat(superscript.value()).isEqualTo(new BigDecimal("5.6"));
    }

    @DisplayName("32 定性结果")
    @ParameterizedTest
    @CsvSource({"阳性(1:320),POSITIVE", "阳性(+),POSITIVE", "阳性,POSITIVE", "+,POSITIVE", "++++,POSITIVE",
            "1+,POSITIVE", "4+,POSITIVE", "阴性,NEGATIVE", "-,NEGATIVE", "阴性(-),NEGATIVE", "±,BORDERLINE",
            "弱阳性,BORDERLINE", "可疑,BORDERLINE", "1:100,", "阳性(-),"})
    void qualitative(String text, Qualitative expected) {
        Item item = result("抗核抗体", text, "");
        assertThat(item.qualitative()).isEqualTo(expected);
        assertThat(item.textValue()).isEqualTo(text);
        assertThat(item.value()).isNull();
    }

    @Test
    void qualitativeNumberIsNotInferred() {
        Item item = result("抗核抗体", "12.5", "");
        assertThat(item.qualitative()).isNull();
        assertThat(item.value()).isEqualTo(new BigDecimal("12.5"));
    }

    @Test
    void case33_arrowAttachedToResult() {
        Item item = one("全血", "白细胞", "", "10.59↑", "10^9/L", "3.5-9.5", "");
        assertClean(item, "BLD_WBC");
        assertThat(item.value()).isEqualTo(new BigDecimal("10.59"));
        assertThat(item.flag()).isEqualTo(Flag.HIGH);
    }

    @Test
    void case34_ageIsReturnedAsIs() {
        assertThat(PARSER.parse(report("血清", null)).report().age()).isEqualTo("8个月");
    }

    @Test
    void case35_matchedOnlyByCode() {
        Item item = blood("虚构中文名", "PLT", "10^9/L");
        assertThat(item.code()).isEqualTo("BLD_PLT");
        assertThat(item.reviewReasons()).containsExactly(NAME_UNKNOWN);
    }

    @DisplayName("不猜数字")
    @ParameterizedTest
    @ValueSource(strings = {"12.O0", "1O.5", "10.5l", "1,23", "1,2345", "0,123", "1234,567", "5.", "7.2109/L", "5..2", "1 2.5"})
    void unparsableNumbers(String text) {
        Item item = result("葡萄糖", text, "mmol/L");
        assertThat(item.value()).isNull();
        assertThat(item.textValue()).isEqualTo(text);
        assertThat(item.reviewReasons()).containsExactly(RESULT_UNPARSED);
    }

    @DisplayName("千分位")
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"1,234|1234", "12,345.6|12345.6", "1,234,567|1234567",
            "1\uFF0C234|1234", "1,234mmol/L|1234"})
    void thousandsSeparators(String text, BigDecimal expected) {
        Item item = one("血清", "葡萄糖", "", text, "mmol/L", "1,000-2,000,000", "");
        assertThat(item.value()).isEqualTo(expected);
        assertThat(item.rawResult()).isEqualTo(text);
        assertThat(item.rangeLow()).isEqualTo(new BigDecimal("1000"));
        assertThat(item.rangeHigh()).isEqualTo(new BigDecimal("2000000"));
        assertThat(item.reviewReasons()).isEmpty();
    }

    @DisplayName("年龄和性别去掉开头的冒号")
    @ParameterizedTest
    @CsvSource({":8个月,:男", "\uFF1A8个月,\uFF1A 男", "8个月,男"})
    void stripsLeadingColon(String age, String gender) {
        RawLabReport raw = new RawLabReport("1", new RawLabReport.Header(null, null, null, gender, age, null, "血清",
                null, null, null), List.of());
        assertThat(PARSER.parse(raw).report().age()).isEqualTo("8个月");
        assertThat(PARSER.parse(raw).report().gender()).isEqualTo("男");
    }

    @DisplayName("比较符")
    @ParameterizedTest
    @CsvSource({"<25,<", ">100,>", "≤5,≤", "≥5,≥", "<=5,≤", "\uFF1C25,<"})
    void comparators(String text, String expected) {
        assertThat(result("葡萄糖", text, "mmol/L").comparator()).isEqualTo(expected);
    }

    @DisplayName("没有结果")
    @ParameterizedTest
    @ValueSource(strings = {"", "-", "--", "未做", "未检"})
    void emptyResults(String text) {
        assertThat(result("葡萄糖", text, "mmol/L").reviewReasons()).containsExactly(RESULT_EMPTY);
    }

    @DisplayName("单位写法差异与误识")
    @ParameterizedTest
    @CsvSource({"白细胞,10⁹/L", "白细胞,×10^9/L", "白细胞,x10^9/l", "白细胞,10 ^9 / L", "白细胞,10*9/L",
            "肌酐,umol/L", "肌酐,µmol/L", "肌酐,μmol/L", "平均红细胞体积,f1", "C反应蛋白,mg/1", "类风湿因子,IU/m1"})
    void unitVariants(String name, String unit) {
        assertThat(result(name, "5", unit).reviewReasons()).isEmpty();
    }

    @Test
    void lostSuperscriptIsNotGuessed() {
        assertThat(result("白细胞", "5", "109/L").reviewReasons()).containsExactly(UNIT_UNKNOWN);
    }

    @Test
    void missingUnit() {
        Item item = result("葡萄糖", "5", "");
        assertThat(item.unit()).isNull();
        assertThat(item.reviewReasons()).containsExactly(UNIT_MISSING);
    }

    @DisplayName("参考区间写法")
    @ParameterizedTest
    @ValueSource(strings = {"3.9-6.1", "3.9--6.1", "3.9~6.1", "3.9\uFF5E6.1", "3.9—6.1", "3.9 - 6.1", "(3.9-6.1)",
            "3.9-6.1mmol/L"})
    void ranges(String range) {
        Item item = one("血清", "葡萄糖", "", "5", "mmol/L", range, "");
        assertThat(item.rangeLow()).isEqualTo(new BigDecimal("3.9"));
        assertThat(item.rangeHigh()).isEqualTo(new BigDecimal("6.1"));
    }

    @DisplayName("印刷标志")
    @ParameterizedTest
    @CsvSource({"↑,9,HIGH,", "H,9,HIGH,", "↓,1,LOW,", "L,1,LOW,", "↑↑↑,9,CRITICAL_HIGH,", "▼,1,CRITICAL_LOW,",
            "↓,9,LOW,FLAG_MISMATCH", "↑,5,HIGH,FLAG_MISMATCH", ",5,NORMAL,"})
    void flags(String flag, String value, Flag expected, String reason) {
        Item item = one("血清", "葡萄糖", "", value, "mmol/L", "3.9-6.1", flag);
        assertThat(item.flag()).isEqualTo(expected);
        assertThat(item.reviewReasons()).hasSize(reason == null ? 0 : 1);
    }

    @Test
    void duplicatesAreAllMarked() {
        LabReportData data = PARSER.parse(report("血清", null,
                row("葡萄糖", "GLU", "5", "mmol/L", "", ""), row("肌酐", "", "60", "μmol/L", "", ""),
                row("血糖", "", "6", "mmol/L", "", "")));
        assertThat(data.items()).extracting(Item::needsReview).containsExactly(true, false, true);
        assertThat(data.items().get(0).reviewReasons()).containsExactly(DUPLICATE_ITEM);
        assertThat(data.summary()).isEqualTo(new LabReportData.Summary(3, 3, 2));
    }

    @Test
    void specimenDetection() {
        RawLabReport.Row wbc = row("白细胞", "WBC", "5", "", "", "");
        // 判断不了:不按标本过滤,且标记
        Item unknown = PARSER.parse(report(null, "检验报告", wbc)).items().get(0);
        assertThat(candidates(unknown)).containsExactlyInAnyOrder("BLD_WBC", "URN_WBC");
        assertThat(unknown.reviewReasons()).contains(SPECIMEN_UNKNOWN);
        // 从报告名称判断
        assertThat(PARSER.parse(report("", "尿常规", wbc)).items().get(0).code()).isEqualTo("URN_WBC");
        assertThat(PARSER.parse(report("", "尿酸测定", wbc)).report().specimen()).isNull();
        // 同时含血和尿
        assertThat(PARSER.parse(report("血、尿", null, wbc)).items().get(0).reviewReasons())
                .contains(SPECIMEN_UNKNOWN);
        // 标本明确但不在字典范围内
        assertUnmatched(PARSER.parse(report("脑脊液", null, wbc)).items().get(0));
        assertThat(PARSER.parse(report("静脉血清", null, wbc)).report().specimen()).isEqualTo("血");
    }

    @Test
    void unknownChineseQualifierIsNotIgnored() {
        assertUnmatched(blood("C反应蛋白(超敏)", "", "mg/L"));
    }

    @Test
    void confidence() {
        RawField noConfidence = new RawField("葡萄糖", null);
        RawLabReport.Row low = new RawLabReport.Row(noConfidence, RawField.MISSING,
                new RawField("5", new BigDecimal("0.5")), TestData.field("mmol/L"), RawField.MISSING,
                RawField.MISSING, RawField.MISSING);
        RawLabReport.Row none = new RawLabReport.Row(noConfidence, RawField.MISSING, new RawField("5", null),
                new RawField("mmol/L", null), RawField.MISSING, RawField.MISSING, RawField.MISSING);
        Item lowItem = PARSER.parse(report("血清", null, low)).items().get(0);
        assertThat(lowItem.confidence()).isEqualTo(new BigDecimal("0.5"));
        assertThat(lowItem.reviewReasons()).containsExactly(LOW_CONFIDENCE);
        Item noneItem = PARSER.parse(report("血清", null, none)).items().get(0);
        assertThat(noneItem.confidence()).isNull();
        assertThat(noneItem.reviewReasons()).containsExactly(LOW_CONFIDENCE);
    }
}
