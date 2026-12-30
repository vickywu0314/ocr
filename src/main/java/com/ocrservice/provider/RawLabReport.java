package com.ocrservice.provider;

import java.util.List;

/** 与厂商无关的检验报告识别结果,内容均为原文。 */
public record RawLabReport(String logId, Header header, List<Row> rows) {

    public record Header(String hospital, String reportName, String patientName, String gender, String age,
                         String department, String specimen, String diagnosis, String time, String checkItems) {
    }

    public record Row(RawField name, RawField code, RawField result, RawField unit, RawField range,
                      RawField flag, RawField method) {
    }
}
