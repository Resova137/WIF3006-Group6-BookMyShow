package com.example.bookmyshow;

import com.example.bookmyshow.module2.api.HallOperationsService;
import com.example.bookmyshow.module3.model.NotificationLog;
import com.example.bookmyshow.module3.model.WaitlistEntry;
import com.example.bookmyshow.module3.repository.NotificationLogRepository;
import com.example.bookmyshow.module3.repository.WaitlistEntryRepository;
import com.example.bookmyshow.module3.service.NotificationAnalyticsServiceImpl;
import com.example.bookmyshow.module4.model.BookingOrder;
import com.example.bookmyshow.module4.repository.BookingOrderRepository;
import com.example.bookmyshow.module5.api.AuthLoyaltyService;
import com.example.bookmyshow.Repository.ShowRepository;
import com.example.bookmyshow.Models.Show;
import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.Theater;
import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.Models.ShowSeat;

import java.util.ArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class NotificationAnalyticsServiceTest {

        private ShowRepository showRepository;
        private NotificationLogRepository notificationLogRepository;
        private WaitlistEntryRepository waitlistEntryRepository;
        private ObjectProvider<BookingOrderRepository> bookingOrderRepoProvider;
        private ObjectProvider<AuthLoyaltyService> authLoyaltyServiceProvider;
        private NotificationAnalyticsServiceImpl service;
        private ObjectProvider<HallOperationsService> hallOperationsServiceProvider;

        @SuppressWarnings("unchecked")
        @BeforeEach
        void setUp() {
                showRepository = mock(ShowRepository.class);
                notificationLogRepository = mock(NotificationLogRepository.class);
                waitlistEntryRepository = mock(WaitlistEntryRepository.class);
                bookingOrderRepoProvider = mock(ObjectProvider.class);
                authLoyaltyServiceProvider = mock(ObjectProvider.class);
                hallOperationsServiceProvider = mock(ObjectProvider.class);

                service = new NotificationAnalyticsServiceImpl(
                                showRepository,
                                notificationLogRepository,
                                waitlistEntryRepository,
                                bookingOrderRepoProvider,
                                authLoyaltyServiceProvider,
                                hallOperationsServiceProvider);
        }

        private Show createShow(int showId, int movieId, int theaterId) {
                Movie movie = new Movie();
                movie.setId(movieId);

                Theater theater = new Theater();
                theater.setId(theaterId);

                Show show = new Show();
                show.setId(showId);
                show.setMovie(movie);
                show.setTheater(theater);

                return show;
        }

        private BookingOrder createBooking(
                        int showId,
                        BookingStatus status,
                        String amount) {

                BookingOrder booking = new BookingOrder();
                booking.setShowId(showId);
                booking.setStatus(status);
                booking.setTotalPaid(new BigDecimal(amount));
                booking.setCreatedAt(LocalDateTime.now());

                return booking;
        }

        @Test
        void getBoxOfficeAnalytics_filtersByMovieId() {
                BookingOrderRepository bookingRepository = mock(BookingOrderRepository.class);

                when(bookingOrderRepoProvider.getIfAvailable())
                                .thenReturn(bookingRepository);

                when(showRepository.findAll()).thenReturn(List.of(
                                createShow(101, 1, 10),
                                createShow(102, 2, 10)));

                when(bookingRepository.findAllByOrderByCreatedAtDesc())
                                .thenReturn(List.of(
                                                createBooking(101, BookingStatus.CONFIRMED, "100"),
                                                createBooking(102, BookingStatus.CONFIRMED, "200")));

                when(hallOperationsServiceProvider.getIfAvailable())
                                .thenReturn(mock(HallOperationsService.class));

                Map<String, Object> result = service.getBoxOfficeAnalytics(null, null, 1, null);

                assertEquals(1, ((Number) result.get("confirmedBookings")).intValue());

                verify(hallOperationsServiceProvider.getIfAvailable())
                                .calculateHallOccupancyRate(101);

                verify(hallOperationsServiceProvider.getIfAvailable(), never())
                                .calculateHallOccupancyRate(102);
        }

        @Test
        void getBoxOfficeAnalytics_filtersByTheaterId() {
                BookingOrderRepository bookingRepository = mock(BookingOrderRepository.class);

                when(bookingOrderRepoProvider.getIfAvailable())
                                .thenReturn(bookingRepository);

                when(showRepository.findAll()).thenReturn(List.of(
                                createShow(101, 1, 10),
                                createShow(102, 1, 20)));

                when(bookingRepository.findAllByOrderByCreatedAtDesc())
                                .thenReturn(List.of(
                                                createBooking(101, BookingStatus.CONFIRMED, "100"),
                                                createBooking(102, BookingStatus.CONFIRMED, "200")));

                when(hallOperationsServiceProvider.getIfAvailable())
                                .thenReturn(mock(HallOperationsService.class));

                Map<String, Object> result = service.getBoxOfficeAnalytics(null, null, null, 10);

                assertEquals(1, ((Number) result.get("confirmedBookings")).intValue());

                verify(hallOperationsServiceProvider.getIfAvailable())
                                .calculateHallOccupancyRate(101);

                verify(hallOperationsServiceProvider.getIfAvailable(), never())
                                .calculateHallOccupancyRate(102);
        }

        @Test
        void getBoxOfficeAnalytics_excludesCancelledOnlyShowsFromOccupancy() {
                BookingOrderRepository bookingRepository = mock(BookingOrderRepository.class);

                HallOperationsService hallService = mock(HallOperationsService.class);

                when(bookingOrderRepoProvider.getIfAvailable())
                                .thenReturn(bookingRepository);

                when(hallOperationsServiceProvider.getIfAvailable())
                                .thenReturn(hallService);

                when(bookingRepository.findAllByOrderByCreatedAtDesc())
                                .thenReturn(List.of(
                                                createBooking(101, BookingStatus.CONFIRMED, "100"),
                                                createBooking(102, BookingStatus.CANCELLED, "100")));

                when(hallService.calculateHallOccupancyRate(101))
                                .thenReturn(80.0);

                when(hallService.calculateHallOccupancyRate(102))
                                .thenReturn(20.0);

                Map<String, Object> result = service.getBoxOfficeAnalytics(null, null, null, null);

                assertEquals(1, ((Number) result.get("confirmedBookings")).intValue());
                assertEquals(1, ((Number) result.get("cancelledBookings")).intValue());

                verify(hallService).calculateHallOccupancyRate(101);
                verify(hallService, never()).calculateHallOccupancyRate(102);

                assertEquals(80.0,
                                ((Number) result.get("averageOccupancyRate")).doubleValue(),
                                0.01);
        }

        @Test
        void dispatchSimulatedNotification_savesSandboxLog() {
                when(notificationLogRepository.save(any(NotificationLog.class)))
                                .thenAnswer(inv -> inv.getArgument(0));

                Map<String, Object> result = service.dispatchSimulatedNotification(
                                1, "email", "now_showing", "Dune is now showing!");

                assertEquals("EMAIL", result.get("channel"));
                assertEquals("NOW_SHOWING", result.get("eventType"));
                assertEquals("SIMULATED_SENT", result.get("status"));
                assertTrue(result.get("message").toString().contains("[SIMULATED / SANDBOX]"));
                verify(notificationLogRepository, times(1)).save(any(NotificationLog.class));
        }

        @Test
        void joinWaitlist_enrolsNewUser() {
                // Arrange: create an existing show with no available seats
                Show show = new Show();

                ShowSeat seat = new ShowSeat();
                seat.setSeatNo("A1");
                seat.setAvailable(false);
                seat.setPrice(100);
                seat.setShow(show);

                show.setShowSeatList(new ArrayList<>(List.of(seat)));

                when(showRepository.findByIdForUpdate(10))
                                .thenReturn(Optional.of(show));

                when(waitlistEntryRepository
                                .findByUserIdAndShowIdAndStatus(1, 10, "WAITING"))
                                .thenReturn(Optional.empty());

                when(waitlistEntryRepository.save(any(WaitlistEntry.class)))
                                .thenAnswer(inv -> inv.getArgument(0));

                // Act
                Map<String, Object> result = service.joinWaitlist(1, 10);

                // Assert
                assertEquals(1, result.get("userId"));
                assertEquals(10, result.get("showId"));
                assertEquals("WAITING", result.get("status"));
                assertEquals(false, result.get("alreadyEnrolled"));

                verify(showRepository).findByIdForUpdate(10);
                verify(waitlistEntryRepository).save(any(WaitlistEntry.class));
        }

        @Test
        void notifyWaitlistOnSeatRelease_notifiesWaitingUsersAndDispatchesAlert() {
                WaitlistEntry entry = new WaitlistEntry(2, 10);
                when(waitlistEntryRepository.findByShowIdAndStatusOrderByJoinedAtAsc(10, "WAITING"))
                                .thenReturn(List.of(entry));
                when(waitlistEntryRepository.save(any(WaitlistEntry.class)))
                                .thenAnswer(inv -> inv.getArgument(0));
                when(notificationLogRepository.save(any(NotificationLog.class)))
                                .thenAnswer(inv -> inv.getArgument(0));

                List<Map<String, Object>> alerts = service.notifyWaitlistOnSeatRelease(10, 1);
                assertEquals(1, alerts.size());
                assertEquals("NOTIFIED", entry.getStatus());
                assertEquals("SEAT_RELEASE", alerts.get(0).get("eventType"));
        }

        @Test
        void getBoxOfficeAnalytics_handlesMissingBookingRepoGracefully() {
                when(bookingOrderRepoProvider.getIfAvailable()).thenReturn(null);

                Map<String, Object> result = service.getBoxOfficeAnalytics(
                                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), null, null);

                assertEquals("booking data unavailable", result.get("status"));
                assertEquals(0.0, result.get("totalRevenue"));
        }

        @Test
        void getDemandAndCancellationTrends_handlesMissingBookingRepoGracefully() {
                when(bookingOrderRepoProvider.getIfAvailable()).thenReturn(null);

                Map<String, Object> result = service.getDemandAndCancellationTrends(
                                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31));

                assertEquals("booking data unavailable", result.get("status"));
                assertEquals("N/A", result.get("peakHour"));
        }

        @Test
        void exportBoxOfficeReport_generatesCsvAndPdfBytes() {
                when(bookingOrderRepoProvider.getIfAvailable()).thenReturn(null);

                byte[] csvBytes = service.exportBoxOfficeReport("csv", LocalDate.of(2026, 12, 1),
                                LocalDate.of(2026, 12, 31));
                String csv = new String(csvBytes, StandardCharsets.UTF_8);
                assertTrue(csv.contains("FromDate,ToDate,Status"));

                byte[] pdfBytes = service.exportBoxOfficeReport("pdf", LocalDate.of(2026, 12, 1),
                                LocalDate.of(2026, 12, 31));
                String pdf = new String(pdfBytes, StandardCharsets.US_ASCII);
                assertTrue(pdf.startsWith("%PDF-1.4"));
        }

        @Test
        void getBoxOfficeAnalytics_calculatesAverageOccupancyForUniqueShows() {
                BookingOrderRepository bookingRepository = mock(BookingOrderRepository.class);
                HallOperationsService hallService = mock(HallOperationsService.class);

                when(bookingOrderRepoProvider.getIfAvailable()).thenReturn(bookingRepository);
                when(hallOperationsServiceProvider.getIfAvailable()).thenReturn(hallService);

                BookingOrder booking1 = mock(BookingOrder.class);
                when(booking1.getShowId()).thenReturn(101);
                when(booking1.getCreatedAt()).thenReturn(LocalDateTime.of(2026, 12, 10, 10, 0));
                when(booking1.getTotalPaid()).thenReturn(new BigDecimal("100.00"));
                when(booking1.getMovieName()).thenReturn("Movie A");
                when(booking1.getTheaterName()).thenReturn("Hall A");

                BookingOrder booking2 = mock(BookingOrder.class);
                when(booking2.getShowId()).thenReturn(101);
                when(booking2.getCreatedAt()).thenReturn(LocalDateTime.of(2026, 12, 10, 11, 0));
                when(booking2.getTotalPaid()).thenReturn(new BigDecimal("100.00"));
                when(booking2.getMovieName()).thenReturn("Movie A");
                when(booking2.getTheaterName()).thenReturn("Hall A");

                BookingOrder booking3 = mock(BookingOrder.class);
                when(booking3.getShowId()).thenReturn(102);
                when(booking3.getCreatedAt()).thenReturn(LocalDateTime.of(2026, 12, 11, 10, 0));
                when(booking3.getTotalPaid()).thenReturn(new BigDecimal("200.00"));
                when(booking3.getMovieName()).thenReturn("Movie B");
                when(booking3.getTheaterName()).thenReturn("Hall B");

                when(bookingRepository.findAllByOrderByCreatedAtDesc())
                                .thenReturn(List.of(booking1, booking2, booking3));

                when(hallService.calculateHallOccupancyRate(101)).thenReturn(80.0);
                when(hallService.calculateHallOccupancyRate(102)).thenReturn(60.0);

                Map<String, Object> result = service.getBoxOfficeAnalytics(
                                LocalDate.of(2026, 12, 1),
                                LocalDate.of(2026, 12, 31),
                                null,
                                null);

                assertEquals("OK", result.get("status"));
                assertEquals(true, result.get("occupancyAvailable"));
                assertEquals(70.0, result.get("averageOccupancyRate"));
                assertEquals(2, result.get("occupancyShowCount"));

                verify(hallService, times(1)).calculateHallOccupancyRate(101);
                verify(hallService, times(1)).calculateHallOccupancyRate(102);
        }

        @Test
        void getBoxOfficeAnalytics_handlesNoBookingRecords() {
                BookingOrderRepository bookingRepository = mock(BookingOrderRepository.class);
                HallOperationsService hallService = mock(HallOperationsService.class);

                when(bookingOrderRepoProvider.getIfAvailable()).thenReturn(bookingRepository);
                when(hallOperationsServiceProvider.getIfAvailable()).thenReturn(hallService);
                when(bookingRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of());

                Map<String, Object> result = service.getBoxOfficeAnalytics(
                                LocalDate.of(2026, 12, 1),
                                LocalDate.of(2026, 12, 31),
                                null,
                                null);

                assertEquals("OK", result.get("status"));
                assertEquals(false, result.get("occupancyAvailable"));
                assertNull(result.get("averageOccupancyRate"));
                assertEquals(0, result.get("occupancyShowCount"));

                verifyNoInteractions(hallService);
        }

        @Test
        void getBoxOfficeAnalytics_handlesUnavailableM2Service() {
                BookingOrderRepository bookingRepository = mock(BookingOrderRepository.class);

                when(bookingOrderRepoProvider.getIfAvailable()).thenReturn(bookingRepository);
                when(hallOperationsServiceProvider.getIfAvailable()).thenReturn(null);

                BookingOrder booking = mock(BookingOrder.class);
                when(booking.getShowId()).thenReturn(101);
                when(booking.getCreatedAt()).thenReturn(LocalDateTime.of(2026, 12, 10, 10, 0));
                when(booking.getTotalPaid()).thenReturn(new BigDecimal("150.00"));
                when(booking.getMovieName()).thenReturn("Movie A");
                when(booking.getTheaterName()).thenReturn("Hall A");

                when(bookingRepository.findAllByOrderByCreatedAtDesc())
                                .thenReturn(List.of(booking));

                Map<String, Object> result = service.getBoxOfficeAnalytics(
                                LocalDate.of(2026, 12, 1),
                                LocalDate.of(2026, 12, 31),
                                null,
                                null);

                assertEquals("OK", result.get("status"));
                assertEquals(150.0, result.get("totalRevenue"));
                assertEquals(false, result.get("occupancyAvailable"));
                assertNull(result.get("averageOccupancyRate"));
                assertEquals(0, result.get("occupancyShowCount"));
        }
}