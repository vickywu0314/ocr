package com.ocrservice.image;

import com.ocrservice.api.ErrorCode;
import com.ocrservice.api.OcrException;
import com.ocrservice.config.OcrProperties;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.springframework.stereotype.Component;

/** 校验图片,并在需要时摆正、缩小、压缩到厂商限制以内。全程在内存中处理,不落盘。 */
@Component
public class ImageProcessor {
    private static final float[] QUALITIES = {0.95f, 0.9f, 0.85f, 0.8f, 0.7f};
    private static final double SHRINK_STEP = 0.85;
    /** 长边缩到这个尺寸以下文字已难以辨认,不再继续缩小。 */
    private static final int MIN_USEFUL_EDGE = 1000;

    private final long maxPixels;

    public ImageProcessor(OcrProperties properties) {
        this.maxPixels = properties.maxPixels();
    }

    public byte[] prepare(byte[] source, ImageLimits limits) {
        String format = detectFormat(source);
        BufferedImage image = decode(source, format, limits);
        int orientation = format.equals("jpeg") ? ExifOrientation.read(source) : 1;

        // 已经符合要求的原图直接发送,避免重新编码损失清晰度
        if (orientation == 1 && longEdge(image) <= limits.maxEdge()
                && encodedLength(source) <= limits.maxEncodedLength()) {
            return source;
        }

        double scale = Math.min(1.0, (double) limits.maxEdge() / longEdge(image));
        BufferedImage current = orient(resize(image, scale), orientation);
        while (true) {
            if (Math.min(current.getWidth(), current.getHeight()) < limits.minEdge()) {
                throw new OcrException(ErrorCode.INVALID_IMAGE, "图片长宽比过大,缩小后短边太小");
            }
            for (float quality : QUALITIES) {
                byte[] jpeg = toJpeg(current, quality);
                if (encodedLength(jpeg) <= limits.maxEncodedLength()) {
                    return jpeg;
                }
            }
            if (longEdge(current) * SHRINK_STEP < MIN_USEFUL_EDGE) {
                throw new OcrException(ErrorCode.IMAGE_TOO_LARGE, "图片压缩后仍超过限制");
            }
            current = resize(current, SHRINK_STEP);
        }
    }

    /** base64 再 urlencode 之后的长度:{@code + / =} 各变成 3 个字符。 */
    static long encodedLength(byte[] data) {
        byte[] base64 = Base64.getEncoder().encode(data);
        long length = base64.length;
        for (byte c : base64) {
            if (c == '+' || c == '/' || c == '=') {
                length += 2;
            }
        }
        return length;
    }

    private static String detectFormat(byte[] b) {
        if (startsWith(b, 0xFF, 0xD8, 0xFF)) {
            return "jpeg";
        }
        if (startsWith(b, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)) {
            return "png";
        }
        if (startsWith(b, 'B', 'M')) {
            return "bmp";
        }
        throw new OcrException(ErrorCode.INVALID_IMAGE, "只支持 jpg、png、bmp 图片");
    }

    private static boolean startsWith(byte[] b, int... magic) {
        if (b.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if ((b[i] & 0xFF) != magic[i]) {
                return false;
            }
        }
        return true;
    }

    private BufferedImage decode(byte[] source, String format, ImageLimits limits) {
        ImageReader reader = ImageIO.getImageReadersByFormatName(format).next();
        try (MemoryCacheImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(source))) {
            reader.setInput(in, false, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (Math.min(width, height) < limits.minEdge()) {
                throw new OcrException(ErrorCode.INVALID_IMAGE, "图片尺寸太小");
            }
            if ((long) width * height > maxPixels) {
                throw new OcrException(ErrorCode.IMAGE_TOO_LARGE, "图片像素过大");
            }
            // JPEG 数据不完整时解码器只告警并用灰色填充,这里按损坏处理
            AtomicBoolean truncated = new AtomicBoolean();
            reader.addIIOReadWarningListener((r, warning) -> {
                if (warning != null && warning.toLowerCase(Locale.ROOT).contains("premature end")) {
                    truncated.set(true);
                }
            });
            BufferedImage image = reader.read(0);
            if (truncated.get()) {
                throw new OcrException(ErrorCode.INVALID_IMAGE, "图片文件不完整");
            }
            return image;
        } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException | NegativeArraySizeException e) {
            throw new OcrException(ErrorCode.INVALID_IMAGE, "图片文件已损坏");
        } finally {
            reader.dispose();
        }
    }

    private static int longEdge(BufferedImage image) {
        return Math.max(image.getWidth(), image.getHeight());
    }

    /** 缩小并转成白底 RGB。每步最多缩小一半,避免一次缩太多导致细笔画丢失。 */
    private static BufferedImage resize(BufferedImage image, double scale) {
        int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
        BufferedImage current = image;
        while (current.getWidth() / 2 > width && current.getHeight() / 2 > height) {
            current = draw(current, current.getWidth() / 2, current.getHeight() / 2);
        }
        return draw(current, width, height);
    }

    private static BufferedImage draw(BufferedImage image, int width, int height) {
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = target.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(image, 0, 0, width, height, Color.WHITE, null);
        g.dispose();
        return target;
    }

    private static BufferedImage orient(BufferedImage image, int orientation) {
        if (orientation == 1) {
            return image;
        }
        int w = image.getWidth();
        int h = image.getHeight();
        AffineTransform t = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            default -> new AffineTransform(0, -1, 1, 0, 0, w);
        };
        boolean swap = orientation >= 5;
        BufferedImage target = new BufferedImage(swap ? h : w, swap ? w : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = target.createGraphics();
        g.drawImage(image, t, null);
        g.dispose();
        return target;
    }

    private static byte[] toJpeg(BufferedImage image, float quality) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.setOutput(stream);
            writer.write(null, new IIOImage(image, null, null), param);
        } catch (IOException e) {
            throw new IllegalStateException("JPEG 编码失败", e);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
