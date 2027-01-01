package com.ocrservice.document;

import com.ocrservice.api.ErrorCode;
import com.ocrservice.api.OcrException;
import com.ocrservice.config.OcrProperties;
import com.ocrservice.image.ImageDownloader;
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
    private final ImageDownloader downloader;

    public RecognitionService(List<DocumentHandler> handlers, ImageDownloader downloader,
                              OcrProperties properties) {
        this.downloader = downloader;
        this.handlers = handlers.stream().collect(Collectors.toMap(DocumentHandler::type, Function.identity()));
        if (properties.baidu().maxConcurrent() < 1) {
            throw new IllegalStateException("ocr.baidu.max-concurrent 必须大于 0");
        }
        this.permits = new Semaphore(properties.baidu().maxConcurrent());
    }

    public Object recognize(String type, String url, String requestId, String appId) {
        DocumentHandler handler = type == null ? null : handlers.get(type);
        if (handler == null) {
            throw new OcrException(ErrorCode.INVALID_PARAM, "缺少 type 或不支持");
        }
        long start = System.nanoTime();
        // 先下载再占用识别名额,对方图片服务器慢时不影响其它请求
        byte[] image = downloader.download(url);
        if (!permits.tryAcquire()) {
            throw new OcrException(ErrorCode.OCR_BUSY);
        }
        try {
            DocumentHandler.Outcome outcome = handler.handle(image);
            log.info("requestId={} appId={} type={} costMs={} rows={} providerLogId={} code=OK", requestId, appId,
                    type, (System.nanoTime() - start) / 1_000_000, outcome.rows(), outcome.providerLogId());
            return outcome.data();
        } finally {
            permits.release();
        }
    }
}
