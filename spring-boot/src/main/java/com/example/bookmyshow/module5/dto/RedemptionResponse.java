package com.example.bookmyshow.module5.dto;

import com.example.bookmyshow.module5.enums.MembershipTier;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RedemptionResponse {
    private Integer userId;
    private int pointsRedeemed;
    private BigDecimal discountAmount;
    private int remainingBalance;
    private MembershipTier tier;
    private String reference;
}
