package com.ocrservice.provider;

import com.ocrservice.image.ImageLimits;

/** 识别厂商。厂商的字段名、错误码不得出现在实现之外。 */
public interface OcrProvider {

    ImageLimits imageLimits();

    RawLabReport recognizeLabReport(byte[] image);
}
