package com.mycompany.teamalarm.security;

import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Bộ ký và xác thực token không trạng thái bằng HMAC-SHA256 (sử dụng thuần JDK).
 * Nhúng thêm vân tay rút gọn của password_hash để tự động vô hiệu mọi token cũ khi đổi mật khẩu.
 */
public final class TokenManager {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder B64_ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64_DEC = Base64.getUrlDecoder();

    private final byte[] secretKeyBytes;
    private final long ttlSeconds;

    public TokenManager(String secret, long ttlHours) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("Secret ký token không được để trống");
        }
        if (ttlHours <= 0) {
            throw new IllegalArgumentException("Thời hạn token (ttlHours) phải lớn hơn 0");
        }
        this.secretKeyBytes = secret.getBytes(StandardCharsets.UTF_8);
        this.ttlSeconds = ttlHours * 3600L;
    }

    public record GeneratedToken(String token, long expiresAtEpochSec) {
    }

    public record TokenPayload(long userId, long expiresAtEpochSec, String pwdFingerprint) {
    }

    public GeneratedToken generateToken(User user) {
        long expiresAt = Instant.now().getEpochSecond() + ttlSeconds;
        String pwdFp = passwordFingerprint(user.getPasswordHash());
        String rawPayload = user.getId() + ":" + expiresAt + ":" + pwdFp;

        String payloadB64 = B64_ENC.encodeToString(rawPayload.getBytes(StandardCharsets.UTF_8));
        byte[] sig = hmacSha256(payloadB64.getBytes(StandardCharsets.US_ASCII));
        String sigB64 = B64_ENC.encodeToString(sig);

        return new GeneratedToken(payloadB64 + "." + sigB64, expiresAt);
    }

    public TokenPayload verifyAndParse(String token) {
        if (token == null || token.isBlank()) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Thiếu token xác thực");
        }
        String[] parts = token.trim().split("\\.");
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Định dạng token không hợp lệ");
        }

        byte[] expectedSig = hmacSha256(parts[0].getBytes(StandardCharsets.US_ASCII));
        byte[] providedSig;
        try {
            providedSig = B64_DEC.decode(parts[1]);
        } catch (IllegalArgumentException e) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Chữ ký token không hợp lệ");
        }

        if (!MessageDigest.isEqual(expectedSig, providedSig)) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Chữ ký token không hợp lệ");
        }

        String rawPayload;
        try {
            rawPayload = new String(B64_DEC.decode(parts[0]), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Nội dung token không hợp lệ");
        }

        String[] fields = rawPayload.split(":", 3);
        if (fields.length != 3) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Nội dung token không hợp lệ");
        }

        long userId;
        long expiresAt;
        try {
            userId = Long.parseLong(fields[0]);
            expiresAt = Long.parseLong(fields[1]);
        } catch (NumberFormatException e) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Nội dung token không hợp lệ");
        }

        if (Instant.now().getEpochSecond() > expiresAt) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Token đã hết hạn, vui lòng đăng nhập lại");
        }

        return new TokenPayload(userId, expiresAt, fields[2]);
    }

    /**
     * Tính vân tay 16 ký tự hex đầu của SHA-256(passwordHash).
     */
    public static String passwordFingerprint(String passwordHash) {
        if (passwordHash == null) {
            return "";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(passwordHash.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK không hỗ trợ SHA-256", e);
        }
    }

    private byte[] hmacSha256(byte[] data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secretKeyBytes, HMAC_ALGORITHM));
            return mac.doFinal(data);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("Không thể tính chữ ký HMAC-SHA256", e);
        }
    }
}
