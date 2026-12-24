package com.example.bookmyshow.module5.dto;

import com.example.bookmyshow.module5.enums.LoyaltyTransactionSource;
import com.example.bookmyshow.module5.enums.LoyaltyTransactionType;
import com.example.bookmyshow.module5.enums.MembershipTier;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoyaltyTransactionResponse {
    private Long id;
    private Integer userId;
    private LoyaltyTransactionType type;
    private LoyaltyTransactionSource source;
    private int points;
    private BigDecimal amountPaid;
    private BigDecimal discountAmount;
    private int balanceAfter;
    private MembershipTier tierAfter;
    private String reference;
    private LocalDateTime createdAt;
}
