package in.shivambhardwaj.margapi.gateway.service;

import in.shivambhardwaj.margapi.gateway.dto.responseDto.GatewayRoute;
import in.shivambhardwaj.margapi.gateway.exception.GatewayPolicyException;
import in.shivambhardwaj.margapi.gateway.model.IdempotencyDecision;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private ObjectMapper objectMapper;
    private IdempotencyService idempotencyService;
    private GatewayRoute route;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        idempotencyService = new IdempotencyService(redisTemplate, objectMapper, 86400, 30);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        route = new GatewayRoute();
        route.setOrganizationId(10L);
        route.setRouteId("orders-create");
        route.setIdempotencyEnabled(true);
    }

    @Test
    void proceedsWhenDisabledNonPostOrMissingKey() {
        assertThat(idempotencyService.checkAndAcquire(
                route, null, "POST", "/acme/orders", null, "{}".getBytes(StandardCharsets.UTF_8)).getState())
                .isEqualTo(IdempotencyDecision.State.PROCEED);

        assertThat(idempotencyService.checkAndAcquire(
                route, "k1", "GET", "/acme/orders", null, new byte[0]).getState())
                .isEqualTo(IdempotencyDecision.State.PROCEED);

        route.setIdempotencyEnabled(false);
        assertThat(idempotencyService.checkAndAcquire(
                route, "k1", "POST", "/acme/orders", null, "{}".getBytes(StandardCharsets.UTF_8)).getState())
                .isEqualTo(IdempotencyDecision.State.PROCEED);
    }

    @Test
    void acquiresLockOnFirstRequestAndCachesCompletedResponse() {
        byte[] requestBody = "{\"item\":\"book\"}".getBytes(StandardCharsets.UTF_8);
        when(valueOperations.setIfAbsent(anyString(), anyString(), eq(Duration.ofSeconds(30))))
                .thenReturn(true);

        IdempotencyDecision decision = idempotencyService.checkAndAcquire(
                route, "key-123", "POST", "/acme/orders", null, requestBody);

        assertThat(decision.getState()).isEqualTo(IdempotencyDecision.State.ACQUIRED);
        assertThat(decision.getRedisKey()).startsWith("gateway:idempotency:10:orders-create:");
        assertThat(decision.getRedisKey()).doesNotContain("key-123");

        HttpHeaders headers = new HttpHeaders();
        headers.set("Content-Type", "application/json");
        headers.set("Transfer-Encoding", "chunked");
        byte[] responseBody = "{\"id\":1}".getBytes(StandardCharsets.UTF_8);

        idempotencyService.complete(decision, 201, headers, responseBody);

        ArgumentCaptor<String> valueCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOperations).set(eq(decision.getRedisKey()), valueCaptor.capture(), eq(Duration.ofSeconds(86400)));
        IdempotencyService.IdempotencyRecord stored =
                objectMapper.readValue(valueCaptor.getValue(), IdempotencyService.IdempotencyRecord.class);
        assertThat(stored.isInProgress()).isFalse();
        assertThat(stored.getStatusCode()).isEqualTo(201);
        assertThat(stored.getHeaders()).containsKey("Content-Type");
        assertThat(stored.getHeaders()).doesNotContainKey("Transfer-Encoding");
    }

    @Test
    void replaysCompletedResponseForMatchingPayload() {
        byte[] requestBody = "{\"item\":\"book\"}".getBytes(StandardCharsets.UTF_8);
        when(valueOperations.setIfAbsent(anyString(), anyString(), eq(Duration.ofSeconds(30))))
                .thenReturn(true);
        IdempotencyDecision acquired = idempotencyService.checkAndAcquire(
                route, "key-replay", "POST", "/acme/orders", null, requestBody);
        String matchingHash = acquired.getRequestHash();

        String storedJson = objectMapper.writeValueAsString(
                new IdempotencyService.IdempotencyRecord(false, matchingHash, 201,
                        java.util.Map.of("Content-Type", java.util.List.of("application/json")),
                        java.util.Base64.getEncoder().encodeToString("{\"id\":1}".getBytes(StandardCharsets.UTF_8))));

        when(valueOperations.setIfAbsent(anyString(), anyString(), eq(Duration.ofSeconds(30))))
                .thenReturn(false);
        when(valueOperations.get(acquired.getRedisKey())).thenReturn(storedJson);

        IdempotencyDecision replay = idempotencyService.checkAndAcquire(
                route, "key-replay", "POST", "/acme/orders", null, requestBody);

        assertThat(replay.getState()).isEqualTo(IdempotencyDecision.State.REPLAY);
        assertThat(replay.getCachedStatusCode()).isEqualTo(201);
        assertThat(new String(replay.getCachedBody(), StandardCharsets.UTF_8)).isEqualTo("{\"id\":1}");
    }

    @Test
    void rejectsPayloadMismatchAndReturnsInProgressWhenLocked() {
        byte[] firstBody = "{\"a\":1}".getBytes(StandardCharsets.UTF_8);
        byte[] otherBody = "{\"a\":2}".getBytes(StandardCharsets.UTF_8);
        when(valueOperations.setIfAbsent(anyString(), anyString(), eq(Duration.ofSeconds(30))))
                .thenReturn(true);
        IdempotencyDecision first = idempotencyService.checkAndAcquire(
                route, "key-conflict", "POST", "/acme/orders", null, firstBody);

        String inProgressJson = objectMapper.writeValueAsString(
                new IdempotencyService.IdempotencyRecord(true, first.getRequestHash(), 0, null, null));

        when(valueOperations.setIfAbsent(anyString(), anyString(), eq(Duration.ofSeconds(30))))
                .thenReturn(false);
        when(valueOperations.get(first.getRedisKey())).thenReturn(inProgressJson);

        assertThat(idempotencyService.checkAndAcquire(
                route, "key-conflict", "POST", "/acme/orders", null, firstBody).getState())
                .isEqualTo(IdempotencyDecision.State.IN_PROGRESS);

        assertThatThrownBy(() -> idempotencyService.checkAndAcquire(
                route, "key-conflict", "POST", "/acme/orders", null, otherBody))
                .isInstanceOf(GatewayPolicyException.class)
                .extracting(error -> ((GatewayPolicyException) error).getStatus())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void releasesLockOnServerErrorAndFailsClosedOnRedisFailure() {
        when(valueOperations.setIfAbsent(anyString(), anyString(), eq(Duration.ofSeconds(30))))
                .thenReturn(true);
        IdempotencyDecision acquired = idempotencyService.checkAndAcquire(
                route, "key-500", "POST", "/acme/orders", null, "{}".getBytes(StandardCharsets.UTF_8));

        idempotencyService.complete(acquired, 502, new HttpHeaders(), new byte[0]);
        verify(redisTemplate).delete(acquired.getRedisKey());
        verify(valueOperations, never()).set(eq(acquired.getRedisKey()), anyString(), eq(Duration.ofSeconds(86400)));

        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RuntimeException("redis down"));
        assertThatThrownBy(() -> idempotencyService.checkAndAcquire(
                route, "key-down", "POST", "/acme/orders", null, "{}".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(GatewayPolicyException.class)
                .satisfies(error -> {
                    GatewayPolicyException policy = (GatewayPolicyException) error;
                    assertThat(policy.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(policy.getOutcome()).isEqualTo("POLICY_UNAVAILABLE");
                });
    }
}
