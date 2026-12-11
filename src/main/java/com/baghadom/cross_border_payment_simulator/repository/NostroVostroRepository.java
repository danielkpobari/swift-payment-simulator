package com.baghadom.cross_border_payment_simulator.repository;

import com.baghadom.cross_border_payment_simulator.entity.NostroVostroAccount;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NostroVostroRepository extends JpaRepository<NostroVostroAccount, UUID> {

    Optional<NostroVostroAccount> findByOwnerBicAndCorrespondentBicAndCurrency(
            String ownerBic, String correspondentBic, String currency);

    /** SELECT ... FOR UPDATE: serialises concurrent debits on the same account. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from NostroVostroAccount a where a.ownerBic = :owner "
            + "and a.correspondentBic = :corr and a.currency = :ccy")
    Optional<NostroVostroAccount> findForUpdate(@Param("owner") String owner,
                                                @Param("corr") String corr,
                                                @Param("ccy") String ccy);

    List<NostroVostroAccount> findByOwnerBic(String ownerBic);
}
