package in.shivambhardwaj.margapi.analytics.service;

import in.shivambhardwaj.margapi.analytics.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class TenantContext {

    public Long getOrganizationId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthenticationToken)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Tenant identity is missing");
        }

        Object claim = jwtAuthenticationToken.getToken().getClaim("organizationId");
        Long organizationId = null;
        if (claim instanceof Number number) {
            organizationId = number.longValue();
        } else if (claim instanceof String text && !text.isBlank()) {
            try {
                organizationId = Long.parseLong(text);
            } catch (NumberFormatException ignored) {
                organizationId = null;
            }
        }

        if (organizationId == null || organizationId <= 0) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Tenant identity is missing");
        }

        return organizationId;
    }
}
