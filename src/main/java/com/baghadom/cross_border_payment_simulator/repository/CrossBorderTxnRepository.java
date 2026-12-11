package com.baghadom.cross_border_payment_simulator.repository;

import com.baghadom.cross_border_payment_simulator.entity.CrossBorderTxn;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CrossBorderTxnRepository extends JpaRepository<CrossBorderTxn, UUID> {

    Optional<CrossBorderTxn> findByIdempotencyKey(String idempotencyKey);

    List<CrossBorderTxn> findByStatusAndSettleAfterLessThanEqual(String status, LocalDateTime cutoff);

    List<CrossBorderTxn> findByStatusOrderByCreatedAtAsc(String status);

    List<CrossBorderTxn> findAllByOrderByCreatedAtAsc();

    long countBySenderAndCreatedAtAfter(String sender, LocalDateTime since);
}
