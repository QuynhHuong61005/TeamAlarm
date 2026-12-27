package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.SystemRole;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserStatus;
import com.mycompany.teamalarm.security.TokenManager;
import com.mycompany.teamalarm.util.PasswordUtil;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Nghiệp vụ xác thực tài khoản, phát hành & xác thực token HMAC-SHA256,
 * đổi mật khẩu (tự vô hiệu token cũ), cập nhật hồ sơ và quản trị trạng thái tài khoản.
 */
public class AuthService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]{3,50}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final DatabaseManager db;
    private final UserDao userDao;
    private final TokenManager tokenManager;
    private final PermissionGuard permissionGuard;

    public AuthService(
            DatabaseManager db,
            UserDao userDao,
            TokenManager tokenManager,
            PermissionGuard permissionGuard) {
        this.db = db;
        this.userDao = userDao;
        this.tokenManager = tokenManager;
        this.permissionGuard = permissionGuard;
    }

    public record AuthResult(User user, String token, long expiresAtEpochSec) {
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

    public User updateProfile(Long actorId, String fullName, String avatarUrl) {
        String cleanFullName = trimToNull(fullName);
        if (cleanFullName == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Họ tên không được để trống");
        }
        try {
            return userDao.updateProfile(actorId, cleanFullName, trimToNull(avatarUrl))
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng"));
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi cập nhật hồ sơ", e);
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
