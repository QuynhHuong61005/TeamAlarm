package com.mycompany.teamalarm.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Triển khai Gemini REST API (generateContent + Structured Output) bằng java.net.http.HttpClient chuẩn Java 25.
 * Tuyệt đối truyền API key qua header x-goog-api-key (không đặt trên URL, không ghi ra log).
 */
public final class HttpGeminiClient implements GeminiClient {

    private static final Logger LOG = LoggerFactory.getLogger(HttpGeminiClient.class);

    private final HttpClient httpClient;
    private final String baseUrl;
    private final String model;
    private final String apiKey;
    private final int timeoutSeconds;

    public HttpGeminiClient(String baseUrl, String model, String apiKey, int timeoutSeconds) {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        String trimmedBase = (baseUrl == null || baseUrl.isBlank())
                ? "https://generativelanguage.googleapis.com"
                : baseUrl.trim();
        while (trimmedBase.endsWith("/")) {
            trimmedBase = trimmedBase.substring(0, trimmedBase.length() - 1);
        }
        this.baseUrl = trimmedBase;
        this.model = (model == null || model.isBlank()) ? "gemini-2.5-flash" : model.trim();
        this.apiKey = apiKey;
        this.timeoutSeconds = Math.max(1, timeoutSeconds);
    }

    @Override
    public JsonObject generateStructuredJson(
            String systemInstruction,
            String userContent,
            JsonObject responseSchema) {
        String encodedModel = URLEncoder.encode(model, StandardCharsets.UTF_8);
        URI endpoint = URI.create(baseUrl + "/v1beta/models/" + encodedModel + ":generateContent");

        JsonObject payload = buildRequestPayload(systemInstruction, userContent, responseSchema);
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("x-goog-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            LOG.warn("Gemini API timeout sau {}s (model={})", timeoutSeconds, model);
            throw new GeminiClientException(
                    GeminiClientException.Kind.TIMEOUT,
                    "Trợ lý AI phản hồi quá chậm. Vui lòng thử lại hoặc nhập thủ công.",
                    e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GeminiClientException(
                    GeminiClientException.Kind.UPSTREAM_ERROR,
                    "Yêu cầu tới trợ lý AI bị gián đoạn. Vui lòng thử lại.",
                    e);
        } catch (IOException e) {
            LOG.warn("Không thể kết nối tới Gemini API (model={}): {}", model, e.getClass().getSimpleName());
            throw new GeminiClientException(
                    GeminiClientException.Kind.UPSTREAM_ERROR,
                    "Không thể kết nối tới dịch vụ AI. Vui lòng thử lại sau.",
                    e);
        }

        int status = response.statusCode();
        if (status == 429) {
            LOG.warn("Gemini API trả HTTP 429 (model={})", model);
            throw new GeminiClientException(
                    GeminiClientException.Kind.RATE_LIMITED,
                    "Dịch vụ AI đang quá tải hoặc hết hạn mức tạm thời. Vui lòng thử lại sau.");
        }
        if (status == 401 || status == 403) {
            LOG.warn("Gemini API từ chối xác thực với HTTP {} (model={})", status, model);
            throw new GeminiClientException(
                    GeminiClientException.Kind.UPSTREAM_ERROR,
                    "Cấu hình khóa API AI không hợp lệ. Vui lòng liên hệ quản trị viên.");
        }
        if (status < 200 || status >= 300) {
            LOG.warn("Gemini API trả HTTP {} (model={})", status, model);
            throw new GeminiClientException(
                    GeminiClientException.Kind.UPSTREAM_ERROR,
                    "Dịch vụ AI đang gặp sự cố tạm thời. Vui lòng thử lại hoặc nhập thủ công.");
        }

        return extractStructuredObject(response.body());
    }

    private JsonObject buildRequestPayload(
            String systemInstruction,
            String userContent,
            JsonObject responseSchema) {
        JsonObject sysPart = new JsonObject();
        sysPart.addProperty("text", systemInstruction != null ? systemInstruction : "");
        JsonArray sysParts = new JsonArray();
        sysParts.add(sysPart);
        JsonObject sysObj = new JsonObject();
        sysObj.add("parts", sysParts);

        JsonObject userPart = new JsonObject();
        userPart.addProperty("text", userContent != null ? userContent : "");
        JsonArray userParts = new JsonArray();
        userParts.add(userPart);
        JsonObject contentObj = new JsonObject();
        contentObj.addProperty("role", "user");
        contentObj.add("parts", userParts);
        JsonArray contents = new JsonArray();
        contents.add(contentObj);

        JsonObject genCfg = new JsonObject();
        genCfg.addProperty("temperature", 0.1);
        genCfg.addProperty("responseMimeType", "application/json");
        if (responseSchema != null) {
            genCfg.add("responseSchema", responseSchema);
        }

        JsonObject body = new JsonObject();
        body.add("systemInstruction", sysObj);
        body.add("contents", contents);
        body.add("generationConfig", genCfg);
        return body;
    }

    private JsonObject extractStructuredObject(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            throw invalidResponse();
        }
        final JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(rawBody);
            if (!parsed.isJsonObject()) {
                throw invalidResponse();
            }
            root = parsed.getAsJsonObject();
        } catch (JsonSyntaxException e) {
            throw invalidResponse(e);
        }

        if (!root.has("candidates") || !root.get("candidates").isJsonArray()) {
            throw invalidResponse();
        }
        JsonArray candidates = root.getAsJsonArray("candidates");
        if (candidates.isEmpty() || !candidates.get(0).isJsonObject()) {
            throw invalidResponse();
        }
        JsonObject first = candidates.get(0).getAsJsonObject();
        if (!first.has("content") || !first.get("content").isJsonObject()) {
            throw invalidResponse();
        }
        JsonObject content = first.getAsJsonObject("content");
        if (!content.has("parts") || !content.get("parts").isJsonArray()) {
            throw invalidResponse();
        }

        StringBuilder sb = new StringBuilder();
        for (JsonElement partEl : content.getAsJsonArray("parts")) {
            if (partEl.isJsonObject()) {
                JsonObject partObj = partEl.getAsJsonObject();
                if (partObj.has("text") && !partObj.get("text").isJsonNull()) {
                    sb.append(partObj.get("text").getAsString());
                }
            }
        }

        String text = stripMarkdownFence(sb.toString().trim());
        if (text.isEmpty()) {
            throw invalidResponse();
        }
        try {
            JsonElement jsonEl = JsonParser.parseString(text);
            if (!jsonEl.isJsonObject()) {
                throw invalidResponse();
            }
            return jsonEl.getAsJsonObject();
        } catch (JsonSyntaxException e) {
            throw invalidResponse(e);
        }
    }

    private static String stripMarkdownFence(String text) {
        if (!text.startsWith("```")) {
            return text;
        }
        int firstNewline = text.indexOf('\n');
        if (firstNewline < 0) {
            return text;
        }
        String body = text.substring(firstNewline + 1).trim();
        if (body.endsWith("```")) {
            body = body.substring(0, body.length() - 3).trim();
        }
        return body;
    }

    private static GeminiClientException invalidResponse() {
        return new GeminiClientException(
                GeminiClientException.Kind.INVALID_RESPONSE,
                "AI trả về dữ liệu không hợp lệ. Vui lòng diễn đạt rõ hơn hoặc nhập thủ công.");
    }

    private static GeminiClientException invalidResponse(Throwable cause) {
        return new GeminiClientException(
                GeminiClientException.Kind.INVALID_RESPONSE,
                "AI trả về dữ liệu không hợp lệ. Vui lòng diễn đạt rõ hơn hoặc nhập thủ công.",
                cause);
    }
}
