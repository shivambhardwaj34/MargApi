package in.shivambhardwaj.margapi.gateway.dto.responseDto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class LoginRequest {

    @JsonProperty("userName")
    private String username;
    private String password;
}