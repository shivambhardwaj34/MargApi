package in.shivambhardwaj.margapi.gateway.dto.event;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class GatewayAccessEvent {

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
}
