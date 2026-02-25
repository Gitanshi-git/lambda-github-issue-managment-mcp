# GitHub MCP `create_issue` Lambda Function

AWS Lambda function written in Java 17 that calls the GitHub MCP server's
`create_issue` tool using the MCP JSON-RPC HTTP transport.

## Architecture

```
API Gateway / EventBridge / direct invoke
         │
         ▼
   Lambda (Java 17)
   GitHubMcpCreateIssueHandler
         │  JSON-RPC 2.0  (POST /messages)
         ▼
   GitHub MCP Server
   (api.githubcopilot.com/mcp/v1)
         │
         ▼
   GitHub REST API  →  Creates Issue
```

## Prerequisites

- Java 17+
- Maven 3.8+
- A GitHub Personal Access Token (PAT) with `repo` scope
  (or a GitHub App installation token)
- Optional: self-hosted GitHub MCP server

## Build

```bash
mvn clean package -DskipTests
```

This produces `target/github-mcp-lambda-1.0.0.jar` (fat JAR, ~10 MB).

## Deploy to AWS Lambda

### Option A — AWS Console

1. Go to **Lambda → Create function**
2. Choose **Author from scratch**
3. Runtime: **Java 17**
4. Upload the JAR from `target/github-mcp-lambda-1.0.0.jar`
5. Handler: `com.example.GitHubMcpCreateIssueHandler::handleRequest`
6. Set environment variables (see below)

### Option B — AWS CLI

```bash
# Create the function
aws lambda create-function \
  --function-name github-mcp-create-issue \
  --runtime java17 \
  --handler com.example.GitHubMcpCreateIssueHandler::handleRequest \
  --role arn:aws:iam::<ACCOUNT_ID>:role/<LAMBDA_ROLE> \
  --zip-file fileb://target/github-mcp-lambda-1.0.0.jar \
  --timeout 30 \
  --memory-size 512 \
  --environment "Variables={GITHUB_TOKEN=ghp_xxxx,GITHUB_MCP_URL=https://api.githubcopilot.com/mcp/v1}"

# Update code (subsequent deploys)
aws lambda update-function-code \
  --function-name github-mcp-create-issue \
  --zip-file fileb://target/github-mcp-lambda-1.0.0.jar
```

### Option C — Terraform (snippet)

```hcl
resource "aws_lambda_function" "github_mcp" {
  function_name = "github-mcp-create-issue"
  filename      = "target/github-mcp-lambda-1.0.0.jar"
  handler       = "com.example.GitHubMcpCreateIssueHandler::handleRequest"
  runtime       = "java17"
  role          = aws_iam_role.lambda_exec.arn
  timeout       = 30
  memory_size   = 512

  environment {
    variables = {
      GITHUB_TOKEN    = var.github_token
      GITHUB_MCP_URL  = "https://api.githubcopilot.com/mcp/v1"
    }
  }
}
```

## Environment Variables

| Variable        | Required | Description |
|-----------------|----------|-------------|
| `GITHUB_TOKEN`  | ✅        | GitHub PAT or App token with `repo` scope |
| `GITHUB_MCP_URL`| ❌        | MCP server base URL (defaults to `https://api.githubcopilot.com/mcp/v1`) |

> **Security tip**: Store `GITHUB_TOKEN` in AWS Secrets Manager or SSM Parameter
> Store and retrieve it at runtime rather than baking it into environment variables.

## Invocation Payload

```json
{
  "owner":     "my-org",
  "repo":      "my-repo",
  "title":     "Bug: something broke",
  "body":      "## Description\nDetailed description here...",
  "labels":    ["bug", "priority-high"],
  "assignees": ["my-username"]
}
```

Only `owner`, `repo`, and `title` are required.

## Example AWS CLI Invocation

```bash
aws lambda invoke \
  --function-name github-mcp-create-issue \
  --payload '{"owner":"my-org","repo":"my-repo","title":"Test issue from Lambda","body":"Created via MCP!","labels":["test"]}' \
  --cli-binary-format raw-in-base64-out \
  response.json

cat response.json
```

## Example Success Response

```json
{
  "success": true,
  "result": {
    "content": [
      {
        "type": "text",
        "text": "Created issue #42: Test issue from Lambda\nhttps://github.com/my-org/my-repo/issues/42"
      }
    ]
  }
}
```

## MCP Protocol Notes

The function uses the **MCP Streamable HTTP transport** (2024-11-05 spec):
- Sends JSON-RPC 2.0 messages via `POST /messages`
- Accepts `application/json` or `text/event-stream` responses
- Includes `Authorization: Bearer <token>` header

If your MCP server requires the full initialize handshake, use `McpSessionHelper`
included in the project:

```java
McpSessionHelper mcp = new McpSessionHelper(mcpBaseUrl, githubToken);
String sessionId = mcp.initialize();
String result = mcp.callTool("create_issue", toolArgs, sessionId);
```

## GitHub MCP Server Options

| Option | URL | Notes |
|--------|-----|-------|
| GitHub Copilot hosted | `https://api.githubcopilot.com/mcp/v1` | Requires Copilot subscription |
| Self-hosted Docker | `http://localhost:8080` | `docker run -p 8080:8080 ghcr.io/github/github-mcp-server` |
| GitHub Marketplace | Various | Check GitHub Marketplace for hosted options |
