package com.ocrservice.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(OcrException.class)
    ResponseEntity<ApiResponse<Void>> handle(OcrException e, HttpServletRequest request) {
        return respond(e.code().httpStatus(), e.code(), e.getMessage(), request);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ApiResponse<Void>> handle(MaxUploadSizeExceededException e, HttpServletRequest request) {
        return respond(413, ErrorCode.IMAGE_TOO_LARGE, "图片超过上传大小限制", request);
    }

    @ExceptionHandler(MultipartException.class)
    ResponseEntity<ApiResponse<Void>> handle(MultipartException e, HttpServletRequest request) {
        return respond(400, ErrorCode.INVALID_PARAM, "请使用 multipart/form-data 上传", request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiResponse<Void>> handle(Exception e, HttpServletRequest request) {
        // 缺参数、路径不存在、方法不支持等由 Spring 抛出的 4xx
        if (e instanceof ErrorResponse error && error.getStatusCode().is4xxClientError()) {
            int status = error.getStatusCode().value();
            String message = status == 400 ? "缺少必填参数或参数错误" : "请求的路径、方法或内容类型不支持";
            return respond(status, ErrorCode.INVALID_PARAM, message, request);
        }
        // 只记录异常类型和位置:异常 message 里可能带有识别内容或 URL
        String stack = Arrays.stream(e.getStackTrace()).limit(20)
                .map(StackTraceElement::toString).collect(Collectors.joining("\n\tat "));
        log.error("requestId={} 未预期的异常 {}\n\tat {}",
                request.getAttribute(ApiAuthFilter.REQUEST_ID), e.getClass().getName(), stack);
        return respond(500, ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.defaultMessage(), request);
    }

    private ResponseEntity<ApiResponse<Void>> respond(
            int status, ErrorCode code, String message, HttpServletRequest request) {
        String requestId = (String) request.getAttribute(ApiAuthFilter.REQUEST_ID);
        log.warn("requestId={} appId={} code={}", requestId, request.getAttribute(ApiAuthFilter.APP_ID), code);
        return ResponseEntity.status(status).body(ApiResponse.error(code, message, requestId));
    }
}
