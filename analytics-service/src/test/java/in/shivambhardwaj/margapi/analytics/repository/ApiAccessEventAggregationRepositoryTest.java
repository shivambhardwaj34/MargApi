package in.shivambhardwaj.margapi.analytics.repository;

import in.shivambhardwaj.margapi.analytics.dto.responseDto.AnalyticsSummaryResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.OutcomeCountResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.RouteUsageResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.StatusCodeCountResponse;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApiAccessEventAggregationRepositoryTest {

    @Mock
    private MongoTemplate mongoTemplate;

    private ApiAccessEventAggregationRepository repository;

    @BeforeEach
    void setUp() {
        repository = new ApiAccessEventAggregationRepository(mongoTemplate);
    }

    @Test
    void summarizeComputesCountsLatencyAndErrorRate() {
        Instant from = Instant.parse("2026-12-23T00:00:00Z");
        Instant to = Instant.parse("2026-12-24T00:00:00Z");
        Document row = new Document()
                .append("totalRequests", 10)
                .append("successCount", 7)
                .append("clientErrorCount", 2)
                .append("serverErrorCount", 1)
                .append("rateLimitedCount", 1)
                .append("idempotentReplayCount", 2)
                .append("averageLatencyMs", 31.5)
                .append("maxLatencyMs", 120L);
        when(mongoTemplate.aggregate(any(Aggregation.class), eq("api_access_events"), eq(Document.class)))
                .thenReturn(new AggregationResults<Document>(List.of(row), new Document()));

        AnalyticsSummaryResponse summary = repository.summarize(5L, "orders", from, to);

        assertThat(summary.getOrganizationId()).isEqualTo(5L);
        assertThat(summary.getRouteId()).isEqualTo("orders");
        assertThat(summary.getTotalRequests()).isEqualTo(10L);
        assertThat(summary.getSuccessCount()).isEqualTo(7L);
        assertThat(summary.getClientErrorCount()).isEqualTo(2L);
        assertThat(summary.getServerErrorCount()).isEqualTo(1L);
        assertThat(summary.getRateLimitedCount()).isEqualTo(1L);
        assertThat(summary.getIdempotentReplayCount()).isEqualTo(2L);
        assertThat(summary.getAverageLatencyMs()).isCloseTo(31.5, within(0.001));
        assertThat(summary.getMaxLatencyMs()).isEqualTo(120L);
        assertThat(summary.getErrorRate()).isCloseTo(0.3, within(0.001));
    }

    @Test
    void summarizeReturnsZeroesWhenNoEventsMatch() {
        Instant from = Instant.parse("2026-12-23T00:00:00Z");
        Instant to = Instant.parse("2026-12-24T00:00:00Z");
        when(mongoTemplate.aggregate(any(Aggregation.class), eq("api_access_events"), eq(Document.class)))
                .thenReturn(new AggregationResults<Document>(List.of(), new Document()));

        AnalyticsSummaryResponse summary = repository.summarize(null, null, from, to);

        assertThat(summary.getTotalRequests()).isZero();
        assertThat(summary.getErrorRate()).isZero();
    }

    @Test
    void aggregateByRouteFiltersNullRouteIdsAndMapsResults() {
        Instant from = Instant.parse("2026-12-23T00:00:00Z");
        Instant to = Instant.parse("2026-12-24T00:00:00Z");
        Document row = new Document("_id", new Document("organizationId", 12L).append("routeId", "payments"))
                .append("routeName", "Payments API")
                .append("totalRequests", 40)
                .append("errorCount", 4)
                .append("rateLimitedCount", 2)
                .append("averageLatencyMs", 55.25)
                .append("maxLatencyMs", 300);
        when(mongoTemplate.aggregate(any(Aggregation.class), eq("api_access_events"), eq(Document.class)))
                .thenReturn(new AggregationResults<Document>(List.of(row), new Document()));

        List<RouteUsageResponse> usage = repository.aggregateByRoute(12L, from, to, 5);

        ArgumentCaptor<Aggregation> captor = ArgumentCaptor.forClass(Aggregation.class);
        verify(mongoTemplate).aggregate(captor.capture(), eq("api_access_events"), eq(Document.class));
        assertThat(captor.getValue().toString()).contains("routeId");
        assertThat(captor.getValue().toString()).contains("$ne");
        assertThat(usage).hasSize(1);
        assertThat(usage.get(0).getOrganizationId()).isEqualTo(12L);
        assertThat(usage.get(0).getRouteId()).isEqualTo("payments");
        assertThat(usage.get(0).getRouteName()).isEqualTo("Payments API");
        assertThat(usage.get(0).getErrorCount()).isEqualTo(4L);
    }

    @Test
    void aggregateByOutcomeAndStatusCodeMapResults() {
        Instant from = Instant.parse("2026-12-23T00:00:00Z");
        Instant to = Instant.parse("2026-12-24T00:00:00Z");
        when(mongoTemplate.aggregate(any(Aggregation.class), eq("api_access_events"), eq(Document.class)))
                .thenReturn(new AggregationResults<Document>(
                        List.of(new Document("_id", "RATE_LIMITED").append("count", 6)), new Document()))
                .thenReturn(new AggregationResults<Document>(
                        List.of(new Document("_id", 429).append("count", 6)), new Document()));

        List<OutcomeCountResponse> outcomes = repository.aggregateByOutcome(null, null, from, to);
        List<StatusCodeCountResponse> statuses = repository.aggregateByStatusCode(null, null, from, to);

        assertThat(outcomes).singleElement()
                .satisfies(item -> {
                    assertThat(item.getOutcome()).isEqualTo("RATE_LIMITED");
                    assertThat(item.getCount()).isEqualTo(6L);
                });
        assertThat(statuses).singleElement()
                .satisfies(item -> {
                    assertThat(item.getStatusCode()).isEqualTo(429);
                    assertThat(item.getCount()).isEqualTo(6L);
                });
    }
}
