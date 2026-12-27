package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.PasswordResetOtpDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.mail.EmailSender;
import com.mycompany.teamalarm.model.PasswordResetOtp;
import com.mycompany.teamalarm.model.SystemRole;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserStatus;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import com.mycompany.teamalarm.security.TokenManager;
import com.mycompany.teamalarm.util.PasswordUtil;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Nghiệp vụ xác thực tài khoản, phát hành & xác thực token HMAC-SHA256,
 * đổi/quên/đặt lại mật khẩu qua OTP 6 số, cập nhật hồ sơ và quản trị trạng thái tài khoản.
 */
public class AuthService {

    private static final Logger LOG = LoggerFactory.getLogger(AuthService.class);
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]{3,50}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Pattern OTP_PATTERN = Pattern.compile("^\\d{6}$");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int DEFAULT_OTP_TTL_MINUTES = 10;
    private static final int DEFAULT_OTP_MAX_ATTEMPTS = 5;
    private static final int DEFAULT_OTP_COOLDOWN_SECONDS = 60;
    public static final String FORGOT_PASSWORD_GENERIC_MESSAGE =
            "Nếu tài khoản tồn tại và đang hoạt động, mã OTP 6 chữ số đã được gửi tới email đăng ký.";

    private final DatabaseManager db;
    private final UserDao userDao;
    private final TokenManager tokenManager;
    private final PermissionGuard permissionGuard;
    private final PasswordResetOtpDao passwordResetOtpDao;
    private final EmailSender emailSender;
    private final byte[] otpSecretBytes;
    private final boolean productionMode;
    private final int otpTtlMinutes;
    private final GroupDao groupDao;
    private final RealtimePublisher realtimePublisher;

    public AuthService(
            DatabaseManager db,
            UserDao userDao,
            TokenManager tokenManager,
            PermissionGuard permissionGuard) {
        this(db, userDao, tokenManager, permissionGuard,
                null, null, "TeamAlarm-OTP-Default-Dev", false, DEFAULT_OTP_TTL_MINUTES, null, null);
    }

    public AuthService(
            DatabaseManager db,
            UserDao userDao,
            TokenManager tokenManager,
            PermissionGuard permissionGuard,
            PasswordResetOtpDao passwordResetOtpDao,
            EmailSender emailSender,
            String otpSecret,
            boolean productionMode,
            int otpTtlMinutes,
            GroupDao groupDao,
            RealtimePublisher realtimePublisher) {
        this.db = db;
        this.userDao = userDao;
        this.tokenManager = tokenManager;
        this.permissionGuard = permissionGuard;
        this.passwordResetOtpDao = passwordResetOtpDao;
        this.emailSender = emailSender;
        String safeSecret = (otpSecret != null && !otpSecret.isBlank()) ? otpSecret : "TeamAlarm-OTP-Default-Dev";
        this.otpSecretBytes = safeSecret.getBytes(StandardCharsets.UTF_8);
        this.productionMode = productionMode;
        this.otpTtlMinutes = (otpTtlMinutes > 0) ? otpTtlMinutes : DEFAULT_OTP_TTL_MINUTES;
        this.groupDao = groupDao;
        this.realtimePublisher = realtimePublisher;
    }

    public record AuthResult(User user, String token, long expiresAtEpochSec) {
    }

    public record ForgotPasswordResult(String message, int cooldownSeconds, int otpTtlMinutes) {
    }

    public boolean isPasswordResetEnabled() {
        boolean mailReady = emailSender != null && emailSender.isMailConfigured();
        return mailReady || !productionMode;
    }

    public AuthResult register(String username, String email, String plainPassword, String fullName) {
        String cleanUsername = trimToNull(username);
        String cleanEmail = trimToNull(email);
        String cleanFullName = trimToNull(fullName);

        if (cleanUsername == null || !USERNAME_PATTERN.matcher(cleanUsername).matches()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                    "Tên đăng nhập phải dài 3–50 ký tự và chỉ gồm chữ cái, số, dấu '.', '_', '-'");
        }
        if (cleanEmail == null || !EMAIL_PATTERN.matcher(cleanEmail).matches()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Địa chỉ email không hợp lệ");
        }
        if (plainPassword == null || plainPassword.length() < 6) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Mật khẩu phải có ít nhất 6 ký tự");
        }
        if (cleanFullName == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Họ tên không được để trống");
        }

        try {
            User created = db.inTransaction(conn -> {
                if (userDao.findByUsername(conn, cleanUsername).isPresent()) {
                    throw new ServiceException(ErrorCode.DUPLICATE_CONFLICT, "Tên đăng nhập đã tồn tại");
                }
                if (userDao.findByEmail(conn, cleanEmail).isPresent()) {
                    throw new ServiceException(ErrorCode.DUPLICATE_CONFLICT, "Địa chỉ email đã được sử dụng");
                }
                User newUser = new User(cleanUsername, cleanEmail, PasswordUtil.hash(plainPassword), cleanFullName);
                newUser.setSystemRole(SystemRole.USER);
                newUser.setStatus(UserStatus.ACTIVE);
                return userDao.insert(conn, newUser);
            });
            TokenManager.GeneratedToken gt = tokenManager.generateToken(created);
            return new AuthResult(created, gt.token(), gt.expiresAtEpochSec());
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState())) {
                throw new ServiceException(ErrorCode.DUPLICATE_CONFLICT, "Tên đăng nhập hoặc email đã tồn tại", e);
            }
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi đăng ký tài khoản", e);
        }
    }

    public AuthResult login(String usernameOrEmail, String plainPassword) {
        String identifier = trimToNull(usernameOrEmail);
        if (identifier == null || plainPassword == null || plainPassword.isEmpty()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Vui lòng nhập đầy đủ tên đăng nhập/email và mật khẩu");
        }

        try {
            Optional<User> opt = identifier.contains("@")
                    ? userDao.findByEmail(identifier)
                    : userDao.findByUsername(identifier);
            if (opt.isEmpty() && !identifier.contains("@")) {
                opt = userDao.findByEmail(identifier);
            }

            User user = opt.orElseThrow(() ->
                    new ServiceException(ErrorCode.UNAUTHORIZED, "Sai tài khoản hoặc mật khẩu"));

            if (!PasswordUtil.verify(plainPassword, user.getPasswordHash())) {
                throw new ServiceException(ErrorCode.UNAUTHORIZED, "Sai tài khoản hoặc mật khẩu");
            }
            requireActiveUser(user);

            TokenManager.GeneratedToken gt = tokenManager.generateToken(user);
            return new AuthResult(user, gt.token(), gt.expiresAtEpochSec());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi đăng nhập", e);
        }
    }

    public User authenticateToken(String token) {
        TokenManager.TokenPayload payload = tokenManager.verifyAndParse(token);
        try {
            User user = userDao.findById(payload.userId())
                    .orElseThrow(() -> new ServiceException(ErrorCode.UNAUTHORIZED, "Tài khoản không còn tồn tại"));

            requireActiveUser(user);

            String currentFp = TokenManager.passwordFingerprint(user.getPasswordHash());
            if (!currentFp.equals(payload.pwdFingerprint())) {
                throw new ServiceException(
                        ErrorCode.UNAUTHORIZED,
                        "Phiên đăng nhập đã bị vô hiệu do mật khẩu đã thay đổi");
            }
            return user;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xác thực token", e);
        }
    }

    public User getActiveUserById(Long userId) {
        if (userId == null) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Chưa xác thực người dùng");
        }
        try {
            User user = userDao.findById(userId)
                    .orElseThrow(() -> new ServiceException(ErrorCode.UNAUTHORIZED, "Tài khoản không còn tồn tại"));
            requireActiveUser(user);
            return user;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tải tài khoản", e);
        }
    }

    public AuthResult changePassword(Long actorId, String oldPassword, String newPassword) {
        if (oldPassword == null || oldPassword.isEmpty()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Vui lòng nhập mật khẩu hiện tại");
        }
        if (newPassword == null || newPassword.length() < 6) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Mật khẩu mới phải có ít nhất 6 ký tự");
        }
        try {
            User updated = db.inTransaction(conn -> {
                User user = userDao.findById(conn, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng"));
                requireActiveUser(user);
                if (!PasswordUtil.verify(oldPassword, user.getPasswordHash())) {
                    throw new ServiceException(ErrorCode.UNAUTHORIZED, "Mật khẩu hiện tại không chính xác");
                }
                String newHash = PasswordUtil.hash(newPassword);
                userDao.updatePasswordHash(conn, actorId, newHash);
                user.setPasswordHash(newHash);
                return user;
            });
            TokenManager.GeneratedToken gt = tokenManager.generateToken(updated);
            return new AuthResult(updated, gt.token(), gt.expiresAtEpochSec());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi đổi mật khẩu", e);
        }
    }

    public ForgotPasswordResult requestPasswordReset(String usernameOrEmail) {
        requirePasswordResetAvailable();
        String identifier = trimToNull(usernameOrEmail);
        if (identifier == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Vui lòng nhập tên đăng nhập hoặc email");
        }
        if (passwordResetOtpDao == null) {
            throw new ServiceException(ErrorCode.SERVICE_UNAVAILABLE, "Chức năng quên mật khẩu chưa được cấu hình");
        }

        try {
            Optional<User> opt = findByUsernameOrEmail(identifier);
            if (opt.isEmpty() || opt.get().getStatus() != UserStatus.ACTIVE) {
                return new ForgotPasswordResult(
                        FORGOT_PASSWORD_GENERIC_MESSAGE, DEFAULT_OTP_COOLDOWN_SECONDS, otpTtlMinutes);
            }

            User user = opt.get();
            String otp = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
            String otpHash = hashOtp(user.getId(), otp);
            OffsetDateTime expiresAt = OffsetDateTime.now().plusMinutes(otpTtlMinutes);

            db.inTransaction(conn -> {
                passwordResetOtpDao.invalidateActiveForUser(conn, user.getId());
                passwordResetOtpDao.insert(conn, user.getId(), otpHash, expiresAt, DEFAULT_OTP_MAX_ATTEMPTS);
                return null;
            });

            if (emailSender != null && emailSender.isMailConfigured()) {
                emailSender.sendPasswordResetOtpAsync(user, otp, otpTtlMinutes);
            } else if (!productionMode) {
                LOG.warn("[DEV PASSWORD RESET OTP] user={} email={} otp={} (hết hạn sau {} phút)",
                        user.getUsername(), user.getEmail(), otp, otpTtlMinutes);
            }

            return new ForgotPasswordResult(
                    FORGOT_PASSWORD_GENERIC_MESSAGE, DEFAULT_OTP_COOLDOWN_SECONDS, otpTtlMinutes);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tạo mã OTP", e);
        }
    }

    private enum ResetStatus { SUCCESS, INVALID_OR_EXPIRED, EXHAUSTED }

    private record ResetOutcome(ResetStatus status, Long userId) {
    }

    /**
     * Xác thực mã OTP và đặt lại mật khẩu mới.
     * Lưu ý: Không ném exception khi sai OTP bên trong transaction để bộ đếm attempts luôn được commit.
     */
    public long resetPasswordWithOtp(String usernameOrEmail, String otp, String newPassword) {
        requirePasswordResetAvailable();
        String identifier = trimToNull(usernameOrEmail);
        String cleanOtp = trimToNull(otp);
        if (identifier == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Vui lòng nhập tên đăng nhập hoặc email");
        }
        if (cleanOtp == null || !OTP_PATTERN.matcher(cleanOtp).matches()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Mã OTP phải gồm đúng 6 chữ số");
        }
        if (newPassword == null || newPassword.length() < 6) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Mật khẩu mới phải có ít nhất 6 ký tự");
        }
        if (passwordResetOtpDao == null) {
            throw new ServiceException(ErrorCode.SERVICE_UNAVAILABLE, "Chức năng quên mật khẩu chưa được cấu hình");
        }

        ResetOutcome outcome;
        try {
            outcome = db.inTransaction(conn -> {
                Optional<User> opt = findByUsernameOrEmail(conn, identifier);
                if (opt.isEmpty() || opt.get().getStatus() != UserStatus.ACTIVE) {
                    return new ResetOutcome(ResetStatus.INVALID_OR_EXPIRED, null);
                }
                User user = opt.get();
                Optional<PasswordResetOtp> otpOpt = passwordResetOtpDao.findLatestActiveForUpdate(conn, user.getId());
                if (otpOpt.isEmpty()) {
                    return new ResetOutcome(ResetStatus.INVALID_OR_EXPIRED, null);
                }
                PasswordResetOtp row = otpOpt.get();
                if (row.getExpiresAt() == null || !row.getExpiresAt().isAfter(OffsetDateTime.now())) {
                    passwordResetOtpDao.markUsed(conn, row.getId());
                    return new ResetOutcome(ResetStatus.INVALID_OR_EXPIRED, null);
                }
                if (row.getAttempts() >= row.getMaxAttempts()) {
                    passwordResetOtpDao.markUsed(conn, row.getId());
                    return new ResetOutcome(ResetStatus.EXHAUSTED, null);
                }

                String expectedHash = hashOtp(user.getId(), cleanOtp);
                byte[] expectedBytes = expectedHash.getBytes(StandardCharsets.US_ASCII);
                byte[] actualBytes = (row.getOtpHash() != null ? row.getOtpHash() : "")
                        .getBytes(StandardCharsets.US_ASCII);
                if (!MessageDigest.isEqual(expectedBytes, actualBytes)) {
                    boolean exhausted = (row.getAttempts() + 1) >= row.getMaxAttempts();
                    passwordResetOtpDao.incrementAttempts(conn, row.getId(), exhausted);
                    return new ResetOutcome(exhausted ? ResetStatus.EXHAUSTED : ResetStatus.INVALID_OR_EXPIRED, null);
                }

                String newHash = PasswordUtil.hash(newPassword);
                userDao.updatePasswordHash(conn, user.getId(), newHash);
                passwordResetOtpDao.invalidateActiveForUser(conn, user.getId());
                return new ResetOutcome(ResetStatus.SUCCESS, user.getId());
            });
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi đặt lại mật khẩu", e);
        }

        return switch (outcome.status()) {
            case SUCCESS -> outcome.userId();
            case EXHAUSTED -> throw new ServiceException(
                    ErrorCode.VALIDATION_ERROR,
                    "Mã OTP đã bị hủy do nhập sai quá 5 lần. Vui lòng yêu cầu mã mới.");
            case INVALID_OR_EXPIRED -> throw new ServiceException(
                    ErrorCode.VALIDATION_ERROR,
                    "Mã OTP không chính xác hoặc đã hết hạn.");
        };
    }

    public User updateProfile(Long actorId, String fullName, String avatarUrl) {
        String cleanFullName = trimToNull(fullName);
        if (cleanFullName == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Họ tên không được để trống");
        }
        try {
            User updated = userDao.updateProfile(actorId, cleanFullName, trimToNull(avatarUrl))
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng"));
            broadcastProfileUpdated(updated);
            return updated;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi cập nhật hồ sơ", e);
        }
    }

    public User updateFullName(Long actorId, String fullName) {
        String cleanFullName = trimToNull(fullName);
        if (cleanFullName == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Họ tên không được để trống");
        }
        try {
            User updated = userDao.updateFullName(actorId, cleanFullName)
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng"));
            broadcastProfileUpdated(updated);
            return updated;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi cập nhật hồ sơ", e);
        }
    }

    private void requirePasswordResetAvailable() {
        if (productionMode && (emailSender == null || !emailSender.isMailConfigured())) {
            throw new ServiceException(
                    ErrorCode.SERVICE_UNAVAILABLE,
                    "Máy chủ chưa cấu hình dịch vụ gửi email. Vui lòng liên hệ quản trị viên.");
        }
    }

    private Optional<User> findByUsernameOrEmail(String identifier) throws SQLException {
        Optional<User> opt = identifier.contains("@")
                ? userDao.findByEmail(identifier)
                : userDao.findByUsername(identifier);
        if (opt.isEmpty() && !identifier.contains("@")) {
            opt = userDao.findByEmail(identifier);
        }
        return opt;
    }

    private Optional<User> findByUsernameOrEmail(java.sql.Connection conn, String identifier) throws SQLException {
        Optional<User> opt = identifier.contains("@")
                ? userDao.findByEmail(conn, identifier)
                : userDao.findByUsername(conn, identifier);
        if (opt.isEmpty() && !identifier.contains("@")) {
            opt = userDao.findByEmail(conn, identifier);
        }
        return opt;
    }

    private String hashOtp(long userId, String otp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(otpSecretBytes, "HmacSHA256"));
            String input = "pwd-reset:" + userId + ":" + otp;
            return HexFormat.of().formatHex(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("Không thể băm mã OTP", e);
        }
    }

    private void broadcastProfileUpdated(User updated) {
        if (realtimePublisher == null || updated == null || updated.getId() == null) {
            return;
        }
        try {
            Set<Long> targets = new LinkedHashSet<>();
            targets.add(updated.getId());
            if (groupDao != null) {
                targets.addAll(groupDao.findCoMemberUserIds(updated.getId()));
            }
            realtimePublisher.onUserProfileUpdated(updated, targets);
        } catch (SQLException | RuntimeException e) {
            LOG.warn("Không thể broadcast USER_PROFILE_UPDATED cho userId={}: {}",
                    updated.getId(), e.getMessage());
        }
    }

    public User setUserStatusByAdmin(Long adminUserId, Long targetUserId, UserStatus newStatus) {
        if (newStatus == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Trạng thái tài khoản mới không hợp lệ");
        }
        if (adminUserId.equals(targetUserId) && newStatus != UserStatus.ACTIVE) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Quản trị viên không thể tự khóa tài khoản của chính mình");
        }
        try {
            return db.inTransaction(conn -> {
                User admin = userDao.findById(conn, adminUserId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.UNAUTHORIZED, "Không tìm thấy tài khoản quản trị"));
                permissionGuard.requireSuperAdmin(admin);

                User target = userDao.findById(conn, targetUserId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy tài khoản cần cập nhật"));
                userDao.updateStatus(conn, targetUserId, newStatus);
                target.setStatus(newStatus);
                return target;
            });
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi cập nhật trạng thái tài khoản", e);
        }
    }

    public List<User> searchActiveUsers(Long actorId, String keyword, int limit) {
        try {
            User actor = userDao.findById(actorId)
                    .orElseThrow(() -> new ServiceException(ErrorCode.UNAUTHORIZED, "Không tìm thấy người dùng"));
            requireActiveUser(actor);
            return userDao.searchActiveUsers(keyword, limit);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tìm kiếm người dùng", e);
        }
    }

    public List<User> listAllUsersByAdmin(Long adminUserId) {
        try {
            User admin = userDao.findById(adminUserId)
                    .orElseThrow(() -> new ServiceException(ErrorCode.UNAUTHORIZED, "Không tìm thấy tài khoản quản trị"));
            permissionGuard.requireSuperAdmin(admin);
            return userDao.findAll();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tải danh sách người dùng", e);
        }
    }

    private static void requireActiveUser(User user) {
        if (user.getStatus() == UserStatus.LOCKED) {
            throw new ServiceException(ErrorCode.ACCOUNT_LOCKED, "Tài khoản đã bị khóa bởi quản trị viên");
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ServiceException(ErrorCode.FORBIDDEN, "Tài khoản chưa được kích hoạt (status=" + user.getStatus() + ")");
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
