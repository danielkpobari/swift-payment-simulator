package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.entity.NostroVostroAccount;
import com.baghadom.cross_border_payment_simulator.exception.PaymentException;
import com.baghadom.cross_border_payment_simulator.repository.NostroVostroRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class NostroVostroService {

    private final NostroVostroRepository repo;
    private final EntityManager entityManager;

    /**
     * Locks every account on the route in a fixed order (owner, correspondent, currency), so two
     * payments crossing the same accounts can't deadlock. Locks are held until the transaction commits.
     */
    @Transactional
    public void lockRoute(List<RoutingService.Hop> hops) {
        hops.stream()
                .sorted(Comparator.comparing(RoutingService.Hop::from)
                        .thenComparing(RoutingService.Hop::to)
                        .thenComparing(RoutingService.Hop::currency))
                .forEach(h -> lock(h.from(), h.to(), h.currency()));
    }

    /** Debits the account if the balance covers it; returns false (no change) otherwise. */
    @Transactional
    public boolean tryDebit(String ownerBic, String correspondentBic, String currency, BigDecimal amount) {
        NostroVostroAccount account = lock(ownerBic, correspondentBic, currency);
        if (account.getBalance().compareTo(amount) < 0) return false;
        account.setBalance(account.getBalance().subtract(amount));
        repo.save(account);
        return true;
    }

    @Transactional
    public void credit(String ownerBic, String correspondentBic, String currency, BigDecimal amount) {
        NostroVostroAccount account = lock(ownerBic, correspondentBic, currency);
        account.setBalance(account.getBalance().add(amount));
        repo.save(account);
    }

    /**
     * SELECT ... FOR UPDATE, then refresh: if the row was already loaded in this transaction
     * (routing reads all accounts), Hibernate would otherwise keep the stale cached balance.
     */
    private NostroVostroAccount lock(String ownerBic, String correspondentBic, String currency) {
        NostroVostroAccount account = repo.findForUpdate(ownerBic, correspondentBic, currency)
                .orElseThrow(() -> PaymentException.unprocessable("NO_NOSTRO",
                        "No nostro account: " + ownerBic + " @ " + correspondentBic + " [" + currency + "]"));
        entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE);
        return account;
    }

    public List<NostroVostroAccount> getAccountsForBank(String bic) {
        return repo.findByOwnerBic(bic);
    }

    public List<NostroVostroAccount> getAll() {
        return repo.findAll();
    }
}
