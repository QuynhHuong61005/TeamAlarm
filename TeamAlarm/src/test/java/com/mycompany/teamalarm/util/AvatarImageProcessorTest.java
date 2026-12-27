package com.mycompany.teamalarm.util;

import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AvatarImageProcessorTest {

    private static byte[] createImageBytes(int width, int height, String format, boolean alpha) throws IOException {
        int type = alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage img = new BufferedImage(width, height, type);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(alpha ? new Color(37, 99, 235, 180) : new Color(37, 99, 235));
            g.fillRect(0, 0, width, height);
            g.setColor(Color.WHITE);
            g.fillOval(width / 4, height / 4, width / 2, height / 2);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, format, out));
        return out.toByteArray();
    }

    @Test
    void processesRectangularJpegTo256SquareWithStableEtag() throws Exception {
        byte[] raw = createImageBytes(640, 360, "jpeg", false);
        AvatarImageProcessor.ProcessedAvatar r1 = AvatarImageProcessor.process(raw);
        AvatarImageProcessor.ProcessedAvatar r2 = AvatarImageProcessor.process(raw);

        assertEquals("image/jpeg", r1.contentType());
        assertEquals(64, r1.etag().length());
        assertEquals(r1.etag(), r2.etag());
        assertTrue(r1.data().length > 0 && r1.data().length < raw.length + 50_000);

        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(r1.data()));
        assertNotNull(decoded);
        assertEquals(256, decoded.getWidth());
        assertEquals(256, decoded.getHeight());
    }

    @Test
    void processesTransparentPngTo256PngPreservingAlpha() throws Exception {
        byte[] raw = createImageBytes(500, 400, "png", true);
        AvatarImageProcessor.ProcessedAvatar res = AvatarImageProcessor.process(raw);

        assertEquals("image/png", res.contentType());
        assertEquals(64, res.etag().length());

        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(res.data()));
        assertNotNull(decoded);
        assertEquals(256, decoded.getWidth());
        assertEquals(256, decoded.getHeight());
        assertTrue(decoded.getColorModel().hasAlpha());
    }

    @Test
    void rejectsEmptyOversizedAndFakeSvgOrTextPayloads() {
        ServiceException emptyEx = assertThrows(ServiceException.class,
                () -> AvatarImageProcessor.process(new byte[0]));
        assertEquals(ErrorCode.VALIDATION_ERROR, emptyEx.getCode());

        byte[] oversized = new byte[AvatarImageProcessor.MAX_UPLOAD_BYTES + 1];
        oversized[0] = (byte) 0xFF;
        oversized[1] = (byte) 0xD8;
        oversized[2] = (byte) 0xFF;
        ServiceException bigEx = assertThrows(ServiceException.class,
                () -> AvatarImageProcessor.process(oversized));
        assertEquals(ErrorCode.VALIDATION_ERROR, bigEx.getCode());

        byte[] fakeSvg = "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>"
                .getBytes(StandardCharsets.UTF_8);
        ServiceException svgEx = assertThrows(ServiceException.class,
                () -> AvatarImageProcessor.process(fakeSvg));
        assertEquals(ErrorCode.VALIDATION_ERROR, svgEx.getCode());

        byte[] fakeHtml = "<!doctype html><html><body>hi</body></html>".getBytes(StandardCharsets.UTF_8);
        ServiceException htmlEx = assertThrows(ServiceException.class,
                () -> AvatarImageProcessor.process(fakeHtml));
        assertEquals(ErrorCode.VALIDATION_ERROR, htmlEx.getCode());
    }
}
