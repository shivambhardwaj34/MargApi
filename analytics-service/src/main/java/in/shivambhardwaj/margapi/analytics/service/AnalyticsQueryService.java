package in.shivambhardwaj.margapi.analytics.service;

import in.shivambhardwaj.margapi.analytics.dto.responseDto.AccessEventResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.AnalyticsSummaryResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.OutcomeCountResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.PagedResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.RouteUsageResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.StatusCodeCountResponse;
import in.shivambhardwaj.margapi.analytics.exception.ApiException;
import in.shivambhardwaj.margapi.analytics.model.ApiAccessEvent;
import in.shivambhardwaj.margapi.analytics.repository.ApiAccessEventAggregationRepository;
import in.shivambhardwaj.margapi.analytics.repository.ApiAccessEventRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class AnalyticsQueryService {

    private static final int DEFAULT_WINDOW_HOURS = 24;
    private static final int MAX_PAGE_SIZE = 200;
    private static final int MAX_ROUTE_LIMIT = 100;

    private final ApiAccessEventRepository eventRepository;
    private final ApiAccessEventAggregationRepository aggregationRepository;
    private final TenantContext tenantContext;

    public AnalyticsQueryService(ApiAccessEventRepository eventRepository,
                                 ApiAccessEventAggregationRepository aggregationRepository,
                                 TenantContext tenantContext) {
        this.eventRepository = eventRepository;
        this.aggregationRepository = aggregationRepository;
        this.tenantContext = tenantContext;
    }

    public PagedResponse<AccessEventResponse> getTenantEvents(String routeId, Instant from, Instant to,
                                                              int page, int size) {
        return getEvents(tenantContext.getOrganizationId(), routeId, from, to, page, size);
    }

    public AnalyticsSummaryResponse getTenantSummary(String routeId, Instant from, Instant to) {
        return getSummary(tenantContext.getOrganizationId(), routeId, from, to);
    }

    public List<RouteUsageResponse> getTenantRouteUsage(Instant from, Instant to, int limit) {
        return getRouteUsage(tenantContext.getOrganizationId(), from, to, limit);
    }

    public List<OutcomeCountResponse> getTenantOutcomes(String routeId, Instant from, Instant to) {
        return getOutcomes(tenantContext.getOrganizationId(), routeId, from, to);
    }

    public List<StatusCodeCountResponse> getTenantStatusCodes(String routeId, Instant from, Instant to) {
        return getStatusCodes(tenantContext.getOrganizationId(), routeId, from, to);
    }

    public PagedResponse<AccessEventResponse> getPlatformEvents(Long organizationId, String routeId,
                                                                Instant from, Instant to, int page, int size) {
        return getEvents(organizationId, routeId, from, to, page, size);
    }

    public AnalyticsSummaryResponse getPlatformSummary(Long organizationId, String routeId,
                                                       Instant from, Instant to) {
        return getSummary(organizationId, routeId, from, to);
    }

    public List<RouteUsageResponse> getPlatformRouteUsage(Long organizationId, Instant from,
                                                          Instant to, int limit) {
        return getRouteUsage(organizationId, from, to, limit);
    }

    public List<OutcomeCountResponse> getPlatformOutcomes(Long organizationId, String routeId,
                                                          Instant from, Instant to) {
        return getOutcomes(organizationId, routeId, from, to);
    }

    public List<StatusCodeCountResponse> getPlatformStatusCodes(Long organizationId, String routeId,
                                                                Instant from, Instant to) {
        return getStatusCodes(organizationId, routeId, from, to);
    }

    private PagedResponse<AccessEventResponse> getEvents(Long organizationId, String routeId,
                                                         Instant from, Instant to, int page, int size) {
        TimeWindow window = resolveWindow(from, to);
        validatePagination(page, size);
        String normalizedRouteId = normalizeOptional(routeId);
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "occurredAt"));

        Page<ApiAccessEvent> result;
        if (organizationId != null && normalizedRouteId != null) {
            result = eventRepository.findAllByOrganizationAndRouteInWindow(
                    organizationId, normalizedRouteId, window.from(), window.to(), pageable);
        } else if (organizationId != null) {
            result = eventRepository.findAllByOrganizationInWindow(
                    organizationId, window.from(), window.to(), pageable);
        } else if (normalizedRouteId != null) {
            result = eventRepository.findAllByRouteInWindow(
                    normalizedRouteId, window.from(), window.to(), pageable);
        } else {
            result = eventRepository.findAllInWindow(window.from(), window.to(), pageable);
        }

        List<AccessEventResponse> items = result.getContent().stream()
                .map(AccessEventResponse::from)
                .toList();
        return new PagedResponse<AccessEventResponse>(
                items, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    private AnalyticsSummaryResponse getSummary(Long organizationId, String routeId,
                                                Instant from, Instant to) {
        TimeWindow window = resolveWindow(from, to);
        return aggregationRepository.summarize(
                organizationId, normalizeOptional(routeId), window.from(), window.to());
    }

    private List<RouteUsageResponse> getRouteUsage(Long organizationId, Instant from,
                                                   Instant to, int limit) {
        TimeWindow window = resolveWindow(from, to);
        if (limit < 1 || limit > MAX_ROUTE_LIMIT) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "limit must be between 1 and " + MAX_ROUTE_LIMIT);
        }
        return aggregationRepository.aggregateByRoute(organizationId, window.from(), window.to(), limit);
    }

    private List<OutcomeCountResponse> getOutcomes(Long organizationId, String routeId,
                                                   Instant from, Instant to) {
        TimeWindow window = resolveWindow(from, to);
        return aggregationRepository.aggregateByOutcome(
                organizationId, normalizeOptional(routeId), window.from(), window.to());
    }

    private List<StatusCodeCountResponse> getStatusCodes(Long organizationId, String routeId,
                                                         Instant from, Instant to) {
        TimeWindow window = resolveWindow(from, to);
        return aggregationRepository.aggregateByStatusCode(
                organizationId, normalizeOptional(routeId), window.from(), window.to());
    }

    private TimeWindow resolveWindow(Instant from, Instant to) {
        Instant resolvedTo = to == null ? Instant.now() : to;
        Instant resolvedFrom = from == null
                ? resolvedTo.minus(DEFAULT_WINDOW_HOURS, ChronoUnit.HOURS)
                : from;
        if (resolvedFrom.isAfter(resolvedTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "from must not be after to");
        }
        return new TimeWindow(resolvedFrom, resolvedTo);
    }

    private void validatePagination(int page, int size) {
        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "page must be greater than or equal to 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "size must be between 1 and " + MAX_PAGE_SIZE);
        }
    }

    private String normalizeOptional(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private record TimeWindow(Instant from, Instant to) {
    }
}
