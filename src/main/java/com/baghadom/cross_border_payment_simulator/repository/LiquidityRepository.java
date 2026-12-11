package com.baghadom.cross_border_payment_simulator.repository;

import com.baghadom.cross_border_payment_simulator.entity.LiquidityPool;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface LiquidityRepository extends JpaRepository<LiquidityPool, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from LiquidityPool p where p.currency = :ccy")
    Optional<LiquidityPool> findForUpdate(@Param("ccy") String currency);
}
