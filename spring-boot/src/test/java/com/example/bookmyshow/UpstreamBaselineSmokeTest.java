package com.example.bookmyshow;

import com.example.bookmyshow.Dtos.RequestDto.*;
import com.example.bookmyshow.Enums.Genre;
import com.example.bookmyshow.Enums.Language;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalTime;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Smoke test verifying all 11 upstream BookMyShow baseline endpoints continue functioning
 * on embedded H2 (MySQL mode) plus regression checks for fixed upstream defects.
 */
@SpringBootTest
@AutoConfigureMockMvc
class UpstreamBaselineSmokeTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void allElevenUpstreamEndpointsWorkAndBugFixesHold() throws Exception {
        // 1. POST /user/add
        AddUserDto userDto = new AddUserDto();
        userDto.setName("Smoke Tester");
        userDto.setAge(35);
        userDto.setMobNo("0112233445");
        userDto.setEmailId("smoke@um.edu.my");
        mockMvc.perform(post("/user/add")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(userDto)))
                .andExpect(status().isCreated())
                .andExpect(content().string(containsString("User has been added")));

        // 2. GET /user/getOlderUser
        mockMvc.perform(get("/user/getOlderUser"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.statusCode").value("200"))
                .andExpect(jsonPath("$.name").value("Smoke Tester"));

        // 3. GET /user/findUsersGreaterThanAAge
        mockMvc.perform(get("/user/findUsersGreaterThanAAge").param("age", "20"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(1))));

        // 4. POST /movie/add
        MovieEntryDto movieDto = new MovieEntryDto();
        movieDto.setMovieName("Baseline Test Movie");
        movieDto.setDuration(120);
        movieDto.setRating(8.2);
        movieDto.setReleaseDate(new Date());
        movieDto.setGenre(Genre.ACTION);
        movieDto.setLanguage(Language.ENGLISH);
        mockMvc.perform(post("/movie/add")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(movieDto)))
                .andExpect(status().isCreated())
                .andExpect(content().string(containsString("Movie added successfully")));

        // 5. POST /theater/add
        TheaterEntryDto theaterDto = new TheaterEntryDto();
        theaterDto.setName("TGV KLCC");
        theaterDto.setLocation("KLCC Suria");
        mockMvc.perform(post("/theater/add")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(theaterDto)))
                .andExpect(status().isCreated());

        // 6. POST /theater/addTheaterSeats
        TheaterSeatsEntryDto theaterSeatsDto = new TheaterSeatsEntryDto();
        theaterSeatsDto.setLocation("KLCC Suria");
        theaterSeatsDto.setNoOfSeatsIn1Row(2);
        theaterSeatsDto.setNofOfClassicSeats(2);
        theaterSeatsDto.setNoOfPremiumSeats(2);
        mockMvc.perform(post("/theater/addTheaterSeats")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(theaterSeatsDto)))
                .andExpect(status().isCreated());

        // 7. POST /show/add (uses seeded movieId=1 and theaterId=1)
        AddShowDto showDto = new AddShowDto();
        showDto.setMovieId(1);
        showDto.setTheaterId(1);
        showDto.setShowStartTime(LocalTime.of(20, 0));
        showDto.setShowDate(new Date());
        String addShowResult = mockMvc.perform(post("/show/add")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(showDto)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        int createdShowId = Integer.parseInt(addShowResult.replaceAll("\\D+", ""));

        // 8. POST /show/associate-seats
        ShowSeatsDto showSeatsDto = new ShowSeatsDto();
        showSeatsDto.setShowId(createdShowId);
        showSeatsDto.setPriceForClassicSeats(18);
        showSeatsDto.setPriceForPremiumSeats(28);
        mockMvc.perform(post("/show/associate-seats")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(showSeatsDto)))
                .andExpect(status().isCreated());

        // 9. GET /show/most-recommended-movie-name (exercises H2 MODE=MySQL native LIMIT 1 query)
        mockMvc.perform(get("/show/most-recommended-movie-name"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(emptyOrNullString())));

        // 10a. Regression check: Ghost seat "99Z" must be rejected and TicketResponseDto.responseMessage populated!
        TicketRequestDto ghostTicket = new TicketRequestDto();
        ghostTicket.setUserId(1);
        ghostTicket.setShowId(createdShowId);
        ghostTicket.setRequestedSeats(List.of("99Z"));
        mockMvc.perform(post("/ticket/book-ticket")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(ghostTicket)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.responseMessage", containsString("not available")));

        // 10b. POST /ticket/book-ticket (valid seat) — verifies TicketResponseDto.responseMessage fix
        TicketRequestDto validTicket = new TicketRequestDto();
        validTicket.setUserId(1);
        validTicket.setShowId(createdShowId);
        validTicket.setRequestedSeats(List.of("1A"));
        mockMvc.perform(post("/ticket/book-ticket")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validTicket)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.responseMessage").value("Ticket booked successfully"))
                .andExpect(jsonPath("$.totalPrice").value(18));

        // 11. GET /movie/totalCollection/{movieId}
        mockMvc.perform(get("/movie/totalCollection/1"))
                .andExpect(status().isCreated())
                .andExpect(content().string(notNullValue()));
    }

    @Test
    void getOlderUserIgnoresNullAgeModule5Registrations() throws Exception {
        // Register a Module 5 customer with optional age omitted (stored as NULL in shared users table)
        Map<String, Object> registerPayload = Map.of(
                "name", "Null Age Customer",
                "email", "null-age-" + UUID.randomUUID() + "@um.edu.my",
                "password", "SecurePass123"
        );
        mockMvc.perform(post("/api/v1/module5/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registerPayload)))
                .andExpect(status().isCreated());

        // Regression check: GET /user/getOlderUser must ignore null-age rows instead of throwing NullPointerException
        mockMvc.perform(get("/user/getOlderUser"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.statusCode").value("200"))
                .andExpect(jsonPath("$.statusMessage").value("SUCCESS"))
                .andExpect(jsonPath("$.age", greaterThan(0)));

        // Native SQL age query must also remain unaffected by null-age rows
        mockMvc.perform(get("/user/findUsersGreaterThanAAge").param("age", "1"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(1))));
    }
}
