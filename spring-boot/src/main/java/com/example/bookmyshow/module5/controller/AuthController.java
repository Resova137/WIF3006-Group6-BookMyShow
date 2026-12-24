package com.example.bookmyshow.module5.controller;

import com.example.bookmyshow.module5.dto.AuthResponse;
import com.example.bookmyshow.module5.dto.LoginRequest;
import com.example.bookmyshow.module5.dto.RegisterRequest;
import com.example.bookmyshow.module5.dto.UserAccountResponse;
import com.example.bookmyshow.module5.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/module5/auth")
@Tag(name = "Module 5: Authentication",
        description = "Sanchay A/L Ravindran (24004588) — M5.1 Registration and BCrypt-hashed JWT login (public endpoints)")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    @Operation(summary = "M5.1: Register a new CUSTOMER account (role cannot be chosen; duplicate emails rejected with 409)")
    public ResponseEntity<UserAccountResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(request));
    }

    @PostMapping("/login")
    @Operation(summary = "M5.1: Log in and receive an HS256 JWT access token (401 for wrong credentials, 403 for deactivated accounts)")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request.getEmail(), request.getPassword());
    }
}
