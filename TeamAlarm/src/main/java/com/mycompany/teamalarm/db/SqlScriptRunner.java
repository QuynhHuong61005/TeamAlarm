package com.mycompany.teamalarm.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Bộ đọc và thực thi file SQL cho PostgreSQL qua JDBC.
 * Hỗ trợ đầy đủ chuỗi đơn ('...'), khối PL/pgSQL dollar-quote ($$...$$ hoặc $tag$...$tag$),
 * cũng như comment (-- và /* ... *&#47;).
 */
public final class SqlScriptRunner {

    private SqlScriptRunner() {
    }

    public static int executeScript(Connection conn, String fileName) throws SQLException {
        String content = loadSqlContent(fileName);
        List<String> statements = splitPostgresStatements(content);
        int executed = 0;
        for (String sql : statements) {
            try (Statement stmt = conn.createStatement()) {
                stmt.execute(sql);
                executed++;
            }
        }
        return executed;
    }

    private static String loadSqlContent(String fileName) {
        Path localPath = Path.of("database", fileName);
        if (Files.isRegularFile(localPath)) {
            try {
                return Files.readString(localPath, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("Không thể đọc file SQL: " + localPath.toAbsolutePath(), e);
            }
        }

        String classpathResource = "sql/" + fileName;
        try (InputStream in = SqlScriptRunner.class.getClassLoader().getResourceAsStream(classpathResource)) {
            if (in == null) {
                throw new IllegalStateException(
                        "Không tìm thấy file SQL '" + fileName + "' tại database/ hoặc classpath sql/");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Lỗi khi đọc resource SQL: " + classpathResource, e);
        }
    }

    /**
     * Tách script PostgreSQL thành danh sách các câu lệnh độc lập, không cắt nhầm dấu ';'
     * nằm bên trong chuỗi đơn, comment hoặc hàm/khối lệnh PL/pgSQL ($$...$$).
     */
    public static List<String> splitPostgresStatements(String script) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        boolean inSingleQuote = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;
        String dollarTag = null;

        int n = script.length();
        int i = 0;
        while (i < n) {
            char c = script.charAt(i);
            char next = (i + 1 < n) ? script.charAt(i + 1) : '\0';

            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false;
                    current.append(c);
                }
                i++;
                continue;
            }

            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i += 2;
                } else {
                    i++;
                }
                continue;
            }

            if (inSingleQuote) {
                current.append(c);
                if (c == '\'') {
                    if (next == '\'') {
                        current.append(next);
                        i += 2;
                        continue;
                    }
                    inSingleQuote = false;
                }
                i++;
                continue;
            }

            if (dollarTag != null) {
                if (script.startsWith(dollarTag, i)) {
                    current.append(dollarTag);
                    i += dollarTag.length();
                    dollarTag = null;
                } else {
                    current.append(c);
                    i++;
                }
                continue;
            }

            // Bắt đầu comment dòng '--'
            if (c == '-' && next == '-') {
                inLineComment = true;
                i += 2;
                continue;
            }

            // Bắt đầu comment khối '/*'
            if (c == '/' && next == '*') {
                inBlockComment = true;
                i += 2;
                continue;
            }

            // Bắt đầu chuỗi đơn '...'
            if (c == '\'') {
                inSingleQuote = true;
                current.append(c);
                i++;
                continue;
            }

            // Bắt đầu khối dollar-quote ($$ hoặc $tag$)
            if (c == '$') {
                String detectedTag = matchDollarTag(script, i);
                if (detectedTag != null) {
                    dollarTag = detectedTag;
                    current.append(detectedTag);
                    i += detectedTag.length();
                    continue;
                }
            }

            // Dấu ';' kết thúc câu lệnh ở cấp ngoài cùng
            if (c == ';') {
                String trimmed = current.toString().trim();
                if (!trimmed.isEmpty()) {
                    statements.add(trimmed);
                }
                current.setLength(0);
                i++;
                continue;
            }

            current.append(c);
            i++;
        }

        String remaining = current.toString().trim();
        if (!remaining.isEmpty()) {
            statements.add(remaining);
        }
        return statements;
    }

    private static String matchDollarTag(String s, int start) {
        int n = s.length();
        if (start + 1 >= n) {
            return null;
        }
        if (s.charAt(start + 1) == '$') {
            return "$$";
        }
        char first = s.charAt(start + 1);
        if (!Character.isLetter(first) && first != '_') {
            return null;
        }
        int j = start + 2;
        while (j < n) {
            char ch = s.charAt(j);
            if (ch == '$') {
                return s.substring(start, j + 1);
            }
            if (!Character.isLetterOrDigit(ch) && ch != '_') {
                return null;
            }
            j++;
        }
        return null;
    }
}
