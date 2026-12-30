package com.ocrservice.image;

/** 从 JPEG 的 APP1 段读取 EXIF 方向(1-8);没有或格式异常时返回 1。 */
final class ExifOrientation {
    private ExifOrientation() {
    }

    static int read(byte[] b) {
        int pos = 2;
        while (pos + 4 <= b.length && (b[pos] & 0xFF) == 0xFF) {
            int marker = b[pos + 1] & 0xFF;
            if (marker == 0xFF) { // 填充字节
                pos++;
                continue;
            }
            if (marker == 0xDA || marker == 0xD9) {
                return 1;
            }
            int length = (b[pos + 2] & 0xFF) << 8 | (b[pos + 3] & 0xFF);
            int end = pos + 2 + length;
            if (length < 2 || end > b.length) {
                return 1;
            }
            int data = pos + 4;
            if (marker == 0xE1 && data + 14 <= end
                    && b[data] == 'E' && b[data + 1] == 'x' && b[data + 2] == 'i' && b[data + 3] == 'f') {
                return readTiff(b, data + 6, end);
            }
            pos = end;
        }
        return 1;
    }

    private static int readTiff(byte[] b, int tiff, int end) {
        boolean little = b[tiff] == 'I';
        long ifd = tiff + uint(b, tiff + 4, 4, little);
        if (ifd + 2 > end) {
            return 1;
        }
        int count = (int) uint(b, (int) ifd, 2, little);
        for (int i = 0; i < count; i++) {
            long entry = ifd + 2 + 12L * i;
            if (entry + 12 > end) {
                return 1;
            }
            if (uint(b, (int) entry, 2, little) == 0x0112) {
                int value = (int) uint(b, (int) entry + 8, 2, little);
                return value >= 1 && value <= 8 ? value : 1;
            }
        }
        return 1;
    }

    private static long uint(byte[] b, int offset, int size, boolean little) {
        long value = 0;
        for (int i = 0; i < size; i++) {
            value = value << 8 | (b[offset + (little ? size - 1 - i : i)] & 0xFF);
        }
        return value;
    }
}
