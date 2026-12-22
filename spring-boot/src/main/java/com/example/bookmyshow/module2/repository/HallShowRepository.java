// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.repository;

import com.example.bookmyshow.Models.Show;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * Module 2 read access to shows, looked up by hall (theater).
 */
public interface HallShowRepository extends JpaRepository<Show, Integer> {

    /** All shows scheduled in one hall. */
    List<Show> findByTheater_Id(int theaterId);
}
