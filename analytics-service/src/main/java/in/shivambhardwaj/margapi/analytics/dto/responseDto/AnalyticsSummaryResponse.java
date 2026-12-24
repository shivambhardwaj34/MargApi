package in.shivambhardwaj.margapi.analytics.dto.responseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;

@Getter
@AllArgsConstructor
public class AnalyticsSummaryResponse {

    private Instant windowStart;
    private Instant windowEnd;
    private Long organizationId;
    private String routeId;
    private long totalRequests;
    private long successCount;
    private long clientErrorCount;
    private long serverErrorCount;
    private long rateLimitedCount;
    private long idempotentReplayCount;
    private double averageLatencyMs;
    private long maxLatencyMs;
    private double errorRate;
}
