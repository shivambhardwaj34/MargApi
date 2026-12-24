package in.shivambhardwaj.margapi.gateway.exception;

import in.shivambhardwaj.margapi.gateway.dto.responseDto.GatewayErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayExceptionHandlerTest {

    private final GatewayExceptionHandler handler = new GatewayExceptionHandler();

    @Test
    void formatsPolicyExceptionWithExistingCorrelationId() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Correlation-ID", "corr-abc");

        ResponseEntity<GatewayErrorResponse> response = handler.handlePolicyException(
                new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Rate limiting is temporarily unavailable", "POLICY_UNAVAILABLE"),
                request
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isEqualTo("corr-abc");
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(503);
        assertThat(response.getBody().getCorrelationId()).isEqualTo("corr-abc");
        assertThat(response.getBody().getMessage()).isEqualTo("Rate limiting is temporarily unavailable");
    }

    @Test
    void generatesCorrelationIdWhenMissing() {
        MockHttpServletRequest request = new MockHttpServletRequest();

        ResponseEntity<GatewayErrorResponse> response = handler.handlePolicyException(
                new GatewayPolicyException(HttpStatus.GATEWAY_TIMEOUT,
                        "Upstream service timed out", "TARGET_TIMEOUT"),
                request
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isNotBlank();
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCorrelationId())
                .isEqualTo(response.getHeaders().getFirst("X-Correlation-ID"));
    }
}
