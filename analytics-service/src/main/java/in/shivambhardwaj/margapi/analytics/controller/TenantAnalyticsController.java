package in.shivambhardwaj.margapi.analytics.controller;

import in.shivambhardwaj.margapi.analytics.dto.responseDto.AccessEventResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.AnalyticsSummaryResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.OutcomeCountResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.PagedResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.RouteUsageResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.StatusCodeCountResponse;
import in.shivambhardwaj.margapi.analytics.service.AnalyticsQueryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/tenant/analytics")
public class TenantAnalyticsController {

    private final AnalyticsQueryService analyticsQueryService;

    public TenantAnalyticsController(AnalyticsQueryService analyticsQueryService) {
        this.analyticsQueryService = analyticsQueryService;
    }

    @GetMapping("/events")
    public ResponseEntity<PagedResponse<AccessEventResponse>> getEvents(
            @RequestParam(required = false) String routeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(analyticsQueryService.getTenantEvents(routeId, from, to, page, size));
    }

    @GetMapping("/summary")
    public ResponseEntity<AnalyticsSummaryResponse> getSummary(
            @RequestParam(required = false) String routeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ResponseEntity.ok(analyticsQueryService.getTenantSummary(routeId, from, to));
    }

    @GetMapping("/routes")
    public ResponseEntity<List<RouteUsageResponse>> getRouteUsage(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "10") int limit) {
        return ResponseEntity.ok(analyticsQueryService.getTenantRouteUsage(from, to, limit));
    }

    @GetMapping("/outcomes")
    public ResponseEntity<List<OutcomeCountResponse>> getOutcomes(
            @RequestParam(required = false) String routeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ResponseEntity.ok(analyticsQueryService.getTenantOutcomes(routeId, from, to));
    }

    @GetMapping("/status-codes")
    public ResponseEntity<List<StatusCodeCountResponse>> getStatusCodes(
            @RequestParam(required = false) String routeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ResponseEntity.ok(analyticsQueryService.getTenantStatusCodes(routeId, from, to));
    }
}
