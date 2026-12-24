package com.example.bookmyshow;

import com.example.bookmyshow.Models.Show;
import com.example.bookmyshow.Models.ShowSeat;
import com.example.bookmyshow.Repository.ShowRepository;
import com.example.bookmyshow.module3.api.NotificationAnalyticsService;
import com.example.bookmyshow.module3.model.WaitlistEntry;
import com.example.bookmyshow.module3.repository.WaitlistEntryRepository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:bmsdb_waitlist_concurrency;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WaitlistConcurrencyTest {

    @Autowired
    private NotificationAnalyticsService notificationAnalyticsService;

    @Autowired
    private ShowRepository showRepository;

    @Autowired
    private WaitlistEntryRepository waitlistEntryRepository;

    @Test
    void concurrentJoinWaitlist_sameUserAndShow_createsOnlyOneEntry()
            throws Exception {

        // Create a sold-out show.
        Show show = new Show();
        show.setTime(LocalTime.of(19, 0));
        show.setDate(new Date());

        ShowSeat seat = new ShowSeat();
        seat.setSeatNo("A1");
        seat.setAvailable(false);
        seat.setPrice(100);
        seat.setShow(show);

        show.setShowSeatList(new ArrayList<>(List.of(seat)));

        show = showRepository.saveAndFlush(show);

        final int showId = show.getId();
        final int userId = 99001;

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<Map<String, Object>> first = executor.submit(() -> {
                ready.countDown();
                start.await();
                return notificationAnalyticsService.joinWaitlist(userId, showId);
            });

            Future<Map<String, Object>> second = executor.submit(() -> {
                ready.countDown();
                start.await();
                return notificationAnalyticsService.joinWaitlist(userId, showId);
            });

            // Wait until both threads are ready before releasing them.
            assertTrue(ready.await(10, TimeUnit.SECONDS));

            start.countDown();

            Map<String, Object> result1 = first.get(15, TimeUnit.SECONDS);
            Map<String, Object> result2 = second.get(15, TimeUnit.SECONDS);

            // Exactly one request should create the entry.
            List<WaitlistEntry> waitingEntries = waitlistEntryRepository
                    .findByShowIdAndStatusOrderByJoinedAtAsc(
                            showId, "WAITING");

            assertEquals(1, waitingEntries.size());

            // One response should be a new enrolment.
            // The other should identify the existing enrolment.
            List<Boolean> alreadyEnrolled = List.of(
                    (Boolean) result1.get("alreadyEnrolled"),
                    (Boolean) result2.get("alreadyEnrolled"));

            assertTrue(alreadyEnrolled.contains(false));
            assertTrue(alreadyEnrolled.contains(true));

            assertEquals(result1.get("waitlistId"), result2.get("waitlistId"));

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void joinWaitlist_whenSeatsAreStillAvailable_rejectsRequest() {

        Show show = new Show();
        show.setTime(LocalTime.of(20, 0));
        show.setDate(new Date());

        ShowSeat seat = new ShowSeat();
        seat.setSeatNo("A1");
        seat.setAvailable(true);
        seat.setPrice(100);
        seat.setShow(show);

        show.setShowSeatList(new ArrayList<>(List.of(seat)));
        show = showRepository.saveAndFlush(show);

        final int showId = show.getId();

        assertThrows(
                IllegalStateException.class,
                () -> notificationAnalyticsService.joinWaitlist(99002, showId));

        assertTrue(
                waitlistEntryRepository
                        .findByShowIdAndStatusOrderByJoinedAtAsc(showId, "WAITING")
                        .isEmpty());
    }

}
