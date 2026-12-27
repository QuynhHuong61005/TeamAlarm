package com.mycompany.teamalarm.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpGeminiClientTest {

    private static final String FAKE_KEY = "SUPER-SECRET-GEMINI-KEY-XYZ";
    private HttpServer mockServer;

    @AfterEach
    void tearDown() {
        if (mockServer != null) {
            mockServer.stop(0);
        }
    }

    private String startServer(int statusCode, String responseBody, long delayMs,
                               AtomicReference<String> seenPath,
                               AtomicReference<String> seenQuery,
                               AtomicReference<String> seenApiKeyHeader,
                               AtomicReference<String> seenBody) throws IOException {
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/", exchange -> {
            seenPath.set(exchange.getRequestURI().getPath());
            seenQuery.set(exchange.getRequestURI().getRawQuery());
            seenApiKeyHeader.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            seenBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(statusCode, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        mockServer.start();
        return "http://127.0.0.1:" + mockServer.getAddress().getPort();
    }

    @Test
    void sendsKeyOnlyInHeaderAndParsesFencedStructuredJson() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> query = new AtomicReference<>();
        AtomicReference<String> headerKey = new AtomicReference<>();
        AtomicReference<String> reqBody = new AtomicReference<>();

        String geminiResp = """
                {
                  "candidates": [{
                    "content": {
                      "parts": [{
                        "text": "```json\\n{\\"title\\":\\"Họp đồ án\\",\\"location\\":\\"B204\\"}\\n```"
                      }]
                    }
                  }]
                }
                """;
        String baseUrl = startServer(200, geminiResp, 0, path, query, headerKey, reqBody);

        HttpGeminiClient client = new HttpGeminiClient(baseUrl + "/", "gemini-2.5-flash", FAKE_KEY, 5);
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "OBJECT");

        JsonObject result = client.generateStructuredJson("sys prompt", "user content", schema);

        assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", path.get());
        assertNull(query.get());
        assertEquals(FAKE_KEY, headerKey.get());

        JsonObject sent = JsonParser.parseString(reqBody.get()).getAsJsonObject();
        assertEquals("application/json", sent.getAsJsonObject("generationConfig").get("responseMimeType").getAsString());
        assertEquals("Họp đồ án", result.get("title").getAsString());
        assertEquals("B204", result.get("location").getAsString());
    }

    @Test
    void mapsHttpErrorsAndInvalidJsonWithoutLeakingApiKey() throws Exception {
        AtomicReference<String> ignore = new AtomicReference<>();

        String url429 = startServer(429, "{\"error\":\"quota\"}", 0, ignore, ignore, ignore, ignore);
        GeminiClientException ex429 = assertThrows(GeminiClientException.class,
                () -> new HttpGeminiClient(url429, "gemini-2.5-flash", FAKE_KEY, 5)
                        .generateStructuredJson("sys", "user", new JsonObject()));
        assertEquals(GeminiClientException.Kind.RATE_LIMITED, ex429.getKind());
        assertFalse(ex429.getMessage().contains(FAKE_KEY));
        mockServer.stop(0);

        String url500 = startServer(500, "{\"error\":\"boom\"}", 0, ignore, ignore, ignore, ignore);
        GeminiClientException ex500 = assertThrows(GeminiClientException.class,
                () -> new HttpGeminiClient(url500, "gemini-2.5-flash", FAKE_KEY, 5)
                        .generateStructuredJson("sys", "user", new JsonObject()));
        assertEquals(GeminiClientException.Kind.UPSTREAM_ERROR, ex500.getKind());
        assertFalse(ex500.getMessage().contains(FAKE_KEY));
        mockServer.stop(0);

        String urlBad = startServer(200, "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"not json\"}]}}]}",
                0, ignore, ignore, ignore, ignore);
        GeminiClientException exBad = assertThrows(GeminiClientException.class,
                () -> new HttpGeminiClient(urlBad, "gemini-2.5-flash", FAKE_KEY, 5)
                        .generateStructuredJson("sys", "user", new JsonObject()));
        assertEquals(GeminiClientException.Kind.INVALID_RESPONSE, exBad.getKind());
        assertFalse(exBad.getMessage().contains(FAKE_KEY));
        mockServer.stop(0);

        String urlSlow = startServer(200, "{}", 2500, ignore, ignore, ignore, ignore);
        GeminiClientException exTimeout = assertThrows(GeminiClientException.class,
                () -> new HttpGeminiClient(urlSlow, "gemini-2.5-flash", FAKE_KEY, 1)
                        .generateStructuredJson("sys", "user", new JsonObject()));
        assertEquals(GeminiClientException.Kind.TIMEOUT, exTimeout.getKind());
        assertTrue(!exTimeout.getMessage().contains(FAKE_KEY));
    }
}
