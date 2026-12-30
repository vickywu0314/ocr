package com.ocrservice.provider.baidu;

import com.fasterxml.jackson.databind.JsonNode;
import com.ocrservice.provider.RawField;
import com.ocrservice.provider.RawLabReport;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 把百度的 word_name 结构转成与厂商无关的结构。按 word_name 取值,不依赖顺序。 */
public final class BaiduResponseMapper {
    private BaiduResponseMapper() {
    }

    public static RawLabReport toLabReport(JsonNode body) {
        JsonNode result = body.path("words_result");
        Map<String, RawField> common = fields(result.path("CommonData"));
        RawLabReport.Header header = new RawLabReport.Header(
                text(common, "医院"), text(common, "报告单名称"), text(common, "姓名"), text(common, "性别"),
                text(common, "年龄"), text(common, "科室"), text(common, "标本种类"), text(common, "临床诊断"),
                text(common, "时间"), text(common, "检查项目"));

        List<RawLabReport.Row> rows = new ArrayList<>();
        for (JsonNode item : result.path("Item")) {
            Map<String, RawField> row = fields(item);
            rows.add(new RawLabReport.Row(
                    field(row, "项目名称"), field(row, "项目代号"), field(row, "结果"), field(row, "单位"),
                    field(row, "参考区间"), field(row, "结果提示"), field(row, "测试方法")));
        }
        return new RawLabReport(body.path("log_id").asText(null), header, rows);
    }

    private static Map<String, RawField> fields(JsonNode words) {
        Map<String, RawField> fields = new HashMap<>();
        for (JsonNode word : words) {
            RawField field = new RawField(word.path("word").asText(null), confidence(word.path("probability")));
            // 同名字段出现多次时取第一个有内容的
            fields.merge(word.path("word_name").asText(), field, (a, b) -> a.isBlank() ? b : a);
        }
        return fields;
    }

    private static BigDecimal confidence(JsonNode probability) {
        String min = probability.path("min").asText("");
        try {
            return min.isBlank() ? null : new BigDecimal(min.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static RawField field(Map<String, RawField> fields, String name) {
        return fields.getOrDefault(name, RawField.MISSING);
    }

    private static String text(Map<String, RawField> fields, String name) {
        RawField field = field(fields, name);
        return field.isBlank() ? null : field.text();
    }
}
