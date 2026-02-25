#!/bin/bash
# build-and-package.sh
# Run this script locally to build the Lambda JAR and prepare it for upload.
#
# Requirements:
#   - Java 17+
#   - Maven 3.8+

set -e

echo "==> Building GitHub MCP Lambda function..."
mvn clean package -DskipTests

JAR="target/github-mcp-lambda-1.0.0.jar"

echo ""
echo "✅ Build successful!"
echo ""
echo "JAR location : $JAR"
echo "JAR size     : $(du -sh $JAR | cut -f1)"
echo ""
echo "==> Ready to deploy to AWS Lambda"
echo ""
echo "Quick deploy via AWS CLI:"
echo "  aws lambda create-function \\"
echo "    --function-name github-mcp-create-issue \\"
echo "    --runtime java17 \\"
echo "    --handler com.example.GitHubMcpCreateIssueHandler::handleRequest \\"
echo "    --role arn:aws:iam::<ACCOUNT_ID>:role/<LAMBDA_ROLE> \\"
echo "    --zip-file fileb://$JAR \\"
echo "    --timeout 30 \\"
echo "    --memory-size 512 \\"
echo "    --environment 'Variables={GITHUB_TOKEN=ghp_xxxx,GITHUB_MCP_URL=https://api.githubcopilot.com/mcp/v1}'"
echo ""
echo "Or update existing function:"
echo "  aws lambda update-function-code \\"
echo "    --function-name github-mcp-create-issue \\"
echo "    --zip-file fileb://$JAR"
