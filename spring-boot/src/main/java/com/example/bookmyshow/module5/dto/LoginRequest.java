package com.example.bookmyshow.module5.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoginRequest {

    @NotBlank(message = "email is required")
    @Size(max = 120, message = "email must be at most 120 characters")
    private String email;

    @NotBlank(message = "password is required")
    @Size(max = 72, message = "password must be at most 72 characters")
    private String password;

    /** Password is masked so it can never reach logs through toString(). */
    @Override
    public String toString() {
        return "LoginRequest(email=" + email + ", password=[PROTECTED])";
    }
}
