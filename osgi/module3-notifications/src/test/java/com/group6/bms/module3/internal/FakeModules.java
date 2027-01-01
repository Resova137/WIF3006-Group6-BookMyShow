package com.group6.bms.module3.internal;

import com.group6.bms.api.dto.BookingModels.*;
import com.group6.bms.api.module4.BookingLifecycleService;

import java.math.BigDecimal;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

final class FakeModules {

    private FakeModules() {
    }

    static void inject(Object target, String fieldName, Object value)
            throws Exception {

        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

    static class FakeBookingService implements BookingLifecycleService {

        List<ShowInfo> shows = List.of();
        List<CheckoutReceipt> bookings = List.of();

        @Override
        public List<ShowInfo> listShows() {
            return shows;
        }

        @Override
        public List<CheckoutReceipt> listBookings() {
            return bookings;
        }

        @Override
        public SeatHoldDto createSeatHold(
                int userId, int showId,
                List<String> seats, Long ttl) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SeatHoldDto getSeatHold(String token) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SeatHoldDto releaseSeatHold(String token) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int expireStaleHolds() {
            return 0;
        }

        @Override
        public PromoCheckResult validatePromo(
                String code, BigDecimal subtotal,
                boolean hasCombo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CheckoutReceipt checkout(
                String token, String method,
                String details, String promo,
                Map<String, Integer> combos, int points) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CancelReceipt cancelBooking(
                String reference, String reason,
                boolean cinemaInitiated) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ConcessionDto> listConcessions() {
            return List.of();
        }

        @Override
        public PolicySnapshot getPolicy() {
            throw new UnsupportedOperationException();
        }
    }
}