package in.shivambhardwaj.margapi.analytics.controller;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.nimbusds.jose.proc.SecurityContext;
import in.shivambhardwaj.margapi.analytics.config.AnalyticsApiSecurityConfig;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.AnalyticsSummaryResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.OutcomeCountResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.PagedResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.RouteUsageResponse;
import in.shivambhardwaj.margapi.analytics.dto.responseDto.StatusCodeCountResponse;
import in.shivambhardwaj.margapi.analytics.exception.ApiException;
import in.shivambhardwaj.margapi.analytics.exception.GlobalExceptionHandler;
import in.shivambhardwaj.margapi.analytics.service.AnalyticsQueryService;
import in.shivambhardwaj.margapi.analytics.service.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {TenantAnalyticsController.class, PlatformAnalyticsController.class})
@Import({AnalyticsApiSecurityConfig.class, GlobalExceptionHandler.class, TenantContext.class})
class AnalyticsControllersWebMvcTest {

    private static final String TEST_SECRET = generateSecret();

    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
        registry.add("security.jwt.secret", () -> TEST_SECRET);
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AnalyticsQueryService analyticsQueryService;

    @Test
    void rejectsUnauthenticatedRequests() throws Exception {
        mockMvc.perform(get("/api/tenant/analytics/summary"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/platform/analytics/summary"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesRoleIsolation() throws Exception {
        String tenantToken = signJwt("tenant-admin", "TENANT_ADMIN", 7L);
        String platformToken = signJwt("platform-admin", "PLATFORM_ADMIN", null);
        String gatewayToken = signJwt("gateway-service", "GATEWAY_SERVICE", null);

        mockMvc.perform(get("/api/platform/analytics/summary")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/tenant/analytics/summary")
                        .header("Authorization", "Bearer " + platformToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/platform/analytics/summary")
                        .header("Authorization", "Bearer " + gatewayToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void allowsTenantAdminToQueryOwnAnalyticsEndpoints() throws Exception {
        String tenantToken = signJwt("tenant-admin", "TENANT_ADMIN", 7L);
        Instant now = Instant.parse("2026-12-24T06:00:00Z");

        when(analyticsQueryService.getTenantSummary(eq("orders"), any(), any()))
                .thenReturn(new AnalyticsSummaryResponse(now, now, 7L, "orders", 5, 4, 1, 0, 1, 0, 15.0, 30, 0.2));
        when(analyticsQueryService.getTenantEvents(any(), any(), any(), eq(0), eq(50)))
                .thenReturn(new PagedResponse<>(List.of(), 0, 50, 0, 0));
        when(analyticsQueryService.getTenantRouteUsage(any(), any(), eq(10)))
                .thenReturn(List.of(new RouteUsageResponse(7L, "orders", "Orders", 5, 1, 1, 15.0, 30)));
        when(analyticsQueryService.getTenantOutcomes(any(), any(), any()))
                .thenReturn(List.of(new OutcomeCountResponse("SUCCESS", 4)));
        when(analyticsQueryService.getTenantStatusCodes(any(), any(), any()))
                .thenReturn(List.of(new StatusCodeCountResponse(200, 4)));

        mockMvc.perform(get("/api/tenant/analytics/summary").param("routeId", "orders")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationId").value(7))
                .andExpect(jsonPath("$.totalRequests").value(5));

        mockMvc.perform(get("/api/tenant/analytics/events")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0));

        mockMvc.perform(get("/api/tenant/analytics/routes")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].routeId").value("orders"));

        mockMvc.perform(get("/api/tenant/analytics/outcomes")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].outcome").value("SUCCESS"));

        mockMvc.perform(get("/api/tenant/analytics/status-codes")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].statusCode").value(200));
    }

    @Test
    void allowsPlatformAdminAndFormatsApiErrors() throws Exception {
        String platformToken = signJwt("platform-admin", "PLATFORM_ADMIN", null);
        Instant now = Instant.parse("2026-12-24T06:00:00Z");

        when(analyticsQueryService.getPlatformSummary(eq(3L), eq(null), any(), any()))
                .thenReturn(new AnalyticsSummaryResponse(now, now, 3L, null, 2, 2, 0, 0, 0, 0, 10.0, 12, 0.0));
        when(analyticsQueryService.getPlatformEvents(any(), any(), any(), any(), eq(0), eq(50)))
                .thenThrow(new ApiException(HttpStatus.BAD_REQUEST, "from must not be after to"));

        mockMvc.perform(get("/api/platform/analytics/summary").param("organizationId", "3")
                        .header("Authorization", "Bearer " + platformToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationId").value(3))
                .andExpect(jsonPath("$.totalRequests").value(2));

        mockMvc.perform(get("/api/platform/analytics/events")
                        .header("Authorization", "Bearer " + platformToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("from must not be after to"));
    }

    @Test
    void rejectsMalformedInstantQueryParameter() throws Exception {
        String platformToken = signJwt("platform-admin", "PLATFORM_ADMIN", null);

        mockMvc.perform(get("/api/platform/analytics/summary").param("from", "not-a-timestamp")
                        .header("Authorization", "Bearer " + platformToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors.from").value("Invalid parameter value"));
    }

    private String signJwt(String subject, String role, Long organizationId) {
        SecretKeySpec key = new SecretKeySpec(TEST_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<SecurityContext>(key));
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("margapi-management-service")
                .subject(subject)
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .claim("role", role);
        if (organizationId != null) {
            claims.claim("organizationId", organizationId);
        }
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build()))
                .getTokenValue();
    }

    private static String generateSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
