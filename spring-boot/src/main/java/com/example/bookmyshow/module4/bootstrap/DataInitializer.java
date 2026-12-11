package com.example.bookmyshow.module4.bootstrap;

import com.example.bookmyshow.Enums.Genre;
import com.example.bookmyshow.Enums.Language;
import com.example.bookmyshow.Enums.SeatType;
import com.example.bookmyshow.Models.*;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.ShowRepository;
import com.example.bookmyshow.Repository.TheaterRepository;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module4.enums.DiscountType;
import com.example.bookmyshow.module4.model.ConcessionItem;
import com.example.bookmyshow.module4.model.PromoCode;
import com.example.bookmyshow.module4.repository.ConcessionItemRepository;
import com.example.bookmyshow.module4.repository.PromoCodeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Seeds deterministic sample data on start-up so Spring Boot starts ready for immediate live demos and tests:
 * - 2 sample users, 1 cinema hall with 12 seats (6 Classic RM18, 6 Premium RM28), 2 movies
 * - 3 future shows (+48h, +6h, +1h) covering all three M4.4 refund tiers (80%, 50%, 0%)
 * - 3 F&B combos (COMBO_POPCORN, COMBO_COUPLE, COMBO_FAMILY)
 * - 5 promo codes (WELCOME10, WEEKEND20, COMBO15 + negative test codes EXPIRED50 and LIMIT0)
 */
@Component
public class DataInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    private final UserRepository userRepository;
    private final MovieRepository movieRepository;
    private final TheaterRepository theaterRepository;
    private final ShowRepository showRepository;
    private final ConcessionItemRepository concessionItemRepository;
    private final PromoCodeRepository promoCodeRepository;
    private final Clock clock;

    public DataInitializer(
            UserRepository userRepository,
            MovieRepository movieRepository,
            TheaterRepository theaterRepository,
            ShowRepository showRepository,
            ConcessionItemRepository concessionItemRepository,
            PromoCodeRepository promoCodeRepository,
            Clock clock) {
        this.userRepository = userRepository;
        this.movieRepository = movieRepository;
        this.theaterRepository = theaterRepository;
        this.showRepository = showRepository;
        this.concessionItemRepository = concessionItemRepository;
        this.promoCodeRepository = promoCodeRepository;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (showRepository.count() > 0) {
            return;
        }

        LocalDateTime now = LocalDateTime.now(clock);

        // 1. Users
        User u1 = User.builder().name("Niu Bingkun").age(22).mobNo("0123456789").email("bingkun@um.edu.my").build();
        User u2 = User.builder().name("Elysia Yung").age(21).mobNo("0198765432").email("elysia@um.edu.my").build();
        userRepository.saveAll(List.of(u1, u2));

        // 2. Theater & TheaterSeats
        Theater theater = Theater.builder()
                .name("GSC Mid Valley Megamall")
                .location("Kuala Lumpur")
                .theaterSeatList(new ArrayList<>())
                .showList(new ArrayList<>())
                .build();
        for (char c = 'A'; c <= 'F'; c++) {
            TheaterSeat classic = new TheaterSeat();
            classic.setSeatNo("1" + c);
            classic.setSeatType(SeatType.CLASSIC);
            classic.setTheater(theater);
            theater.getTheaterSeatList().add(classic);
        }
        for (char c = 'A'; c <= 'F'; c++) {
            TheaterSeat premium = new TheaterSeat();
            premium.setSeatNo("2" + c);
            premium.setSeatType(SeatType.PREMIUM);
            premium.setTheater(theater);
            theater.getTheaterSeatList().add(premium);
        }
        theater = theaterRepository.save(theater);

        // 3. Movies
        Movie dune = Movie.builder()
                .movieName("Dune: Part Two")
                .duration(166)
                .rating(8.8)
                .releaseDate(Date.from(now.minusDays(30).atZone(clock.getZone()).toInstant()))
                .genre(Genre.SCIFICTION)
                .language(Language.ENGLISH)
                .showList(new ArrayList<>())
                .build();
        Movie interstellar = Movie.builder()
                .movieName("Interstellar IMAX")
                .duration(169)
                .rating(9.0)
                .releaseDate(Date.from(now.minusDays(60).atZone(clock.getZone()).toInstant()))
                .genre(Genre.SCIFICTION)
                .language(Language.ENGLISH)
                .showList(new ArrayList<>())
                .build();
        movieRepository.saveAll(List.of(dune, interstellar));

        // 4. Three Future Shows covering all 3 refund policy tiers (+48h -> 80%, +6h -> 50%, +1h -> 0%)
        createSeedShow(dune, theater, now.plusHours(48).plusMinutes(5));
        createSeedShow(dune, theater, now.plusHours(6).plusMinutes(5));
        createSeedShow(interstellar, theater, now.plusHours(1).plusMinutes(5));

        // 5. F&B Concession Combos (M4.5)
        concessionItemRepository.saveAll(List.of(
                ConcessionItem.builder()
                        .code("COMBO_POPCORN")
                        .name("Popcorn Regular Combo")
                        .description("1 Large Caramel Popcorn + 1 Regular Soft Drink")
                        .unitPrice(new BigDecimal("15.00"))
                        .available(true)
                        .build(),
                ConcessionItem.builder()
                        .code("COMBO_COUPLE")
                        .name("Couple Sharing Combo")
                        .description("1 Large Popcorn + 2 Soft Drinks + Cheesy Nachos")
                        .unitPrice(new BigDecimal("28.00"))
                        .available(true)
                        .build(),
                ConcessionItem.builder()
                        .code("COMBO_FAMILY")
                        .name("Family Feast Combo")
                        .description("2 Large Popcorns + 4 Soft Drinks + 2 Hotdogs")
                        .unitPrice(new BigDecimal("48.00"))
                        .available(true)
                        .build()
        ));

        // 6. Promo Codes (M4.2 — 3 valid + 2 negative-test promos)
        promoCodeRepository.saveAll(List.of(
                PromoCode.builder()
                        .code("WELCOME10")
                        .description("10% off orders of RM 20 or more")
                        .discountType(DiscountType.PERCENTAGE)
                        .discountValue(new BigDecimal("10.00"))
                        .minSpend(new BigDecimal("20.00"))
                        .requiresCombo(false)
                        .validFrom(now.minusDays(1))
                        .validUntil(now.plusDays(90))
                        .maxUses(100)
                        .usedCount(0)
                        .active(true)
                        .build(),
                PromoCode.builder()
                        .code("WEEKEND20")
                        .description("20% off orders of RM 40 or more")
                        .discountType(DiscountType.PERCENTAGE)
                        .discountValue(new BigDecimal("20.00"))
                        .minSpend(new BigDecimal("40.00"))
                        .requiresCombo(false)
                        .validFrom(now.minusDays(1))
                        .validUntil(now.plusDays(90))
                        .maxUses(50)
                        .usedCount(0)
                        .active(true)
                        .build(),
                PromoCode.builder()
                        .code("COMBO15")
                        .description("RM 5.00 off when bundled with any F&B combo (min spend RM 15)")
                        .discountType(DiscountType.FIXED_AMOUNT)
                        .discountValue(new BigDecimal("5.00"))
                        .minSpend(new BigDecimal("15.00"))
                        .requiresCombo(true)
                        .validFrom(now.minusDays(1))
                        .validUntil(now.plusDays(90))
                        .maxUses(100)
                        .usedCount(0)
                        .active(true)
                        .build(),
                PromoCode.builder()
                        .code("EXPIRED50")
                        .description("Expired 50% campaign (negative test)")
                        .discountType(DiscountType.PERCENTAGE)
                        .discountValue(new BigDecimal("50.00"))
                        .minSpend(new BigDecimal("10.00"))
                        .requiresCombo(false)
                        .validFrom(now.minusDays(30))
                        .validUntil(now.minusDays(1))
                        .maxUses(100)
                        .usedCount(0)
                        .active(true)
                        .build(),
                PromoCode.builder()
                        .code("LIMIT0")
                        .description("Quota exhausted 15% promo (negative test)")
                        .discountType(DiscountType.PERCENTAGE)
                        .discountValue(new BigDecimal("15.00"))
                        .minSpend(new BigDecimal("10.00"))
                        .requiresCombo(false)
                        .validFrom(now.minusDays(1))
                        .validUntil(now.plusDays(30))
                        .maxUses(1)
                        .usedCount(1)
                        .active(true)
                        .build()
        ));

        log.info("Seeded BookMyShow Extended starter dataset: 2 users, 1 theatre (12 seats), 2 movies, 3 tiered shows (+48h/+6h/+1h), 3 F&B combos and 5 promo codes.");
    }

    private void createSeedShow(Movie movie, Theater theater, LocalDateTime showDateTime) {
        Show show = Show.builder()
                .movie(movie)
                .theater(theater)
                .date(Date.from(showDateTime.toLocalDate().atStartOfDay(clock.getZone()).toInstant()))
                .time(showDateTime.toLocalTime().withSecond(0).withNano(0))
                .showSeatList(new ArrayList<>())
                .ticketList(new ArrayList<>())
                .build();

        for (TheaterSeat ts : theater.getTheaterSeatList()) {
            ShowSeat ss = new ShowSeat();
            ss.setSeatNo(ts.getSeatNo());
            ss.setSeatType(ts.getSeatType());
            ss.setPrice(ts.getSeatType() == SeatType.CLASSIC ? 18 : 28);
            ss.setAvailable(true);
            ss.setFoodAttached(false);
            ss.setShow(show);
            show.getShowSeatList().add(ss);
        }
        showRepository.save(show);
    }
}
