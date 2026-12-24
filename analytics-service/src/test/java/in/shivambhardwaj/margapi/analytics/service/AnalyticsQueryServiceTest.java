package in.shivambhardwaj.margapi.analytics.service;

import in.shivambhardwaj.margapi.analytics.dto.responseDto.AccessEventResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.AnalyticsSummaryResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.PagedResponse;
import in.shivambhardwaj.margapi.analytics.exception.ApiException;
import in.shivambhardwaj.margapi.analytics.model.ApiAccessEvent;
import in.shivambhardwaj.margapi.analytics.repository.ApiAccessEventAggregationRepository;
import in.shivambhardwaj.margapi.analytics.repository.ApiAccessEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AnalyticsQueryServiceTest {

    @Mock
    private ApiAccessEventRepository eventRepository;

    @Mock
    private ApiAccessEventAggregationRepository aggregationRepository;

    @Mock
    private TenantContext tenantContext;

    private AnalyticsQueryService queryService;

    @BeforeEach
    void setUp() {
        queryService = new AnalyticsQueryService(eventRepository, aggregationRepository, tenantContext);
    }

    @Test
    void scopesTenantEventsToAuthenticatedOrganization() {
        Instant from = Instant.parse("2026-12-23T00:00:00Z");
        Instant to = Instant.parse("2026-12-24T00:00:00Z");
        ApiAccessEvent event = new ApiAccessEvent();
        event.setId("mongo-1");
        event.setEventId("evt-1");
        event.setOrganizationId(99L);
        event.setRouteId("orders");
        event.setMethod("GET");
        event.setRequestPath("/org/orders");
        event.setStatusCode(200);
        event.setOutcome("SUCCESS");
        event.setOccurredAt(to);

        when(tenantContext.getOrganizationId()).thenReturn(99L);
        when(eventRepository.findAllByOrganizationAndRouteInWindow(
                eq(99L), eq("orders"), eq(from), eq(to), any(Pageable.class)))
                .thenReturn(new PageImpl<ApiAccessEvent>(List.of(event)));

        PagedResponse<AccessEventResponse> page =
                queryService.getTenantEvents(" orders ", from, to, 0, 20);

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getItems()).hasSize(1);
        assertThat(page.getItems().get(0).getOrganizationId()).isEqualTo(99L);
    }

    @Test
    void allowsPlatformQueryWithoutOrganizationFilter() {
        Instant from = Instant.parse("2026-12-23T00:00:00Z");
        Instant to = Instant.parse("2026-12-24T00:00:00Z");
        AnalyticsSummaryResponse expected = new AnalyticsSummaryResponse(
                from, to, null, null, 10, 8, 1, 1, 1, 0, 25.0, 90, 0.2);

        when(aggregationRepository.summarize(null, null, from, to)).thenReturn(expected);

        AnalyticsSummaryResponse actual = queryService.getPlatformSummary(null, "  ", from, to);

        assertThat(actual.getTotalRequests()).isEqualTo(10);
        verify(aggregationRepository).summarize(null, null, from, to);
    }

    @Test
    void rejectsReversedTimeWindow() {
        Instant from = Instant.parse("2026-12-24T10:00:00Z");
        Instant to = Instant.parse("2026-12-24T09:00:00Z");

        assertThatThrownBy(() -> queryService.getPlatformSummary(null, null, from, to))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void rejectsInvalidPaginationAndRouteLimit() {
        Instant from = Instant.parse("2026-12-23T00:00:00Z");
        Instant to = Instant.parse("2026-12-24T00:00:00Z");

        assertThatThrownBy(() -> queryService.getPlatformEvents(null, null, from, to, -1, 10))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("page");
        assertThatThrownBy(() -> queryService.getPlatformEvents(null, null, from, to, 0, 201))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("size");
        assertThatThrownBy(() -> queryService.getPlatformRouteUsage(null, from, to, 101))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("limit");
    }
}
