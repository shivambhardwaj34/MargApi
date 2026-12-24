package in.shivambhardwaj.margapi.gateway.service;

import in.shivambhardwaj.margapi.gateway.dto.responseDto.GatewayRoute;
import in.shivambhardwaj.margapi.gateway.exception.GatewayPolicyException;
import in.shivambhardwaj.margapi.gateway.model.CompiledRoute;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

@Service
public class UpstreamProxyService {

    private static final int DEFAULT_TIMEOUT_MS = 10_000;

    private final HttpClient httpClient;
    private final HeaderRuleProcessor headerRuleProcessor;

    @Autowired
    public UpstreamProxyService(HeaderRuleProcessor headerRuleProcessor) {
        this(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build(), headerRuleProcessor);
    }

    public UpstreamProxyService(HttpClient httpClient, HeaderRuleProcessor headerRuleProcessor) {
        this.httpClient = httpClient;
        this.headerRuleProcessor = headerRuleProcessor;
    }

    public ResponseEntity<byte[]> forward(CompiledRoute compiledRoute,
                                          HttpServletRequest request,
                                          byte[] requestBody,
                                          String correlationId,
                                          HttpHeaders policyHeaders) {
        GatewayRoute route = compiledRoute.getGatewayRoute();
        URI targetUri = resolveTargetUri(compiledRoute, request.getRequestURI(), request.getQueryString());

        HttpHeaders outboundHeaders = headerRuleProcessor.applyRequestHeaders(
                request, route.getHeaderRules(), correlationId);

        int timeoutMs = route.getResponseTimeoutMs() == null || route.getResponseTimeoutMs() <= 0
                ? DEFAULT_TIMEOUT_MS
                : route.getResponseTimeoutMs();

        HttpRequest.BodyPublisher bodyPublisher = requestBody == null || requestBody.length == 0
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(requestBody);

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(targetUri)
                .timeout(Duration.ofMillis(timeoutMs))
                .method(request.getMethod(), bodyPublisher);

        outboundHeaders.forEach((name, values) -> {
            if (values != null && !HeaderRuleProcessor.isHopByHop(name)) {
                for (String value : values) {
                    requestBuilder.header(name, value);
                }
            }
        });

        try {
            HttpResponse<byte[]> upstreamResponse =
                    httpClient.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofByteArray());

            HttpHeaders responseHeaders = headerRuleProcessor.applyResponseHeaders(
                    upstreamResponse.headers().map(),
                    route.getHeaderRules(),
                    policyHeaders,
                    correlationId
            );

            byte[] responseBody = upstreamResponse.body() == null ? new byte[0] : upstreamResponse.body();
            return ResponseEntity.status(upstreamResponse.statusCode())
                    .headers(responseHeaders)
                    .body(responseBody);
        } catch (HttpTimeoutException exception) {
            throw new GatewayPolicyException(HttpStatus.GATEWAY_TIMEOUT,
                    "Upstream service timed out", "TARGET_TIMEOUT");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new GatewayPolicyException(HttpStatus.BAD_GATEWAY,
                    "Upstream request was interrupted", "TARGET_ERROR");
        } catch (IOException exception) {
            throw new GatewayPolicyException(HttpStatus.BAD_GATEWAY,
                    "Upstream service could not be reached", "TARGET_ERROR");
        }
    }

    public URI resolveTargetUri(CompiledRoute compiledRoute, String requestPath, String queryString) {
        GatewayRoute route = compiledRoute.getGatewayRoute();
        URI baseUri;
        try {
            baseUri = URI.create(route.getTargetBaseUrl());
        } catch (IllegalArgumentException exception) {
            throw new GatewayPolicyException(HttpStatus.BAD_GATEWAY,
                    "Route targetBaseUrl is invalid", "TARGET_ERROR");
        }

        if ((!"http".equalsIgnoreCase(baseUri.getScheme()) && !"https".equalsIgnoreCase(baseUri.getScheme()))
                || baseUri.getHost() == null || baseUri.getHost().isBlank()) {
            throw new GatewayPolicyException(HttpStatus.BAD_GATEWAY,
                    "Route targetBaseUrl must be a valid HTTP or HTTPS URL", "TARGET_ERROR");
        }

        String safeRequestPath = requestPath == null ? "/" : requestPath;
        String suffix = extractSuffix(compiledRoute.getSourcePathPrefix(), safeRequestPath);
        if (containsTraversalSegment(suffix)) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "Invalid request path", "INVALID_REQUEST");
        }

        String prefixPath = joinPaths(baseUri.getRawPath(), route.getTargetPathPrefix(), "");
        String targetPath = joinPaths(prefixPath, suffix, "");
        StringBuilder uriText = new StringBuilder();
        uriText.append(baseUri.getScheme()).append("://").append(baseUri.getRawAuthority()).append(targetPath);
        if (queryString != null && !queryString.isEmpty()) {
            uriText.append('?').append(queryString);
        }

        URI resolved;
        try {
            resolved = URI.create(uriText.toString()).normalize();
        } catch (IllegalArgumentException exception) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "Invalid request path", "INVALID_REQUEST");
        }
        String resolvedPath = resolved.getRawPath();
        boolean prefixMatched = "/".equals(prefixPath)
                || resolvedPath.equals(prefixPath)
                || resolvedPath.startsWith(prefixPath + "/");
        if (!baseUri.getScheme().equalsIgnoreCase(resolved.getScheme())
                || !baseUri.getHost().equalsIgnoreCase(resolved.getHost())
                || baseUri.getPort() != resolved.getPort()
                || !prefixMatched) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "Resolved target URI violates route prefix", "INVALID_REQUEST");
        }
        return resolved;
    }

    private String extractSuffix(String sourcePrefix, String requestPath) {
        if (sourcePrefix == null || sourcePrefix.isBlank() || sourcePrefix.contains("{")) {
            return requestPath;
        }
        String normalizedSource = sourcePrefix.endsWith("/") && sourcePrefix.length() > 1
                ? sourcePrefix.substring(0, sourcePrefix.length() - 1)
                : sourcePrefix;
        if (requestPath.equals(normalizedSource)) {
            return "";
        }
        if (requestPath.startsWith(normalizedSource + "/")) {
            return requestPath.substring(normalizedSource.length());
        }
        return requestPath;
    }

    private boolean containsTraversalSegment(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        String decoded;
        try {
            decoded = URLDecoder.decode(path, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "Invalid request path encoding", "INVALID_REQUEST");
        }
        return hasDotDotSegment(path) || hasDotDotSegment(decoded);
    }

    private boolean hasDotDotSegment(String path) {
        String[] segments = path.split("/");
        for (String segment : segments) {
            if ("..".equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private String joinPaths(String first, String second, String third) {
        StringBuilder result = new StringBuilder();
        appendSegment(result, first);
        appendSegment(result, second);
        appendSegment(result, third);
        if (result.isEmpty()) {
            return "/";
        }
        return result.toString();
    }

    private void appendSegment(StringBuilder target, String rawSegment) {
        if (rawSegment == null || rawSegment.isEmpty() || "/".equals(rawSegment)) {
            return;
        }
        String segment = rawSegment.startsWith("/") ? rawSegment : "/" + rawSegment;
        if (target.length() > 0 && target.charAt(target.length() - 1) == '/') {
            target.deleteCharAt(target.length() - 1);
        }
        if (segment.endsWith("/") && segment.length() > 1) {
            segment = segment.substring(0, segment.length() - 1);
        }
        target.append(segment);
    }
}
