package com.sentinelpay.backend.user.repository;

import com.sentinelpay.backend.user.entity.User;
import com.sentinelpay.backend.user.enums.UserRole;
import com.sentinelpay.backend.user.enums.UserStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {

    @Query("select u from User u where lower(u.email) = lower(:email)")
    Optional<User> findByEmail(@Param("email") String email);

    @Query("select count(u) > u from User u where lower(u.email) = lower(:email)")
    Optional<Long> countByEmail(@Param("email") String email);

}