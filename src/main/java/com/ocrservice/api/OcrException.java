package com.ocrservice.api;

/** 业务异常。message 会返回给调用方,不得包含密钥、token 或识别内容。 */
public class OcrException extends RuntimeException {
    private final ErrorCode code;

    public OcrException(ErrorCode code) {
        this(code, code.defaultMessage());
    }

    public OcrException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}
