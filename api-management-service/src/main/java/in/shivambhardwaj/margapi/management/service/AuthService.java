
package in.shivambhardwaj.margapi.management.service;

import in.shivambhardwaj.margapi.management.dto.requestDto.LoginRequest;
import in.shivambhardwaj.margapi.management.dto.responseDto.LoginResponse;
import in.shivambhardwaj.margapi.management.entity.ManagementUser;
import in.shivambhardwaj.margapi.management.entity.OrganizationStatus;
import in.shivambhardwaj.margapi.management.exception.ApiException;
import in.shivambhardwaj.margapi.management.repository.ManagementUserRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final ManagementUserRepository managementUserRepo;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;

    @Value("${security.jwt.expiration-seconds}")
    private long expirationSeconds;

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest request) {

        // 1. Find user by username
        ManagementUser user = managementUserRepo
                .findByUserName(request.getUserName())
                .orElseThrow(() -> invalidCredentials());

        // 2. Check whether user is enabled and password matches
        if (!user.isEnabled()
                || !passwordEncoder.matches(
                request.getPassword(),
                user.getPasswordHash())) {

            throw invalidCredentials();
        }

        // 3. Check whether organization is active
        if (user.getOrganization() != null
                && user.getOrganization().getStatus() != OrganizationStatus.ACTIVE) {

            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "The organization is not active"
            );
        }

        // 4. Get organization ID
        Long organizationId = user.getOrganization() == null
                ? null
                : user.getOrganization().getId();

        // 5. Generate JWT claims
        Instant issuedAt = Instant.now();

        String role = user.getRole().getName();

        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("margapi-management-service")
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plusSeconds(expirationSeconds))
                .subject(user.getUserName())
                .claim("role", role);

        if (organizationId != null) {
            claims.claim("organizationId", organizationId);
        }

        // 6. Create JWT header
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();

        // 7. Generate JWT token
        String token = jwtEncoder.encode(
                JwtEncoderParameters.from(header, claims.build())
        ).getTokenValue();

        // 8. Return login response
        return new LoginResponse(
                token,
                "Bearer",
                expirationSeconds,
                role,
                organizationId
        );
    }

    // 9. Handle invalid credentials
    private ApiException invalidCredentials() {
        return new ApiException(
                HttpStatus.UNAUTHORIZED,
                "Invalid username or password"
        );
    }
}
