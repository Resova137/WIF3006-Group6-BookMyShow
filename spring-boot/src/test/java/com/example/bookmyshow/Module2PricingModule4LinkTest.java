package com.example.bookmyshow;

import com.example.bookmyshow.module2.dto.SeatMapResponse;
import com.example.bookmyshow.module2.enums.SeatState;
import com.example.bookmyshow.module2.service.HallOperationsServiceImpl;
import com.example.bookmyshow.module4.dto.SeatHoldRequest;
import com.example.bookmyshow.module4.dto.SeatHoldResponse;
import com.example.bookmyshow.module4.service.BookingLifecycleService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Module 2 (Elysia Yung Shi Xi, 23004935) — M2.3 link with Module 4 (Link 2).
 *
 * Proves that when a customer holds a seat, Module 4 charges the Module 2 dynamic price
 * instead of the fixed seat price. Uses the seeded show 1 (no test transaction, because
 * Module 4 prices seats in a separate transaction), and releases the hold afterwards.
 */
@SpringBootTest
class Module2PricingModule4LinkTest {

    @Autowired
    private HallOperationsServiceImpl hallOperationsService;

    @Autowired
    private BookingLifecycleService bookingService;

    @Autowired
    private Clock clock;

    @Test
    void tcM203h_module4ChargesTheModule2DynamicPrice() {
        int showId = 1;
        SeatMapResponse map = hallOperationsService.getSeatMap(showId);
        String seat = map.getRows().stream()
                .flatMap(row -> row.getSeats().stream())
                .filter(cell -> cell.getState() == SeatState.AVAILABLE)
                .map(SeatMapResponse.SeatCell::getSeatNo)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No available seat on seeded show 1"));

        BigDecimal expected = hallOperationsService.calculateDynamicPrice(showId, seat, LocalDateTime.now(clock));

        SeatHoldResponse hold = bookingService.createSeatHold(SeatHoldRequest.builder()
                .userId(1)
                .showId(showId)
                .seatNumbers(List.of(seat))
                .build());
        try {
            assertThat(hold.getSeatSubtotal()).isEqualByComparingTo(expected);
        } finally {
            bookingService.releaseSeatHold(hold.getHoldToken());
        }
    }
}
