package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.entity.LiquidityPool;
import com.baghadom.cross_border_payment_simulator.entity.NostroVostroAccount;
import com.baghadom.cross_border_payment_simulator.repository.LiquidityRepository;
import com.baghadom.cross_border_payment_simulator.repository.NostroVostroRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/**
 * Treasury. The liquidity pools are the banks' central currency reserves. When a nostro
 * falls below sim.treasury.topup-trigger x its target balance, treasury funds it back to target
 * from the pool of that currency, posting the movement to the ledger.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LiquidityService {

    private final LiquidityRepository poolRepository;
    private final NostroVostroRepository nostroRepository;
    private final LedgerService ledgerService;
    private final EntityManager entityManager;

    @Value("${sim.treasury.topup-trigger:0.25}")
    private BigDecimal trigger;

    @Transactional
    public int topUpNostros() {
        int toppedUp = 0;
        for (NostroVostroAccount candidate : nostroRepository.findAll()) {
            if (candidate.getTargetBalance() == null) continue;
            if (candidate.getBalance().compareTo(candidate.getTargetBalance().multiply(trigger)) >= 0) continue;

            NostroVostroAccount account = nostroRepository.findForUpdate(
                    candidate.getOwnerBic(), candidate.getCorrespondentBic(), candidate.getCurrency()).orElseThrow();
            entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE); // findAll above cached the old balance
            BigDecimal need = account.getTargetBalance().subtract(account.getBalance());
            if (need.signum() <= 0) continue;

            LiquidityPool pool = poolRepository.findForUpdate(account.getCurrency()).orElse(null);
            if (pool == null || pool.getAvailableBalance().compareTo(need) < 0) {
                log.warn("Treasury cannot fund {}@{} {}: pool short", account.getOwnerBic(),
                        account.getCorrespondentBic(), account.getCurrency());
                continue;
            }
            pool.setAvailableBalance(pool.getAvailableBalance().subtract(need));
            account.setBalance(account.getBalance().add(need));
            poolRepository.save(pool);
            nostroRepository.save(account);

            String nostro = account.getOwnerBic() + "@" + account.getCorrespondentBic();
            ledgerService.post(null, "Treasury top-up of " + nostro, List.of(
                    LedgerService.Leg.dr("NOSTRO:" + nostro, need, account.getCurrency()),
                    LedgerService.Leg.cr("LIQUIDITY_POOL:" + account.getCurrency(), need, account.getCurrency())));
            log.info("Treasury topped up {} {} by {}", nostro, account.getCurrency(), need);
            toppedUp++;
        }
        return toppedUp;
    }

    public List<LiquidityPool> pools() {
        return poolRepository.findAll();
    }
}
