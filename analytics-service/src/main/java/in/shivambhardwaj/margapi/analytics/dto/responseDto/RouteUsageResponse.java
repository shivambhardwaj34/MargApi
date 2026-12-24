package in.shivambhardwaj.margapi.analytics.dto.responseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class RouteUsageResponse {

    private Long organizationId;
    private String routeId;
    private String routeName;
    private long totalRequests;
    private long errorCount;
    private long rateLimitedCount;
    private double averageLatencyMs;
    private long maxLatencyMs;
}
