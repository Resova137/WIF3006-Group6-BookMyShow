package com.example.bookmyshow.module4.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PromoValidationRequest {

    @NotBlank(message = "Promo code is required")
    private String code;

    @NotNull(message = "Subtotal amount is required")
    private BigDecimal subtotal;

    private boolean hasCombo;
}
