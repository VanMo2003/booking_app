package com.vanmo.booking_app_be.repository;

import java.util.Date;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.vanmo.booking_app_be.entity.InvalidatedToken;

@Repository
public interface InvalidatedRepository extends JpaRepository<InvalidatedToken, String> {

    /** Revocations no token can need any more; see {@code InvalidatedTokenCleanupScheduler} for the cutoff. */
    @Modifying
    @Transactional
    @Query("delete from InvalidatedToken t where t.expiryTime < :before")
    int deleteExpiredBefore(@Param("before") Date before);
}
