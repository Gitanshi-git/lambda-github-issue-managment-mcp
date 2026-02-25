package com.example;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Helper that performs the MCP protocol handshake (initialize → initialized)
 * before making tool calls. Some MCP server implementations require this step.
 *
 * Usage:
 *   McpSessionHelper helper = new McpSessionHelper(mcpBaseUrl, githubToken);
 *   String sessionId = helper.initialize();           // optional, if server needs it
 *   String response  = helper.callTool("create_issue", toolArgs, sessionId);
 */
public class McpSessionHelper {

    private static final Gson GSON = new GsonBuilder().create();

    private final String mcpBaseUrl;
    private final String authToken;
    private final HttpClient httpClient;

    public McpSessionHelper(String mcpBaseUrl, String authToken) {
        this.mcpBaseUrl = mcpBaseUrl.replaceAll("/+$", "");
        this.authToken  = authToken;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /**
     * Send MCP initialize request and return the session ID (if provided by server).
     * Returns null if server does not use sessions.
     */
    public String initialize() throws IOException, InterruptedException {
        Map<String, Object> initParams = new HashMap<>();
        initParams.put("protocolVersion", "2024-11-05");
        initParams.put("capabilities", new HashMap<>());

        Map<String, Object> clientInfo = new HashMap<>();
        clientInfo.put("name",    "aws-lambda-mcp-client");
        clientInfo.put("version", "1.0.0");
        initParams.put("clientInfo", clientInfo);

        String responseBody = sendJsonRpc("initialize", initParams, null);

        // Notify server that initialization is complete
        sendNotification("notifications/initialized", null);

        // Extract Mcp-Session-Id from response if present (server-sent-events flow)
        // For simple HTTP transport, session may be embedded in response or header
        @SuppressWarnings("unchecked")
        Map<String, Object> resp = GSON.fromJson(responseBody, Map.class);
        if (resp != null && resp.containsKey("result")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) resp.get("result");
            if (result != null && result.containsKey("sessionId")) {
                return result.get("sessionId").toString();
            }
        }
        return null;
    }

    /**
     * Call a specific MCP tool and return the raw JSON response body.
     */
    public String callTool(String toolName, Map<String, Object> toolArgs, String sessionId)
            throws IOException, InterruptedException {

        Map<String, Object> params = new HashMap<>();
        params.put("name",      toolName);
        params.put("arguments", toolArgs);

        return sendJsonRpc("tools/call", params, sessionId);
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private String sendJsonRpc(String method, Map<String, Object> params, String sessionId)
            throws IOException, InterruptedException {

        Map<String, Object> payload = new HashMap<>();
        payload.put("jsonrpc", "2.0");
        payload.put("id",      UUID.randomUUID().toString());
        payload.put("method",  method);
        if (params != null) payload.put("params", params);

        return post(GSON.toJson(payload), sessionId);
    }

    private void sendNotification(String method, Map<String, Object> params)
            throws IOException, InterruptedException {

        Map<String, Object> payload = new HashMap<>();
        payload.put("jsonrpc", "2.0");
        payload.put("method",  method);
        if (params != null) payload.put("params", params);
        // Notifications have no "id"

        try {
            post(GSON.toJson(payload), null);
        } catch (Exception ignored) {
            // Notifications may return 202 Accepted with no body
        }
    }

    @SuppressWarnings("unchecked")
    private String post(String body, String sessionId) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(mcpBaseUrl + "/messages"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("Authorization", "Bearer " + authToken);

        if (sessionId != null && !sessionId.isBlank()) {
            builder.header("Mcp-Session-Id", sessionId);
        }

        HttpRequest request = builder
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> response =
                httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        return response.body();
    }
}
