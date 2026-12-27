package com.mycompany.teamalarm.util;

import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

/**
 * Chuẩn hóa ảnh đại diện phía server:
 * - Giới hạn tối đa 5 MB.
 * - Kiểm tra magic bytes hợp lệ (JPEG/PNG/GIF/BMP), từ chối SVG/HTML/PDF/file giả mạo.
 * - Đọc kích thước trước khi decode để chặn decompression bomb.
 * - Center-crop hình vuông & resize 256x256, xuất JPEG (q=0.88) hoặc PNG (nếu có kênh alpha).
 */
public final class AvatarImageProcessor {

    public static final int MAX_UPLOAD_BYTES = 5 * 1024 * 1024;
    public static final int TARGET_SIZE = 256;
    private static final int MAX_DIMENSION = 8192;
    private static final long MAX_PIXELS = 25_000_000L;
    private static final float JPEG_QUALITY = 0.88f;

    public record ProcessedAvatar(String contentType, byte[] data, String etag) {
    }

    private AvatarImageProcessor() {
    }

    public static ProcessedAvatar process(byte[] rawBytes) {
        if (rawBytes == null || rawBytes.length == 0) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tệp ảnh đại diện không được rỗng");
        }
        if (rawBytes.length > MAX_UPLOAD_BYTES) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Ảnh đại diện vượt quá giới hạn tối đa 5 MB");
        }
        if (!hasSupportedMagicBytes(rawBytes)) {
            throw new ServiceException(
                    ErrorCode.VALIDATION_ERROR,
                    "Định dạng ảnh không được hỗ trợ. Vui lòng tải lên ảnh PNG, JPG, GIF hoặc BMP hợp lệ.");
        }

        BufferedImage decoded = readSafely(rawBytes);
        boolean hasAlpha = decoded.getColorModel().hasAlpha();

        int w = decoded.getWidth();
        int h = decoded.getHeight();
        int side = Math.min(w, h);
        int cropX = (w - side) / 2;
        int cropY = (h - side) / 2;

        int targetType = hasAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage output = new BufferedImage(TARGET_SIZE, TARGET_SIZE, targetType);
        Graphics2D g2d = output.createGraphics();
        try {
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2d.drawImage(decoded, 0, 0, TARGET_SIZE, TARGET_SIZE, cropX, cropY, cropX + side, cropY + side, null);
        } finally {
            g2d.dispose();
        }

        byte[] encoded;
        String contentType;
        try {
            if (hasAlpha) {
                encoded = encodePng(output);
                contentType = "image/png";
            } else {
                encoded = encodeJpeg(output, JPEG_QUALITY);
                contentType = "image/jpeg";
            }
        } catch (IOException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Không thể nén ảnh đại diện", e);
        }

        String etag = sha256Hex(encoded);
        return new ProcessedAvatar(contentType, encoded, etag);
    }

    private static BufferedImage readSafely(byte[] rawBytes) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(rawBytes))) {
            if (iis == null) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không thể đọc nội dung ảnh đại diện");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new ServiceException(
                        ErrorCode.VALIDATION_ERROR,
                        "Tệp tải lên không phải ảnh hợp lệ hoặc định dạng chưa được hỗ trợ.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Kích thước ảnh không hợp lệ");
                }
                if (width > MAX_DIMENSION || height > MAX_DIMENSION || (long) width * height > MAX_PIXELS) {
                    throw new ServiceException(
                            ErrorCode.VALIDATION_ERROR,
                            "Độ phân giải ảnh quá lớn (tối đa 8192x8192 px / 25 MP)");
                }
                BufferedImage img = reader.read(0);
                if (img == null) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không thể giải mã tệp ảnh đại diện");
                }
                return img;
            } finally {
                reader.dispose();
            }
        } catch (ServiceException ex) {
            throw ex;
        } catch (IOException | RuntimeException e) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tệp ảnh bị lỗi hoặc không thể giải mã", e);
        }
    }

    private static byte[] encodePng(BufferedImage img) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(16_384);
        if (!ImageIO.write(img, "png", baos)) {
            throw new IOException("JDK không có PNG ImageWriter");
        }
        return baos.toByteArray();
    }

    private static byte[] encodeJpeg(BufferedImage img, float quality) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new IOException("JDK không có JPEG ImageWriter");
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream baos = new ByteArrayOutputStream(16_384);
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(baos)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(quality);
            }
            writer.write(null, new IIOImage(img, null, null), param);
        } finally {
            writer.dispose();
        }
        return baos.toByteArray();
    }

    static boolean hasSupportedMagicBytes(byte[] bytes) {
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF) {
            return true; // JPEG
        }
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 0x50
                && bytes[2] == 0x4E
                && bytes[3] == 0x47
                && bytes[4] == 0x0D
                && bytes[5] == 0x0A
                && bytes[6] == 0x1A
                && bytes[7] == 0x0A) {
            return true; // PNG
        }
        if (bytes.length >= 6
                && bytes[0] == 'G'
                && bytes[1] == 'I'
                && bytes[2] == 'F'
                && bytes[3] == '8'
                && (bytes[4] == '7' || bytes[4] == '9')
                && bytes[5] == 'a') {
            return true; // GIF
        }
        if (bytes.length >= 2 && bytes[0] == 'B' && bytes[1] == 'M') {
            return true; // BMP
        }
        return false;
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK không hỗ trợ SHA-256", e);
        }
    }
}
