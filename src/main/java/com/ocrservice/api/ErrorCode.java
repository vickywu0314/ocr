package com.ocrservice.api;

public enum ErrorCode {
    OK(200, ""),
    UNAUTHORIZED(401, "调用方身份错误"),
    INVALID_PARAM(400, "请求参数错误"),
    IMAGE_DOWNLOAD_FAILED(400, "图片下载失败,请检查 url 是否有效"),
    INVALID_IMAGE(400, "图片格式不支持、已损坏或尺寸太小"),
    IMAGE_TOO_LARGE(413, "图片过大"),
    NO_CONTENT_RECOGNIZED(422, "没有识别出任何检验项目"),
    OCR_BUSY(503, "识别服务繁忙,请稍后重试"),
    OCR_QUOTA_EXCEEDED(503, "识别额度已用尽"),
    OCR_PROVIDER_ERROR(502, "识别服务异常"),
    INTERNAL_ERROR(500, "服务内部错误");

    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(int httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
