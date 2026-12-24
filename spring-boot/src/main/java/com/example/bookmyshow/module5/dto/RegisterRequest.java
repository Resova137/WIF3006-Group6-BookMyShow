package com.example.bookmyshow.module5.dto;

import jakarta.validation.constraints.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Self-service registration payload (M5.1). There is deliberately no role field: every registration
 * becomes a CUSTOMER, and any extra JSON property such as "role" is ignored.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RegisterRequest {

    @NotBlank(message = "name is required")
    @Size(max = 60, message = "name must be at most 60 characters")
    private String name;

    @NotBlank(message = "email is required")
    @Email(message = "email must be a valid email address")
    @Size(max = 120, message = "email must be at most 120 characters")
    private String email;

    /** BCrypt only uses the first 72 bytes, so longer passwords are rejected rather than silently truncated. */
    @NotBlank(message = "password is required")
    @Size(min = 8, max = 72, message = "password must be 8 to 72 characters")
    @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "password must contain at least one letter and one digit")
    private String password;

    @Min(value = 1, message = "age must be at least 1")
    @Max(value = 120, message = "age must be at most 120")
    private Integer age;

    @Pattern(regexp = "^\\+?[0-9]{8,15}$", message = "mobNo must be 8 to 15 digits, optionally starting with +")
    private String mobNo;

    @Override
    public String toString() {
        return "RegisterRequest(name=" + name + ", email=" + email + ", password=[PROTECTED])";
    }
}
