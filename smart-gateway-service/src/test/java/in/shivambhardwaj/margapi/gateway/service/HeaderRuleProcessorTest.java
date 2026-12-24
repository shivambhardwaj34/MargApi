package in.shivambhardwaj.margapi.gateway.service;

import in.shivambhardwaj.margapi.gateway.dto.responseDto.HeaderRule;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class HeaderRuleProcessorTest {

    private final HeaderRuleProcessor processor = new HeaderRuleProcessor();

    @Test
    void appliesRequestRulesAndStripsHopByHopHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "gateway.local");
        request.addHeader("Connection", "keep-alive");
        request.addHeader("Content-Length", "42");
        request.addHeader("X-Internal", "secret");
        request.addHeader("X-Client", "mobile");

        HeaderRule addTenant = rule("REQUEST", "ADD", "X-Gateway", "margapi");
        HeaderRule removeInternal = rule("REQUEST", "REMOVE", "x-internal", null);
        HeaderRule ignoredHopByHop = rule("REQUEST", "ADD", "Host", "evil.example");

        HttpHeaders result = processor.applyRequestHeaders(
                request, List.of(addTenant, removeInternal, ignoredHopByHop), "corr-1");

        assertThat(result.getFirst("Host")).isNull();
        assertThat(result.getFirst("Connection")).isNull();
        assertThat(result.getFirst("Content-Length")).isNull();
        assertThat(result.getFirst("X-Internal")).isNull();
        assertThat(result.getFirst("X-Client")).isEqualTo("mobile");
        assertThat(result.getFirst("X-Gateway")).isEqualTo("margapi");
        assertThat(result.getFirst("X-Correlation-ID")).isEqualTo("corr-1");
    }

    @Test
    void appliesResponseRulesAndMergesPolicyHeaders() {
        Map<String, List<String>> upstreamHeaders = Map.of(
                ":status", List.of("200"),
                "Transfer-Encoding", List.of("chunked"),
                "X-Powered-By", List.of("spring"),
                "Content-Type", List.of("application/json")
        );
        HeaderRule removePowered = rule("RESPONSE", "REMOVE", "x-powered-by", null);
        HeaderRule addVersion = rule("RESPONSE", "ADD", "X-API-Version", "v2");

        HttpHeaders policyHeaders = new HttpHeaders();
        policyHeaders.set("X-RateLimit-Limit", "60");

        HttpHeaders result = processor.applyResponseHeaders(
                upstreamHeaders, List.of(removePowered, addVersion), policyHeaders, "corr-2");

        assertThat(result.getFirst(":status")).isNull();
        assertThat(result.getFirst("Transfer-Encoding")).isNull();
        assertThat(result.getFirst("X-Powered-By")).isNull();
        assertThat(result.getFirst("Content-Type")).isEqualTo("application/json");
        assertThat(result.getFirst("X-API-Version")).isEqualTo("v2");
        assertThat(result.getFirst("X-RateLimit-Limit")).isEqualTo("60");
        assertThat(result.getFirst("X-Correlation-ID")).isEqualTo("corr-2");
    }

    private HeaderRule rule(String direction, String action, String name, String value) {
        HeaderRule rule = new HeaderRule();
        rule.setDirection(direction);
        rule.setAction(action);
        rule.setHeaderName(name);
        rule.setHeaderValue(value);
        return rule;
    }
}
