package in.shivambhardwaj.margapi.gateway.service;

import in.shivambhardwaj.margapi.gateway.dto.event.GatewayAccessEvent;
import in.shivambhardwaj.margapi.gateway.dto.responseDto.GatewayErrorResponse;
import in.shivambhardwaj.margapi.gateway.dto.responseDto.GatewayRoute;
import in.shivambhardwaj.margapi.gateway.event.AccessEventPublisher;
import in.shivambhardwaj.margapi.gateway.exception.GatewayPolicyException;
import in.shivambhardwaj.margapi.gateway.model.CompiledRoute;
import in.shivambhardwaj.margapi.gateway.model.IdempotencyDecision;
import in.shivambhardwaj.margapi.gateway.model.RateLimitResult;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Service
public class GatewayService {

    private static final Logger log = LoggerFactory.getLogger(GatewayService.class);

    private final RouteRegistry routeRegistry;
    private final ObjectMapper objectMapper;
    private final RateLimitService rateLimitService;
    private final IdempotencyService idempotencyService;
    private final UpstreamProxyService upstreamProxyService;
    private final AccessEventPublisher accessEventPublisher;

    public GatewayService(RouteRegistry routeRegistry,
                          ObjectMapper objectMapper,
                          RateLimitService rateLimitService,
                          IdempotencyService idempotencyService,
                          UpstreamProxyService upstreamProxyService,
                          AccessEventPublisher accessEventPublisher) {
        this.routeRegistry = routeRegistry;
        this.objectMapper = objectMapper;
        this.rateLimitService = rateLimitService;
        this.idempotencyService = idempotencyService;
        this.upstreamProxyService = upstreamProxyService;
        this.accessEventPublisher = accessEventPublisher;
    }

    public ResponseEntity<byte[]> handle(HttpServletRequest request) {
        long startedAt = System.nanoTime();

        String outcome = "TARGET_ERROR";
        int statusCode = HttpStatus.INTERNAL_SERVER_ERROR.value();
        boolean rateLimited = false;
        boolean idempotentReplay = false;
        HttpHeaders policyHeaders = new HttpHeaders();
        GatewayRoute route = null;
        IdempotencyDecision idempotencyDecision = null;

        String correlationId = correlationId(request);

        try {
            Optional<CompiledRoute> matchedRoute = routeRegistry.find(request.getRequestURI());

            if (!matchedRoute.isPresent()) {
                outcome = "ROUTE_NOT_FOUND";
                statusCode = HttpStatus.NOT_FOUND.value();

                return error(HttpStatus.NOT_FOUND, "No active route matches this request",
                        correlationId, null);
            }

            CompiledRoute compiledRoute = matchedRoute.get();
            route = compiledRoute.getGatewayRoute();

            if (!route.getAllowedMethods().contains(request.getMethod())) {
                outcome = "METHOD_NOT_ALLOWED";
                statusCode = HttpStatus.METHOD_NOT_ALLOWED.value();

                HttpHeaders headers = new HttpHeaders();
                headers.set(HttpHeaders.ALLOW, String.join(", ", route.getAllowedMethods()));

                return error(HttpStatus.METHOD_NOT_ALLOWED, "HTTP method is not allowed for this route",
                        correlationId, headers);
            }

            // Checking Rate Limiting
            RateLimitResult rateLimit = rateLimitService.check(route, request.getRemoteAddr());

            policyHeaders = rateLimitHeaders(rateLimit);

            if (!rateLimit.isAllowed()) {
                rateLimited = true;
                outcome = "RATE_LIMITED";
                statusCode = HttpStatus.TOO_MANY_REQUESTS.value();

                policyHeaders.set(HttpHeaders.RETRY_AFTER,
                        String.valueOf(rateLimit.getRetryAfterSeconds()));

                return error(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded",
                        correlationId, policyHeaders);
            }

            byte[] requestBody = readRequestBody(request);

            // Idempotency Check
            if (route.isIdempotencyEnabled() && "POST".equals(request.getMethod())) {
                idempotencyDecision = idempotencyService.checkAndAcquire(
                        route,
                        request.getHeader(IdempotencyService.IDEMPOTENCY_KEY_HEADER),
                        request.getMethod(),
                        request.getRequestURI(),
                        request.getQueryString(),
                        requestBody
                );

                if (idempotencyDecision.getState() == IdempotencyDecision.State.REPLAY) {
                    idempotentReplay = true;
                    outcome = "IDEMPOTENT_REPLAY";
                    statusCode = idempotencyDecision.getCachedStatusCode();

                    HttpHeaders replayHeaders = buildReplayHeaders(
                            idempotencyDecision.getCachedHeaders(), policyHeaders, correlationId);
                    return ResponseEntity.status(statusCode)
                            .headers(replayHeaders)
                            .body(idempotencyDecision.getCachedBody());
                }

                if (idempotencyDecision.getState() == IdempotencyDecision.State.IN_PROGRESS) {
                    outcome = "IDEMPOTENCY_CONFLICT";
                    statusCode = HttpStatus.CONFLICT.value();

                    return error(HttpStatus.CONFLICT,
                            "A request with this Idempotency-Key is already in progress",
                            correlationId, policyHeaders);
                }
            }

            ResponseEntity<byte[]> upstreamResponse = upstreamProxyService.forward(
                    compiledRoute, request, requestBody, correlationId, policyHeaders);

            statusCode = upstreamResponse.getStatusCode().value();
            outcome = statusCode < 400
                    ? "SUCCESS"
                    : (statusCode < 500 ? "TARGET_CLIENT_ERROR" : "TARGET_ERROR");

            if (idempotencyDecision != null
                    && idempotencyDecision.getState() == IdempotencyDecision.State.ACQUIRED) {
                try {
                    idempotencyService.complete(
                            idempotencyDecision,
                            statusCode,
                            upstreamResponse.getHeaders(),
                            upstreamResponse.getBody()
                    );
                } catch (Exception exception) {
                    log.warn("Failed to persist idempotency response for route {} (correlationId={})",
                            route.getRouteId(), correlationId, exception);
                }
            }

            return upstreamResponse;
        } catch (GatewayPolicyException exception) {
            releaseIdempotencyIfAcquired(idempotencyDecision);
            outcome = exception.getOutcome();
            statusCode = exception.getStatus().value();

            return error(exception.getStatus(), exception.getMessage(), correlationId, policyHeaders);
        } catch (Exception exception) {
            releaseIdempotencyIfAcquired(idempotencyDecision);
            outcome = "TARGET_ERROR";
            statusCode = HttpStatus.BAD_GATEWAY.value();
            log.error("Unexpected error while proxying request (correlationId={})", correlationId, exception);

            return error(HttpStatus.BAD_GATEWAY, "Upstream request failed", correlationId, policyHeaders);
        } finally {
            long latencyMs = Math.max((System.nanoTime() - startedAt) / 1_000_000L, 0L);
            GatewayAccessEvent event = new GatewayAccessEvent(
                    UUID.randomUUID().toString(),
                    route == null ? null : route.getOrganizationId(),
                    route == null ? null : route.getRouteId(),
                    route == null ? null : route.getName(),
                    request.getMethod(),
                    request.getRequestURI(),
                    statusCode,
                    outcome,
                    rateLimited,
                    idempotentReplay,
                    latencyMs,
                    request.getRemoteAddr(),
                    correlationId,
                    Instant.now()
            );
            accessEventPublisher.publish(event);
        }
    }

    private byte[] readRequestBody(HttpServletRequest request) {
        try {
            return request.getInputStream().readAllBytes();
        } catch (IOException exception) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "Failed to read request body", "INVALID_REQUEST");
        }
    }

    private HttpHeaders buildReplayHeaders(HttpHeaders cachedHeaders,
                                           HttpHeaders policyHeaders,
                                           String correlationId) {
        HttpHeaders headers = new HttpHeaders();
        if (cachedHeaders != null) {
            cachedHeaders.forEach((name, values) -> {
                if (name != null && values != null && !HeaderRuleProcessor.isHopByHop(name)) {
                    headers.addAll(name, values);
                }
            });
        }
        if (policyHeaders != null) {
            policyHeaders.forEach((name, values) -> {
                if (name != null && values != null && !HeaderRuleProcessor.isHopByHop(name)) {
                    headers.put(name, values);
                }
            });
        }
        headers.set(HeaderRuleProcessor.CORRELATION_ID_HEADER, correlationId);
        headers.set("X-Idempotent-Replay", "true");
        return headers;
    }

    private void releaseIdempotencyIfAcquired(IdempotencyDecision decision) {
        if (decision != null && decision.getState() == IdempotencyDecision.State.ACQUIRED) {
            idempotencyService.release(decision);
        }
    }

    private String correlationId(HttpServletRequest request) {
        String correlationId = request.getHeader("X-Correlation-ID");

        if (correlationId == null || correlationId.trim().isEmpty()) {
            return UUID.randomUUID().toString();
        }
        return correlationId;
    }

    private HttpHeaders rateLimitHeaders(RateLimitResult result) {
        HttpHeaders headers = new HttpHeaders();
        if (result.getLimit() > 0) {
            headers.set("X-RateLimit-Limit", String.valueOf(result.getLimit()));
            headers.set("X-RateLimit-Remaining", String.valueOf(result.getRemaining()));
        }
        return headers;
    }

    private ResponseEntity<byte[]> error(HttpStatus status,
                                         String message,
                                         String correlationId,
                                         HttpHeaders additionalHeaders) {

        GatewayErrorResponse response = new GatewayErrorResponse(status.value(), message,
                correlationId, LocalDateTime.now());

        HttpHeaders headers = new HttpHeaders();
        if (additionalHeaders != null) {
            headers.putAll(additionalHeaders);
        }

        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Correlation-ID", correlationId);

        return ResponseEntity.status(status).headers(headers)
                .body(objectMapper.writeValueAsString(response).getBytes(StandardCharsets.UTF_8));
    }
}
