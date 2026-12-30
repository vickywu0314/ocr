package com.ocrservice.image;

/**
 * 厂商对图片的限制。
 *
 * @param maxEncodedLength base64 再 urlencode 之后的最大长度
 */
public record ImageLimits(long maxEncodedLength, int minEdge, int maxEdge) {
}
