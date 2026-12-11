package com.example.bookmyshow.Services;

import com.example.bookmyshow.Dtos.RequestDto.TicketRequestDto;
import com.example.bookmyshow.Dtos.ResponseDtos.TicketResponseDto;
import com.example.bookmyshow.Exception.NoUserFoundException;
import com.example.bookmyshow.Exception.ShowNotFound;
import com.example.bookmyshow.Models.Show;
import com.example.bookmyshow.Models.ShowSeat;
import com.example.bookmyshow.Models.Ticket;
import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.Repository.ShowRepository;
import com.example.bookmyshow.Repository.TicketRepository;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module4.enums.HoldStatus;
import com.example.bookmyshow.module4.model.SeatHold;
import com.example.bookmyshow.module4.repository.SeatHoldRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class TicketService {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ShowRepository showRepository;

    @Autowired
    private TicketRepository ticketRepository;

    @Autowired
    private SeatHoldRepository seatHoldRepository;

    @Autowired
    private Clock clock;

    @Transactional
    public TicketResponseDto bookTicket(TicketRequestDto ticketRequestDto)
            throws NoUserFoundException, ShowNotFound, Exception {

        int userId = ticketRequestDto.getUserId();
        Optional<User> userOptional = userRepository.findById(userId);
        if (userOptional.isEmpty()) {
            throw new NoUserFoundException("User Id is incorrect");
        }

        int showId = ticketRequestDto.getShowId();
        Optional<Show> showOptional = showRepository.findById(showId);
        if (showOptional.isEmpty()) {
            throw new ShowNotFound("Show is not found");
        }

        Show show = showOptional.get();

        boolean isValid = validateShowAvailability(show, ticketRequestDto.getRequestedSeats());
        if (!isValid) {
            throw new Exception("Requested Seats entered are not available");
        }

        Ticket ticket = new Ticket();
        int totalPrice = calculateTotalPrice(show, ticketRequestDto.getRequestedSeats());
        ticket.setTotalTicketsPrice(totalPrice);

        String bookedSeats = convertListToString(ticketRequestDto.getRequestedSeats());
        ticket.setBookedSeats(bookedSeats);

        User user = userOptional.get();
        ticket.setUser(user);
        ticket.setShow(show);

        ticket = ticketRepository.save(ticket);

        user.getTicketList().add(ticket);
        userRepository.save(user);

        show.getTicketList().add(ticket);
        showRepository.save(show);

        return createTicketReponseDto(show, ticket);
    }

    /**
     * Fixed upstream defect: reject null/empty seat lists, ghost seat numbers not belonging to the show,
     * unavailable seats and seats currently locked by an active Module 4 seat hold.
     */
    private boolean validateShowAvailability(Show show, List<String> requestedSeats) {
        if (requestedSeats == null || requestedSeats.isEmpty()) {
            return false;
        }
        Set<String> uniqueRequested = new HashSet<>(requestedSeats);
        if (uniqueRequested.size() != requestedSeats.size()) {
            return false;
        }

        Map<String, ShowSeat> seatMap = show.getShowSeatList().stream()
                .collect(Collectors.toMap(ShowSeat::getSeatNo, s -> s, (a, b) -> a));

        LocalDateTime now = LocalDateTime.now(clock);
        Set<String> activelyHeldSeats = new HashSet<>();
        for (SeatHold hold : seatHoldRepository.findByShowIdAndStatus(show.getId(), HoldStatus.ACTIVE)) {
            if (hold.getExpiresAt().isAfter(now)) {
                activelyHeldSeats.addAll(Arrays.asList(hold.getSeatNumbers().split(",")));
            }
        }

        for (String requestedSeat : uniqueRequested) {
            ShowSeat showSeat = seatMap.get(requestedSeat);
            if (showSeat == null || !showSeat.isAvailable() || activelyHeldSeats.contains(requestedSeat)) {
                return false;
            }
        }
        return true;
    }

    private int calculateTotalPrice(Show show, List<String> requestedSeats) {
        int totalPrice = 0;
        List<ShowSeat> showSeatList = show.getShowSeatList();
        for (ShowSeat showSeat : showSeatList) {
            if (requestedSeats.contains(showSeat.getSeatNo())) {
                totalPrice = totalPrice + showSeat.getPrice();
                showSeat.setAvailable(false);
            }
        }
        return totalPrice;
    }

    String convertListToString(List<String> seats) {
        StringBuilder result = new StringBuilder();
        for (String seatNo : seats) {
            result.append(seatNo).append(", ");
        }
        return result.toString();
    }

    private TicketResponseDto createTicketReponseDto(Show show, Ticket ticket) {
        return TicketResponseDto.builder()
                .bookedSeats(ticket.getBookedSeats())
                .location(show.getTheater().getLocation())
                .theaterName(show.getTheater().getName())
                .movieName(show.getMovie().getMovieName())
                .showDate(show.getDate())
                .showTime(show.getTime())
                .totalPrice(ticket.getTotalTicketsPrice())
                .build();
    }
}
