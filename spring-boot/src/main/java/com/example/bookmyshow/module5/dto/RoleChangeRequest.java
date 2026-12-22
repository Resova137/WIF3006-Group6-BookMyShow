package com.example.bookmyshow.module5.dto;

import com.example.bookmyshow.module5.enums.Role;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RoleChangeRequest {

    @NotNull(message = "role is required (ADMIN, CINEMA_STAFF or CUSTOMER)")
    private Role role;
}
