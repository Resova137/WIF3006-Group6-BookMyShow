package com.example.bookmyshow.module4.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ComboOrderItem {

    @NotBlank(message = "Combo code is required")
    private String code;

    @Min(value = 1, message = "Combo quantity must be at least 1")
    private int quantity;
}
