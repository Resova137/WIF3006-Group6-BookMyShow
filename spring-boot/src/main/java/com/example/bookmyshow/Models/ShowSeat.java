package com.example.bookmyshow.Models;

import com.example.bookmyshow.Enums.SeatType;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;

@Entity
@Table(name = "show_seats")
@Data
public class ShowSeat {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    private String seatNo;

    @Enumerated(value = EnumType.STRING)
    private SeatType seatType;

    private int price; // Price stored for each seat

    private boolean isAvailable;

    /**
     * Exact upstream field name preserved for zero-drift compatibility.
     * Lombok generates isFoodAttached() / setFoodAttached(boolean);
     * Jackson serialises this property as "foodAttached".
     */
    private boolean isFoodAttached;

    /**
     * Optimistic locking version paired with pessimistic row locking (Module 4 M4.1).
     */
    @Version
    private Long version;

    @ManyToOne
    @JoinColumn
    @JsonIgnore
    private Show show;
}
