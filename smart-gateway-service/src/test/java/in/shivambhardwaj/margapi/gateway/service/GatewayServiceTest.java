package in.shivambhardwaj.margapi.gateway.service;

import in.shivambhardwaj.margapi.gateway.dto.event.GatewayAccessEvent;
import in.shivambhardwaj.margapi.gateway.dto.responseDto.GatewayRoute;
import in.shivambhardwaj.margapi.gateway.event.AccessEventPublisher;
import in.shivambhardwaj.margapi.gateway.exception.GatewayPolicyException;
import in.shivambhardwaj.margapi.gateway.model.CompiledRoute;
import in.shivambhardwaj.margapi.gateway.model.IdempotencyDecision;
import in.shivambhardwaj.margapi.gateway.model.RateLimitResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.util.pattern.PathPatternParser;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GatewayServiceTest {

    @Mock
    private RouteRegistry routeRegistry;

    @Mock
    private RateLimitService rateLimitService;

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private UpstreamProxyService upstreamProxyService;

    @Mock
    private AccessEventPublisher accessEventPublisher;

    private GatewayService gatewayService;
    private CompiledRoute compiledRoute;
    private GatewayRoute route;

    @BeforeEach
    void setUp() {
        gatewayService = new GatewayService(
                routeRegistry,
                new ObjectMapper(),
                rateLimitService,
                idempotencyService,
                upstreamProxyService,
                accessEventPublisher
        );

        route = new GatewayRoute();
        route.setOrganizationId(7L);
        route.setRouteId("orders-api");
        route.setName("Orders API");
        route.setPathPattern("/acme/orders/**");
        route.setTargetBaseUrl("http://orders.internal:8085");
        route.setTargetPathPrefix("/v1/orders");
        route.setResponseTimeoutMs(3000);
        route.setAllowedMethods(Set.of("GET", "POST"));
        route.setIdempotencyEnabled(true);

        compiledRoute = new CompiledRoute(
                route,
                new PathPatternParser().parse("/acme/orders/**"),
                "/acme/orders"
        );
    }

    @Test
    void returnsNotFoundAndPublishesAccessEventWhenNoRouteMatches() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/missing");
        request.addHeader("X-Correlation-ID", "corr-404");
        when(routeRegistry.find("/missing")).thenReturn(Optional.empty());

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isEqualTo("corr-404");
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).contains("No active route matches");
        assertPublishedEvent("ROUTE_NOT_FOUND", 404, false, false);
    }

    @Test
    void returnsMethodNotAllowedWithAllowHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest("DELETE", "/acme/orders/1");
        when(routeRegistry.find("/acme/orders/1")).thenReturn(Optional.of(compiledRoute));

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getHeaders().getFirst(HttpHeaders.ALLOW)).isNotBlank();
        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isNotBlank();
        assertPublishedEvent("METHOD_NOT_ALLOWED", 405, false, false);
    }

    @Test
    void returnsTooManyRequestsWithRateLimitHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/acme/orders/1");
        request.setRemoteAddr("127.0.0.1");
        when(routeRegistry.find("/acme/orders/1")).thenReturn(Optional.of(compiledRoute));
        when(rateLimitService.check(route, "127.0.0.1"))
                .thenReturn(new RateLimitResult(false, 10, 0, 45));

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getFirst("X-RateLimit-Limit")).isEqualTo("10");
        assertThat(response.getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("45");
        assertPublishedEvent("RATE_LIMITED", 429, true, false);
    }

    @Test
    void forwardsRequestAndPreservesResponseHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/acme/orders/42");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Correlation-ID", "corr-ok");
        when(routeRegistry.find("/acme/orders/42")).thenReturn(Optional.of(compiledRoute));
        when(rateLimitService.check(route, "127.0.0.1"))
                .thenReturn(new RateLimitResult(true, 100, 99, 60));

        HttpHeaders upstreamHeaders = new HttpHeaders();
        upstreamHeaders.set("Content-Type", "application/json");
        upstreamHeaders.set("X-RateLimit-Limit", "100");
        upstreamHeaders.set("X-RateLimit-Remaining", "99");
        upstreamHeaders.set("X-Correlation-ID", "corr-ok");
        ResponseEntity<byte[]> upstream = ResponseEntity.ok()
                .headers(upstreamHeaders)
                .body("{\"id\":42}".getBytes(StandardCharsets.UTF_8));
        when(upstreamProxyService.forward(eq(compiledRoute), eq(request), any(byte[].class),
                eq("corr-ok"), any(HttpHeaders.class))).thenReturn(upstream);

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"id\":42}");
        assertThat(response.getHeaders().getFirst("X-RateLimit-Limit")).isEqualTo("100");
        assertThat(response.getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("99");
        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isEqualTo("corr-ok");
        assertPublishedEvent("SUCCESS", 200, false, false);
    }

    @Test
    void replaysCompletedIdempotentPostWithoutCallingUpstream() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/acme/orders");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("Idempotency-Key", "idem-1");
        request.addHeader("X-Correlation-ID", "corr-replay");
        request.setContent("{\"item\":\"book\"}".getBytes(StandardCharsets.UTF_8));

        when(routeRegistry.find("/acme/orders")).thenReturn(Optional.of(compiledRoute));
        when(rateLimitService.check(route, "127.0.0.1"))
                .thenReturn(new RateLimitResult(true, 100, 98, 60));
        when(idempotencyService.checkAndAcquire(eq(route), eq("idem-1"), eq("POST"),
                eq("/acme/orders"), eq(null), any(byte[].class)))
                .thenReturn(IdempotencyDecision.replay(
                        "key", "hash", 201,
                        Map.of("Content-Type", java.util.List.of("application/json")),
                        "{\"id\":9}".getBytes(StandardCharsets.UTF_8)));

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getHeaders().getFirst("X-Idempotent-Replay")).isEqualTo("true");
        assertThat(response.getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("98");
        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isEqualTo("corr-replay");
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"id\":9}");
        verify(upstreamProxyService, never()).forward(any(), any(), any(), any(), any());
        assertPublishedEvent("IDEMPOTENT_REPLAY", 201, false, true);
    }

    @Test
    void releasesIdempotencyLockAndFormatsGatewayErrorOnUpstreamTimeout() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/acme/orders");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("Idempotency-Key", "idem-timeout");
        request.addHeader("X-Correlation-ID", "corr-504");
        request.setContent("{\"item\":\"book\"}".getBytes(StandardCharsets.UTF_8));

        IdempotencyDecision acquired = IdempotencyDecision.acquired("redis-key", "hash");
        when(routeRegistry.find("/acme/orders")).thenReturn(Optional.of(compiledRoute));
        when(rateLimitService.check(route, "127.0.0.1"))
                .thenReturn(new RateLimitResult(true, 100, 97, 60));
        when(idempotencyService.checkAndAcquire(eq(route), eq("idem-timeout"), eq("POST"),
                eq("/acme/orders"), eq(null), any(byte[].class)))
                .thenReturn(acquired);
        when(upstreamProxyService.forward(eq(compiledRoute), eq(request), any(byte[].class),
                eq("corr-504"), any(HttpHeaders.class)))
                .thenThrow(new GatewayPolicyException(HttpStatus.GATEWAY_TIMEOUT,
                        "Upstream service timed out", "TARGET_TIMEOUT"));

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(response.getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("97");
        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isEqualTo("corr-504");
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8))
                .contains("\"status\":504")
                .contains("Upstream service timed out");
        verify(idempotencyService).release(acquired);
        assertPublishedEvent("TARGET_TIMEOUT", 504, false, false);
    }

    @Test
    void returnsUpstreamResponseWhenIdempotencyCacheWriteFailsAfterForward() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/acme/orders");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("Idempotency-Key", "idem-cache-fail");
        request.setContent("{\"item\":\"book\"}".getBytes(StandardCharsets.UTF_8));

        IdempotencyDecision acquired = IdempotencyDecision.acquired("redis-key", "hash");
        when(routeRegistry.find("/acme/orders")).thenReturn(Optional.of(compiledRoute));
        when(rateLimitService.check(route, "127.0.0.1"))
                .thenReturn(new RateLimitResult(true, 100, 96, 60));
        when(idempotencyService.checkAndAcquire(eq(route), eq("idem-cache-fail"), eq("POST"),
                eq("/acme/orders"), eq(null), any(byte[].class)))
                .thenReturn(acquired);
        when(upstreamProxyService.forward(eq(compiledRoute), eq(request), any(byte[].class),
                any(), any(HttpHeaders.class)))
                .thenReturn(ResponseEntity.status(HttpStatus.CREATED)
                        .body("{\"id\":10}".getBytes(StandardCharsets.UTF_8)));
        doThrow(new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,
                "Idempotency store is temporarily unavailable", "POLICY_UNAVAILABLE"))
                .when(idempotencyService).complete(eq(acquired), eq(201), any(), any());

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"id\":10}");
        assertPublishedEvent("SUCCESS", 201, false, false);
    }

    private void assertPublishedEvent(String expectedOutcome,
                                      int expectedStatus,
                                      boolean expectedRateLimited,
                                      boolean expectedReplay) {
        ArgumentCaptor<GatewayAccessEvent> captor = ArgumentCaptor.forClass(GatewayAccessEvent.class);
        verify(accessEventPublisher).publish(captor.capture());
        GatewayAccessEvent event = captor.getValue();
        assertThat(event.getOutcome()).isEqualTo(expectedOutcome);
        assertThat(event.getStatusCode()).isEqualTo(expectedStatus);
        assertThat(event.isRateLimited()).isEqualTo(expectedRateLimited);
        assertThat(event.isIdempotentReplay()).isEqualTo(expectedReplay);
    }
}
