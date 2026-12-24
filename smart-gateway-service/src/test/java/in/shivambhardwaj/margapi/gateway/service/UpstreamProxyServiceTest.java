package in.shivambhardwaj.margapi.gateway.service;

import in.shivambhardwaj.margapi.gateway.dto.responseDto.GatewayRoute;
import in.shivambhardwaj.margapi.gateway.exception.GatewayPolicyException;
import in.shivambhardwaj.margapi.gateway.model.CompiledRoute;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.util.pattern.PathPatternParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UpstreamProxyServiceTest {

    @Mock
    private HttpClient httpClient;

    private UpstreamProxyService proxyService;
    private CompiledRoute compiledRoute;

    @BeforeEach
    void setUp() {
        proxyService = new UpstreamProxyService(httpClient, new HeaderRuleProcessor());
        GatewayRoute route = new GatewayRoute();
        route.setTargetBaseUrl("http://orders.internal:8085/api");
        route.setTargetPathPrefix("/v1/orders");
        route.setResponseTimeoutMs(2000);
        compiledRoute = new CompiledRoute(
                route,
                new PathPatternParser().parse("/acme/orders/**"),
                "/acme/orders"
        );
    }

    @Test
    void rewritesPathAndPreservesQueryString() {
        URI target = proxyService.resolveTargetUri(compiledRoute, "/acme/orders/42", "expand=items");
        assertThat(target.toString()).isEqualTo("http://orders.internal:8085/api/v1/orders/42?expand=items");

        URI rootTarget = proxyService.resolveTargetUri(compiledRoute, "/acme/orders", null);
        assertThat(rootTarget.toString()).isEqualTo("http://orders.internal:8085/api/v1/orders");
    }

    @Test
    void rejectsPathTraversalAndInvalidEncoding() {
        assertThatThrownBy(() -> proxyService.resolveTargetUri(compiledRoute, "/acme/orders/../../admin", null))
                .isInstanceOf(GatewayPolicyException.class)
                .extracting(error -> ((GatewayPolicyException) error).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> proxyService.resolveTargetUri(compiledRoute, "/acme/orders/%2e%2e/secret", null))
                .isInstanceOf(GatewayPolicyException.class)
                .extracting(error -> ((GatewayPolicyException) error).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> proxyService.resolveTargetUri(compiledRoute, "/acme/orders/%ZZ", null))
                .isInstanceOf(GatewayPolicyException.class)
                .extracting(error -> ((GatewayPolicyException) error).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @SuppressWarnings("unchecked")
    void forwardsRequestAndMapsUpstreamResponse() throws Exception {
        HttpResponse<byte[]> upstream = mock(HttpResponse.class);
        when(upstream.statusCode()).thenReturn(200);
        when(upstream.headers()).thenReturn(java.net.http.HttpHeaders.of(
                Map.of("Content-Type", List.of("application/json")), (k, v) -> true));
        when(upstream.body()).thenReturn("{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(upstream);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/acme/orders/42");
        HttpHeaders policyHeaders = new HttpHeaders();
        policyHeaders.set("X-RateLimit-Remaining", "59");

        ResponseEntity<byte[]> response = proxyService.forward(
                compiledRoute, request, new byte[0], "corr-99", policyHeaders);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"ok\":true}");
        assertThat(response.getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("59");
        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isEqualTo("corr-99");
    }

    @Test
    @SuppressWarnings("unchecked")
    void mapsUpstreamTimeoutToGatewayTimeout() throws Exception {
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new HttpTimeoutException("timed out"));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/acme/orders/42");

        assertThatThrownBy(() -> proxyService.forward(
                compiledRoute, request, new byte[0], "corr-timeout", new HttpHeaders()))
                .isInstanceOf(GatewayPolicyException.class)
                .satisfies(error -> {
                    GatewayPolicyException policy = (GatewayPolicyException) error;
                    assertThat(policy.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
                    assertThat(policy.getOutcome()).isEqualTo("TARGET_TIMEOUT");
                });
    }
}
