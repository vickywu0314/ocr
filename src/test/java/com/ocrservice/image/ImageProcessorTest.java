package com.ocrservice.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.ocrservice.TestData;
import com.ocrservice.api.ErrorCode;
import com.ocrservice.api.OcrException;
import com.ocrservice.provider.baidu.BaiduOcrProvider;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ImageProcessorTest {
    private static final ImageLimits LIMITS = BaiduOcrProvider.LIMITS;
    private final ImageProcessor processor = new ImageProcessor(TestData.properties("http://unused"));

    private static byte[] encode(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(image, format, out)).isTrue();
        return out.toByteArray();
    }

    private static BufferedImage blank(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.dispose();
        return image;
    }

    private static BufferedImage noise(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, width, height, new Random(1).ints((long) width * height).toArray(), 0, width);
        return image;
    }

    private static BufferedImage decode(byte[] data) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(data));
    }

    private ErrorCode failure(byte[] data) {
        return catchThrowableOfType(OcrException.class, () -> processor.prepare(data, LIMITS)).code();
    }

    /** 在 SOI 之后插入只含方向的 EXIF 段(大端)。 */
    private static byte[] withOrientation(byte[] jpeg, int orientation) {
        byte[] app1 = {(byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8,
                0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0};
        byte[] out = Arrays.copyOf(jpeg, jpeg.length + app1.length);
        System.arraycopy(app1, 0, out, 2, app1.length);
        System.arraycopy(jpeg, 2, out, 2 + app1.length, jpeg.length - 2);
        return out;
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpg", "png", "bmp"})
    void sendsSmallImagesUnchanged(String format) throws IOException {
        byte[] data = encode(blank(200, 100), format);
        assertThat(processor.prepare(data, LIMITS)).isSameAs(data);
    }

    /** 左上角标红,摆正后应出现在按 EXIF 定义的位置。 */
    @ParameterizedTest
    @CsvSource({"1,200,100,10,10", "2,200,100,190,10", "3,200,100,190,90", "4,200,100,10,90",
            "5,100,200,10,10", "6,100,200,90,10", "7,100,200,90,190", "8,100,200,10,190"})
    void appliesExifOrientation(int orientation, int width, int height, int redX, int redY) throws IOException {
        BufferedImage image = blank(200, 100);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 24, 24);
        g.dispose();
        BufferedImage out = decode(processor.prepare(withOrientation(encode(image, "jpg"), orientation), LIMITS));
        assertThat(out.getWidth()).isEqualTo(width);
        assertThat(out.getHeight()).isEqualTo(height);
        Color red = new Color(out.getRGB(redX, redY));
        assertThat(red.getRed()).isGreaterThan(200);
        assertThat(red.getGreen()).isLessThan(80);
    }

    @Test
    void scalesDownLongEdge() throws IOException {
        BufferedImage out = decode(processor.prepare(encode(blank(6000, 3000), "png"), LIMITS));
        assertThat(out.getWidth()).isEqualTo(4096);
        assertThat(out.getHeight()).isEqualTo(2048);
    }

    @Test
    void compressesUntilEncodedLengthFits() throws IOException {
        byte[] source = encode(noise(3000, 2000), "png");
        byte[] out = processor.prepare(source, LIMITS);
        String encoded = URLEncoder.encode(Base64.getEncoder().encodeToString(out), StandardCharsets.US_ASCII);
        assertThat(encoded.length()).isLessThan(4 * 1024 * 1024);
        assertThat(ImageProcessor.encodedLength(out)).isEqualTo(encoded.length());
        // 尽量保持清晰:不应压缩过度
        assertThat(encoded.length()).isGreaterThan(2_000_000);
    }

    @Test
    void rejectsDisguisedCorruptAndTinyImages() throws IOException {
        assertThat(failure("GIF89a not an allowed image".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(ErrorCode.INVALID_IMAGE);
        assertThat(failure(new byte[0])).isEqualTo(ErrorCode.INVALID_IMAGE);
        assertThat(failure(encode(blank(200, 14), "png"))).isEqualTo(ErrorCode.INVALID_IMAGE);
        assertThat(failure(encode(blank(8200, 20), "png"))).isEqualTo(ErrorCode.INVALID_IMAGE);
        for (String format : new String[] {"jpg", "png", "bmp"}) {
            byte[] data = encode(noise(300, 300), format);
            assertThat(failure(Arrays.copyOf(data, data.length / 2))).as(format).isEqualTo(ErrorCode.INVALID_IMAGE);
        }
    }

    @Test
    void rejectsPixelBombBeforeDecoding() throws IOException {
        byte[] png = encode(blank(20, 20), "png");
        // 把 IHDR 中的宽高改成 30000 x 30000 并修正 CRC
        java.nio.ByteBuffer.wrap(png).putInt(16, 30000).putInt(20, 30000);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(png, 12, 17);
        java.nio.ByteBuffer.wrap(png).putInt(29, (int) crc.getValue());
        assertThat(failure(png)).isEqualTo(ErrorCode.IMAGE_TOO_LARGE);
    }
}
