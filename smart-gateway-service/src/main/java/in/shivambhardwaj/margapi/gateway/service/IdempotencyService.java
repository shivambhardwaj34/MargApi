package in.shivambhardwaj.margapi.gateway.service;

import in.shivambhardwaj.margapi.gateway.dto.responseDto.GatewayRoute;
import in.shivambhardwaj.margapi.gateway.exception.GatewayPolicyException;
import in.shivambhardwaj.margapi.gateway.model.IdempotencyDecision;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class IdempotencyService {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    private static final int MAX_KEY_LENGTH = 256;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final long ttlSeconds;
    private final long lockSeconds;

    public IdempotencyService(StringRedisTemplate redisTemplate,
                              ObjectMapper objectMapper,
                              @Value("${gateway.idempotency.ttl-seconds:86400}") long ttlSeconds,
                              @Value("${gateway.idempotency.lock-seconds:30}") long lockSeconds) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.ttlSeconds = ttlSeconds;
        this.lockSeconds = lockSeconds;
    }

    public IdempotencyDecision checkAndAcquire(GatewayRoute route,
                                               String idempotencyKey,
                                               String method,
                                               String requestPath,
                                               String queryString,
                                               byte[] body) {
        if (!route.isIdempotencyEnabled() || !"POST".equalsIgnoreCase(method)) {
            return IdempotencyDecision.proceed();
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return IdempotencyDecision.proceed();
        }
        String trimmedKey = idempotencyKey.trim();
        if (trimmedKey.length() > MAX_KEY_LENGTH) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key must not exceed " + MAX_KEY_LENGTH + " characters",
                    "INVALID_REQUEST");
        }

        String redisKey = "gateway:idempotency:" + route.getOrganizationId() + ":"
                + route.getRouteId() + ":" + sha256Hex(trimmedKey.getBytes(StandardCharsets.UTF_8));
        String requestHash = fingerprintRequest(method, requestPath, queryString, body);
        IdempotencyRecord inProgress = new IdempotencyRecord(true, requestHash, 0, null, null);

        try {
            String serialized = objectMapper.writeValueAsString(inProgress);
            Boolean acquired = redisTemplate.opsForValue()
                    .setIfAbsent(redisKey, serialized, Duration.ofSeconds(lockSeconds));

            if (Boolean.TRUE.equals(acquired)) {
                return IdempotencyDecision.acquired(redisKey, requestHash);
            }

            String existingJson = redisTemplate.opsForValue().get(redisKey);
            if (existingJson == null) {
                throw unavailable();
            }

            IdempotencyRecord existing = objectMapper.readValue(existingJson, IdempotencyRecord.class);
            if (!requestHash.equals(existing.getRequestHash())) {
                throw new GatewayPolicyException(HttpStatus.CONFLICT,
                        "Idempotency-Key was already used with a different request payload",
                        "IDEMPOTENCY_CONFLICT");
            }
            if (existing.isInProgress()) {
                return IdempotencyDecision.inProgress(redisKey, requestHash);
            }

            byte[] cachedBody = existing.getBodyBase64() == null
                    ? new byte[0]
                    : Base64.getDecoder().decode(existing.getBodyBase64());
            return IdempotencyDecision.replay(redisKey, requestHash,
                    existing.getStatusCode(), existing.getHeaders(), cachedBody);
        } catch (GatewayPolicyException exception) {
            throw exception;
        } catch (Exception exception) {
            throw unavailable();
        }
    }

    public void complete(IdempotencyDecision decision,
                         int statusCode,
                         HttpHeaders headers,
                         byte[] body) {
        if (decision == null || decision.getState() != IdempotencyDecision.State.ACQUIRED) {
            return;
        }
        if (statusCode >= 500) {
            release(decision);
            return;
        }

        Map<String, List<String>> storedHeaders = new LinkedHashMap<String, List<String>>();
        if (headers != null) {
            headers.forEach((name, values) -> {
                if (name != null && values != null && !HeaderRuleProcessor.isHopByHop(name)) {
                    storedHeaders.put(name, new ArrayList<String>(values));
                }
            });
        }
        String bodyBase64 = body == null || body.length == 0
                ? ""
                : Base64.getEncoder().encodeToString(body);
        IdempotencyRecord record = new IdempotencyRecord(
                false, decision.getRequestHash(), statusCode, storedHeaders, bodyBase64);

        try {
            redisTemplate.opsForValue().set(
                    decision.getRedisKey(),
                    objectMapper.writeValueAsString(record),
                    Duration.ofSeconds(ttlSeconds)
            );
        } catch (Exception exception) {
            throw unavailable();
        }
    }

    public void release(IdempotencyDecision decision) {
        if (decision == null || decision.getState() != IdempotencyDecision.State.ACQUIRED) {
            return;
        }
        try {
            redisTemplate.delete(decision.getRedisKey());
        } catch (Exception ignored) {
            // Lock expires automatically via lockSeconds TTL.
        }
    }

    private String fingerprintRequest(String method,
                                      String requestPath,
                                      String queryString,
                                      byte[] body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(method.toUpperCase().getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            digest.update((requestPath == null ? "" : requestPath).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            digest.update((queryString == null ? "" : queryString).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            if (body != null) {
                digest.update(body);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable", exception);
        }
    }

    private String sha256Hex(byte[] input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable", exception);
        }
    }

    private GatewayPolicyException unavailable() {
        return new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,
                "Idempotency store is temporarily unavailable", "POLICY_UNAVAILABLE");
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class IdempotencyRecord {
        private boolean inProgress;
        private String requestHash;
        private int statusCode;
        private Map<String, List<String>> headers;
        private String bodyBase64;
    }
}
