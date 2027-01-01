package com.ocrservice.lab;

import com.ocrservice.api.ErrorCode;
import com.ocrservice.api.OcrException;
import com.ocrservice.document.DocumentHandler;
import com.ocrservice.image.ImageProcessor;
import com.ocrservice.lab.parse.LabReportData;
import com.ocrservice.lab.parse.LabReportParser;
import com.ocrservice.provider.OcrProvider;
import com.ocrservice.provider.RawLabReport;
import org.springframework.stereotype.Component;

/** 检验报告单。 */
@Component
public class LabReportHandler implements DocumentHandler {
    private final ImageProcessor imageProcessor;
    private final OcrProvider provider;
    private final LabReportParser parser;

    public LabReportHandler(ImageProcessor imageProcessor, OcrProvider provider, LabReportParser parser) {
        this.imageProcessor = imageProcessor;
        this.provider = provider;
        this.parser = parser;
    }

    @Override
    public String type() {
        return LabReportParser.TYPE;
    }

    @Override
    public Outcome handle(byte[] source) {
        byte[] image = imageProcessor.prepare(source, provider.imageLimits());
        RawLabReport raw = provider.recognizeLabReport(image);
        LabReportData data = parser.parse(raw);
        if (data.items().isEmpty()) {
            throw new OcrException(ErrorCode.NO_CONTENT_RECOGNIZED);
        }
        return new Outcome(data, data.items().size(), raw.logId());
    }
}
