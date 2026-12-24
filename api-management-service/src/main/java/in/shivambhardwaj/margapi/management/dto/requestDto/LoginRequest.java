package in.shivambhardwaj.margapi.management.dto.requestDto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Data
public class LoginRequest {
    @NotBlank
    private String userName;

    @NotBlank
    private String password;

}
