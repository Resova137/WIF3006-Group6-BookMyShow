package com.example.bookmyshow.module5.service;

import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.module5.dto.AuditLogResponse;
import com.example.bookmyshow.module5.dto.LoyaltyTransactionResponse;
import com.example.bookmyshow.module5.dto.UserAccountResponse;
import com.example.bookmyshow.module5.model.AuditLog;
import com.example.bookmyshow.module5.model.LoyaltyTransaction;
import com.example.bookmyshow.module5.model.UserAccount;

import java.util.LinkedHashMap;
import java.util.Map;

/** Entity-to-DTO mapping. Entities never leave the service layer, so the password hash is never serialised. */
public final class Module5Mapper {

    private Module5Mapper() {
    }

    public static UserAccountResponse toUserAccountResponse(UserAccount account) {
        User user = account.getUser();
        return UserAccountResponse.builder()
                .userId(account.getUserId())
                .name(user.getName())
                .email(account.getEmail())
                .age(user.getAge())
                .mobNo(user.getMobNo())
                .role(account.getRole())
                .active(account.isActive())
                .createdAt(account.getCreatedAt())
                .lastLoginAt(account.getLastLoginAt())
                .deactivatedAt(account.getDeactivatedAt())
                .build();
    }

    public static AuditLogResponse toAuditLogResponse(AuditLog log) {
        return AuditLogResponse.builder()
                .id(log.getId())
                .targetUserId(log.getTargetUserId())
                .actorUserId(log.getActorUserId())
                .action(log.getAction())
                .details(log.getDetails())
                .createdAt(log.getCreatedAt())
                .build();
    }

    public static LoyaltyTransactionResponse toTransactionResponse(LoyaltyTransaction tx) {
        return LoyaltyTransactionResponse.builder()
                .id(tx.getId())
                .userId(tx.getUserId())
                .type(tx.getType())
                .source(tx.getSource())
                .points(tx.getPoints())
                .amountPaid(tx.getAmountPaid())
                .discountAmount(tx.getDiscountAmount())
                .balanceAfter(tx.getBalanceAfter())
                .tierAfter(tx.getTierAfter())
                .reference(tx.getReference())
                .createdAt(tx.getCreatedAt())
                .build();
    }

    /** Map form used by the {@code AuthLoyaltyService} contract for peer modules. */
    public static Map<String, Object> toAuditLogMap(AuditLogResponse log) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", log.getId());
        m.put("targetUserId", log.getTargetUserId());
        m.put("actorUserId", log.getActorUserId());
        m.put("action", log.getAction().name());
        m.put("details", log.getDetails());
        m.put("createdAt", log.getCreatedAt().toString());
        return m;
    }
}
