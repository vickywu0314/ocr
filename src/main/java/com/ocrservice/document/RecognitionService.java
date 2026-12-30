package com.ocrservice.document;

import com.ocrservice.api.ErrorCode;
import com.ocrservice.api.OcrException;
import com.ocrservice.config.OcrProperties;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class RecognitionService {
    private static final Logger log = LoggerFactory.getLogger(RecognitionService.class);

    private final Map<String, DocumentHandler> handlers;
    /** 同时覆盖图片解码和厂商调用:既不超过厂商 QPS,也避免多张大图同时解码占满内存。 */
    private final Semaphore permits;

    public RecognitionService(List<DocumentHandler> handlers, OcrProperties properties) {
        this.handlers = handlers.stream().collect(Collectors.toMap(DocumentHandler::type, Function.identity()));
        if (properties.baidu().maxConcurrent() < 1) {
            throw new IllegalStateException("ocr.baidu.max-concurrent 必须大于 0");
        }
        this.permits = new Semaphore(properties.baidu().maxConcurrent());
    }

    public Object recognize(String type, byte[] upload, String requestId, String appId) {
        DocumentHandler handler = handlers.get(type);
        if (handler == null) {
            throw new OcrException(ErrorCode.INVALID_PARAM, "不支持的 type");
        }
        if (!permits.tryAcquire()) {
            throw new OcrException(ErrorCode.OCR_BUSY);
        }
        long start = System.nanoTime();
        try {
            DocumentHandler.Outcome outcome = handler.handle(upload);
            log.info("requestId={} appId={} type={} costMs={} rows={} providerLogId={} code=OK", requestId, appId,
                    type, (System.nanoTime() - start) / 1_000_000, outcome.rows(), outcome.providerLogId());
            return outcome.data();
        } finally {
            permits.release();
        }
    }
}
