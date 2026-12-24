
package in.shivambhardwaj.margapi.management.dto.responseDto;

import in.shivambhardwaj.margapi.management.entity.ManagementUser;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class TenantAdminResponse {

    private Long id;
    private Long organizationId;
    private String username;
    private boolean enabled;

    public static TenantAdminResponse from(ManagementUser user) {

        return new TenantAdminResponse(
                user.getId(),
                user.getOrganization() == null
                        ? null
                        : user.getOrganization().getId(),
                user.getUserName(),
                user.isEnabled()
        );
    }
}
