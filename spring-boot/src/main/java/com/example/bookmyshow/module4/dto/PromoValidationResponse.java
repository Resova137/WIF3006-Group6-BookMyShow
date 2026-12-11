package com.example.bookmyshow.module4.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PromoValidationResponse {
    private String code;
    private boolean valid;
    private String errorCode;
    private String message;
    private BigDecimal originalSubtotal;
    private BigDecimal discountAmount;
    private BigDecimal netPayable;
}
