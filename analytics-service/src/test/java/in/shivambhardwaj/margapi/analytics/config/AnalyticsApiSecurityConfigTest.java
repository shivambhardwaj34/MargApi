package in.shivambhardwaj.margapi.analytics.config;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.nimbusds.jose.proc.SecurityContext;

import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnalyticsApiSecurityConfigTest {

    private final AnalyticsApiSecurityConfig config = new AnalyticsApiSecurityConfig();

    @Test
    void rejectsBlankOrShortSecret() {
        assertThatThrownBy(() -> config.jwtDecoder("   "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must be configured");

        assertThatThrownBy(() -> config.jwtDecoder("too-short"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 bytes");
    }

    @Test
    void decodesValidHs256JwtAndRejectsWrongSigningKey() {
        String validSecret = generateSecret();
        String otherSecret = generateSecret();

        JwtDecoder decoder = config.jwtDecoder(validSecret);
        String validToken = encode(validSecret, "tenant-a", "TENANT_ADMIN", 10L, Instant.now().plusSeconds(300));
        String foreignToken = encode(otherSecret, "tenant-a", "TENANT_ADMIN", 10L, Instant.now().plusSeconds(300));
        String expiredToken = encode(validSecret, "tenant-a", "TENANT_ADMIN", 10L, Instant.now().minusSeconds(300));

        Jwt jwt = decoder.decode(validToken);
        assertThat(jwt.getSubject()).isEqualTo("tenant-a");
        assertThat(jwt.getClaimAsString("role")).isEqualTo("TENANT_ADMIN");
        assertThat(jwt.<Long>getClaim("organizationId")).isEqualTo(10L);

        assertThatThrownBy(() -> decoder.decode(foreignToken)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode(expiredToken)).isInstanceOf(JwtException.class);
    }

    private String encode(String secret, String subject, String role, Long orgId, Instant expiresAt) {
        SecretKeySpec key = new SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256");
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<SecurityContext>(key));
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("margapi-management-service")
                .subject(subject)
                .issuedAt(expiresAt.minusSeconds(60))
                .expiresAt(expiresAt)
                .claim("role", role)
                .claim("organizationId", orgId)
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private String generateSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
