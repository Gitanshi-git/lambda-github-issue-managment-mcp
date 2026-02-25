package com.example;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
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
 * AWS Lambda Handler that calls the GitHub MCP tool 'issue_write'
 * via the MCP JSON-RPC HTTP transport.
 *
 * Environment Variables:
 *   GITHUB_TOKEN    (required) GitHub Personal Access Token with 'repo' scope
 *   GITHUB_MCP_URL  (optional) MCP server base URL, defaults to https://api.githubcopilot.com/mcp/v1
 *
 * Input Event — create:
 * {
 *   "owner":  "my-org",
 *   "repo":   "my-repo",
 *   "method": "create",
 *   "title":  "Issue title"
 * }
 *
 * Input Event — update:
 * {
 *   "owner":        "my-org",
 *   "repo":         "my-repo",
 *   "method":       "update",
 *   "title":        "Updated title",
 *   "issue_number": 42
 * }
 */
public class GitHubMcpCreateIssueHandler
        implements RequestHandler<Map<String, Object>, Map<String, Object>> {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String DEFAULT_MCP_URL = "https://api.githubcopilot.com/mcp/v1";

    @Override
    public Map<String, Object> handleRequest(Map<String, Object> event, Context context) {
        LambdaLogger logger = context.getLogger();
        logger.log("Received event: " + GSON.toJson(event));

        // ── 1. Environment config ────────────────────────────────────────────
        String githubToken = System.getenv("GITHUB_TOKEN");
        if (githubToken == null || githubToken.isBlank()) {
            return error("GITHUB_TOKEN environment variable is not set");
        }

        String mcpBaseUrl = System.getenv("GITHUB_MCP_URL");
        if (mcpBaseUrl == null || mcpBaseUrl.isBlank()) {
            mcpBaseUrl = DEFAULT_MCP_URL;
        }
        mcpBaseUrl = mcpBaseUrl.replaceAll("/+$", "");

        // ── 2. Validate inputs ───────────────────────────────────────────────
        String owner  = getStr(event, "owner");
        String repo   = getStr(event, "repo");
        String method = getStr(event, "method");
        String title  = getStr(event, "title");

        if (owner == null || repo == null || method == null || title == null) {
            return error("Required fields missing: 'owner', 'repo', 'method', 'title'");
        }
        if (!method.equals("create") && !method.equals("update")) {
            return error("'method' must be 'create' or 'update'");
        }
        if (method.equals("update") && !event.containsKey("issue_number")) {
            return error("'issue_number' is required when method is 'update'");
        }

        // ── 3. Build tool arguments ──────────────────────────────────────────
        Map<String, Object> toolInput = new HashMap<>();
        toolInput.put("owner",  owner);
        toolInput.put("repo",   repo);
        toolInput.put("method", method);
        toolInput.put("title",  title);

        if (method.equals("update")) {
            toolInput.put("issue_number", event.get("issue_number"));
        }

        // ── 4. Wrap in MCP JSON-RPC 2.0 envelope ────────────────────────────
        Map<String, Object> mcpParams = new HashMap<>();
        mcpParams.put("name",      "issue_write");
        mcpParams.put("arguments", toolInput);

        Map<String, Object> jsonRpcRequest = new HashMap<>();
        jsonRpcRequest.put("jsonrpc", "2.0");
        jsonRpcRequest.put("id",      UUID.randomUUID().toString());
        jsonRpcRequest.put("method",  "tools/call");
        jsonRpcRequest.put("params",  mcpParams);

        String requestBody = GSON.toJson(jsonRpcRequest);
        logger.log("MCP request: " + requestBody);

        // ── 5. POST to MCP server ────────────────────────────────────────────
        try {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(mcpBaseUrl + "/messages"))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    .header("Authorization", "Bearer " + githubToken)
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                    .build();

            HttpResponse<String> httpResponse =
                    client.send(httpRequest, HttpResponse.BodyHandlers.ofString());

            logger.log("MCP response status: " + httpResponse.statusCode());
            logger.log("MCP response body: "   + httpResponse.body());

            if (httpResponse.statusCode() >= 200 && httpResponse.statusCode() < 300) {
                return parseMcpResponse(httpResponse.body());
            } else {
                return error("MCP server returned HTTP " + httpResponse.statusCode()
                        + ": " + httpResponse.body());
            }

        } catch (IOException | InterruptedException e) {
            logger.log("Error calling MCP server: " + e.getMessage());
            return error("Failed to call MCP server: " + e.getMessage());
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMcpResponse(String responseBody) {
        try {
            Map<String, Object> jsonRpcResponse = GSON.fromJson(responseBody, Map.class);

            if (jsonRpcResponse.containsKey("error")) {
                return error("MCP tool error: " + GSON.toJson(jsonRpcResponse.get("error")));
            }

            Object result = jsonRpcResponse.get("result");
            Map<String, Object> out = new HashMap<>();
            out.put("success", true);
            out.put("result",  result);

            if (result instanceof Map) {
                out.put("content", ((Map<?, ?>) result).get("content"));
            }
            return out;

        } catch (Exception e) {
            Map<String, Object> out = new HashMap<>();
            out.put("success",     true);
            out.put("rawResponse", responseBody);
            return out;
        }
    }

    private static String getStr(Map<String, Object> map, String key) {
        Object val = map.get(key);
        return (val instanceof String s && !s.isBlank()) ? s : null;
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> out = new HashMap<>();
        out.put("success", false);
        out.put("error",   message);
        return out;
    }
}
