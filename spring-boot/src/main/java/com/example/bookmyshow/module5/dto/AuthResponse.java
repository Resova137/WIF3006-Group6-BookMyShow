package com.example.bookmyshow.module5.dto;

import com.example.bookmyshow.module5.enums.Role;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuthResponse {
    private String accessToken;
    private String tokenType;
    private long expiresInSeconds;
    private Instant expiresAt;
    private Integer userId;
    private String email;
    private Role role;
}
