package com.mycompany.teamalarm.util;

import org.mindrot.jbcrypt.BCrypt;

/**
 * Tiện ích mã hóa và xác thực mật khẩu người dùng bằng BCrypt (có salt ngẫu nhiên).
 */
public final class PasswordUtil {

    private static final int BCRYPT_WORK_FACTOR = 10;

    private PasswordUtil() {
    }

    public static String hash(String plainPassword) {
        if (plainPassword == null || plainPassword.isEmpty()) {
            throw new IllegalArgumentException("Mật khẩu không được để trống");
        }
        return BCrypt.hashpw(plainPassword, BCrypt.gensalt(BCRYPT_WORK_FACTOR));
    }

    public static boolean verify(String plainPassword, String passwordHash) {
        if (plainPassword == null || passwordHash == null || !passwordHash.startsWith("$2")) {
            return false;
        }
        return BCrypt.checkpw(plainPassword, passwordHash);
    }
}
