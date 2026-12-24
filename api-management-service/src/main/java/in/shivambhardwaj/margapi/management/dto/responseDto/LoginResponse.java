
package in.shivambhardwaj.margapi.management.dto.responseDto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class LoginResponse {

    private String token;

    private String tokenType;

    private long expiresInSeconds;

    private String roles;

    private Long organizationId;
}
