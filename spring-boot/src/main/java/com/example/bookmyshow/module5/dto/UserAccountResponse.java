package com.example.bookmyshow.module5.dto;

import com.example.bookmyshow.module5.enums.Role;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** Public view of an account. Never includes the password hash. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserAccountResponse {
    private Integer userId;
    private String name;
    private String email;
    private Integer age;
    private String mobNo;
    private Role role;
    private boolean active;
    private LocalDateTime createdAt;
    private LocalDateTime lastLoginAt;
    private LocalDateTime deactivatedAt;
}
