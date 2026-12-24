package in.shivambhardwaj.margapi.analytics.dto.event;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
public class GatewayAccessEventMessage {

    @NotBlank
    private String eventId;

    private Long organizationId;
    private String routeId;
    private String routeName;

    @NotBlank
    private String method;

    @NotBlank
    private String requestPath;

    private int statusCode;

    @NotBlank
    private String outcome;

    private boolean rateLimited;
    private boolean idempotentReplay;

    @Min(0)
    private long latencyMs;

    private String clientIp;
    private String correlationId;

    @NotNull
    private Instant occurredAt;
}
