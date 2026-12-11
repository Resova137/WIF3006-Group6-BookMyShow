package com.example.bookmyshow.module4.repository;

import com.example.bookmyshow.module4.model.ConcessionItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ConcessionItemRepository extends JpaRepository<ConcessionItem, Long> {

    Optional<ConcessionItem> findByCodeIgnoreCase(String code);

    List<ConcessionItem> findByAvailableTrueOrderByUnitPriceAsc();
}
