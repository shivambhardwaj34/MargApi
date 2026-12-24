package in.shivambhardwaj.margapi.gateway.service;

import in.shivambhardwaj.margapi.gateway.dto.responseDto.HeaderRule;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class HeaderRuleProcessor {

    public static final String CORRELATION_ID_HEADER = "X-Correlation-ID";

    private static final Logger log = LoggerFactory.getLogger(HeaderRuleProcessor.class);

    private static final Set<String> HOP_BY_HOP_HEADERS = Set.of(
            "connection",
            "keep-alive",
            "proxy-authenticate",
            "proxy-authorization",
            "te",
            "trailer",
            "transfer-encoding",
            "upgrade",
            "host",
            "content-length",
            "expect"
    );

    public static boolean isHopByHop(String headerName) {
        if (headerName == null || headerName.isBlank()) {
            return true;
        }
        String normalized = headerName.toLowerCase(Locale.ENGLISH);
        return normalized.startsWith(":") || HOP_BY_HOP_HEADERS.contains(normalized);
    }

    public HttpHeaders applyRequestHeaders(HttpServletRequest request,
                                           List<HeaderRule> rules,
                                           String correlationId) {
        HttpHeaders headers = new HttpHeaders();
        Enumeration<String> headerNames = request.getHeaderNames();
        if (headerNames != null) {
            while (headerNames.hasMoreElements()) {
                String name = headerNames.nextElement();
                if (!isHopByHop(name)) {
                    headers.addAll(name, Collections.list(request.getHeaders(name)));
                }
            }
        }

        applyRules(headers, rules, "REQUEST");
        if (correlationId != null && !correlationId.isBlank()) {
            headers.set(CORRELATION_ID_HEADER, correlationId);
        }
        return headers;
    }

    public HttpHeaders applyResponseHeaders(Map<String, List<String>> upstreamHeaders,
                                            List<HeaderRule> rules,
                                            HttpHeaders policyHeaders,
                                            String correlationId) {
        HttpHeaders headers = new HttpHeaders();
        if (upstreamHeaders != null) {
            upstreamHeaders.forEach((name, values) -> {
                if (values != null && !isHopByHop(name)) {
                    headers.addAll(name, values);
                }
            });
        }

        applyRules(headers, rules, "RESPONSE");

        if (policyHeaders != null) {
            policyHeaders.forEach((name, values) -> {
                if (values != null && !isHopByHop(name)) {
                    headers.put(name, values);
                }
            });
        }
        if (correlationId != null && !correlationId.isBlank()) {
            headers.set(CORRELATION_ID_HEADER, correlationId);
        }
        return headers;
    }

    private void applyRules(HttpHeaders headers, List<HeaderRule> rules, String direction) {
        if (rules == null) {
            return;
        }
        for (HeaderRule rule : rules) {
            if (rule == null || rule.getDirection() == null || rule.getAction() == null
                    || rule.getHeaderName() == null) {
                continue;
            }
            if (!direction.equalsIgnoreCase(rule.getDirection())) {
                continue;
            }
            String headerName = rule.getHeaderName().trim();
            if (isHopByHop(headerName)) {
                log.warn("Skipping restricted header rule for {}", headerName);
                continue;
            }
            if ("REMOVE".equalsIgnoreCase(rule.getAction())) {
                removeCaseInsensitive(headers, headerName);
            } else if ("ADD".equalsIgnoreCase(rule.getAction()) && rule.getHeaderValue() != null) {
                removeCaseInsensitive(headers, headerName);
                headers.set(headerName, rule.getHeaderValue());
            }
        }
    }

    private void removeCaseInsensitive(HttpHeaders headers, String targetName) {
        List<String> matchingKeys = headers.headerNames().stream()
                .filter(name -> name.equalsIgnoreCase(targetName))
                .toList();
        for (String key : matchingKeys) {
            headers.remove(key);
        }
    }
}
