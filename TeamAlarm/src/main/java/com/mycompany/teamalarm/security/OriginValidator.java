package com.mycompany.teamalarm.security;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Kiểm tra header Origin khi bắt tay WebSocket nhằm chống tấn công CSWSH (Cross-Site WebSocket Hijacking).
 * - Nếu ALLOWED_ORIGINS được cấu hình: chỉ chấp nhận các origin nằm trong danh sách.
 * - Nếu để trống: chấp nhận same-origin theo header Host (ở development cho phép thêm localhost/127.0.0.1 khác port).
 * - Non-browser client không gửi header Origin được phép đi qua.
 */
public final class OriginValidator {

    private final Set<String> normalizedWhitelist;
    private final boolean production;

    public OriginValidator(List<String> allowedOrigins, boolean production) {
        this.production = production;
        if (allowedOrigins == null || allowedOrigins.isEmpty()) {
            this.normalizedWhitelist = Set.of();
        } else {
            this.normalizedWhitelist = allowedOrigins.stream()
                    .map(OriginValidator::normalizeOrigin)
                    .filter(s -> s != null && !s.isBlank())
                    .collect(Collectors.toUnmodifiableSet());
        }
    }

    public boolean isAllowed(String originHeader, String hostHeader) {
        if (originHeader == null || originHeader.isBlank()) {
            return true;
        }
        String normalizedOrigin = normalizeOrigin(originHeader);
        if (normalizedOrigin == null) {
            return false;
        }

        if (!normalizedWhitelist.isEmpty()) {
            return normalizedWhitelist.contains(normalizedOrigin);
        }

        URI originUri = parseUriSafe(originHeader.trim());
        if (originUri == null || originUri.getHost() == null) {
            return false;
        }
        String originHostPort = formatHostPort(originUri.getScheme(), originUri.getHost(), originUri.getPort());
        String normalizedHost = normalizeHostHeader(hostHeader, originUri.getScheme());

        if (normalizedHost != null && originHostPort.equalsIgnoreCase(normalizedHost)) {
            return true;
        }

        if (!production && isLocalHost(originUri.getHost())) {
            return true;
        }
        return false;
    }

    private static String normalizeOrigin(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        URI uri = parseUriSafe(raw.trim());
        if (uri == null || uri.getScheme() == null || uri.getHost() == null) {
            return null;
        }
        String scheme = uri.getScheme().toLowerCase();
        String hostPort = formatHostPort(scheme, uri.getHost(), uri.getPort());
        return scheme + "://" + hostPort;
    }

    private static String normalizeHostHeader(String hostHeader, String fallbackScheme) {
        if (hostHeader == null || hostHeader.isBlank()) {
            return null;
        }
        String scheme = (fallbackScheme != null && !fallbackScheme.isBlank()) ? fallbackScheme.toLowerCase() : "http";
        URI uri = parseUriSafe(scheme + "://" + hostHeader.trim());
        if (uri == null || uri.getHost() == null) {
            return null;
        }
        return formatHostPort(scheme, uri.getHost(), uri.getPort());
    }

    private static String formatHostPort(String scheme, String host, int port) {
        String lowerHost = host.toLowerCase();
        boolean isDefaultPort = port <= 0
                || ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443)
                || ("ws".equalsIgnoreCase(scheme) && port == 80)
                || ("wss".equalsIgnoreCase(scheme) && port == 443);
        return isDefaultPort ? lowerHost : lowerHost + ":" + port;
    }

    private static boolean isLocalHost(String host) {
        return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "::1".equals(host);
    }

    private static URI parseUriSafe(String value) {
        try {
            return URI.create(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
