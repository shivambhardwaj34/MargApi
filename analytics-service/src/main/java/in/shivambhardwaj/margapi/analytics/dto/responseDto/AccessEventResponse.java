package in.shivambhardwaj.margapi.analytics.dto.responseDto;

import in.shivambhardwaj.margapi.analytics.model.ApiAccessEvent;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;

@Getter
@AllArgsConstructor
public class AccessEventResponse {

    private String id;
    private String eventId;
    private Long organizationId;
    private String routeId;
    private String routeName;
    private String method;
    private String requestPath;
    private int statusCode;
    private String outcome;
    private boolean rateLimited;
    private boolean idempotentReplay;
    private long latencyMs;
    private String clientIp;
    private String correlationId;
    private Instant occurredAt;

    public static AccessEventResponse from(ApiAccessEvent event) {
        return new AccessEventResponse(
                event.getId(),
                event.getEventId(),
                event.getOrganizationId(),
                event.getRouteId(),
                event.getRouteName(),
                event.getMethod(),
                event.getRequestPath(),
                event.getStatusCode(),
                event.getOutcome(),
                event.isRateLimited(),
                event.isIdempotentReplay(),
                event.getLatencyMs(),
                event.getClientIp(),
                event.getCorrelationId(),
                event.getOccurredAt()
        );
    }
}
