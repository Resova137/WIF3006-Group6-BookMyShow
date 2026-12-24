package com.example.bookmyshow.module5.repository;

import com.example.bookmyshow.module5.enums.Role;
import com.example.bookmyshow.module5.model.UserAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserAccountRepository extends JpaRepository<UserAccount, Integer> {

    Optional<UserAccount> findByEmail(String email);

    boolean existsByEmail(String email);

    long countByRoleAndActiveTrue(Role role);

    @Query("select a from UserAccount a join fetch a.user order by a.userId")
    List<UserAccount> findAllWithProfile();

    /** Checks the upstream users table too, so a registration cannot reuse an email of an existing profile. */
    @Query("select count(u) > 0 from User u where lower(u.email) = :email")
    boolean existsUpstreamUserWithEmail(@Param("email") String normalisedEmail);
}
