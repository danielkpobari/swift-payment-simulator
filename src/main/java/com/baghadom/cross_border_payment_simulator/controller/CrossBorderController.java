package com.baghadom.cross_border_payment_simulator.controller;

import com.baghadom.cross_border_payment_simulator.dto.CrossBorderRequest;
import com.baghadom.cross_border_payment_simulator.dto.CrossBorderResponse;
import com.baghadom.cross_border_payment_simulator.dto.QuoteRequest;
import com.baghadom.cross_border_payment_simulator.dto.RecallRequest;
import com.baghadom.cross_border_payment_simulator.entity.*;
import com.baghadom.cross_border_payment_simulator.repository.BankRepository;
import com.baghadom.cross_border_payment_simulator.repository.CrossBorderTxnRepository;
import com.baghadom.cross_border_payment_simulator.repository.FxRateRepository;
import com.baghadom.cross_border_payment_simulator.service.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class CrossBorderController {

    private final CrossBorderService crossBorderService;
    private final QuoteService quoteService;
    private final RoutingService routingService;
    private final LedgerService ledgerService;
    private final LiquidityService liquidityService;
    private final BankRepository bankRepository;
    private final FxRateRepository fxRateRepository;
    private final CrossBorderTxnRepository txnRepository;
    private final NostroVostroService nostroVostroService;
    private final ArbitrageEngine arbitrageEngine;
    private final SwiftNetworkService swiftNetworkService;

    // ── Payments ──────────────────────────────────────────────────────────────

    @PostMapping("/fx/quote")
    public ResponseEntity<FxQuote> quote(@Valid @RequestBody QuoteRequest request) {
        return ResponseEntity.ok(quoteService.create(request.getSourceCurrency(), request.getTargetCurrency(),
                request.getAmount(), request.getChargeBearer()));
    }

    /** 200 accepted and in flight, 202 held for compliance review, 422 rejected. */
    @PostMapping("/cross-border/send")
    public ResponseEntity<CrossBorderResponse> send(
            @Valid @RequestBody CrossBorderRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        CrossBorderResponse response = crossBorderService.process(request, idempotencyKey);
        return ResponseEntity.status(httpStatus(response.getStatus())).body(response);
    }

    @GetMapping("/cross-border/{txnId}")
    public ResponseEntity<CrossBorderResponse> get(@PathVariable UUID txnId) {
        return ResponseEntity.ok(crossBorderService.get(txnId));
    }

    @PostMapping("/cross-border/{txnId}/recall")
    public ResponseEntity<CrossBorderResponse> recall(@PathVariable UUID txnId,
                                                      @Valid @RequestBody(required = false) RecallRequest request) {
        String reason = request != null && request.getReason() != null ? request.getReason() : "CUST";
        return ResponseEntity.ok(crossBorderService.recall(txnId, reason));
    }

    @GetMapping("/routes")
    public ResponseEntity<List<String>> route(@RequestParam String from, @RequestParam String to,
                                              @RequestParam String currency) {
        return ResponseEntity.ok(routingService.resolve(from, to, currency).stream()
                .map(RoutingService.Hop::toString).toList());
    }

    // ── Compliance desk ───────────────────────────────────────────────────────

    @GetMapping("/compliance/holds")
    public ResponseEntity<List<CrossBorderTxn>> holds() {
        return ResponseEntity.ok(crossBorderService.holds());
    }

    @PostMapping("/compliance/{txnId}/release")
    public ResponseEntity<CrossBorderResponse> release(@PathVariable UUID txnId) {
        CrossBorderResponse response = crossBorderService.releaseHold(txnId);
        return ResponseEntity.status(httpStatus(response.getStatus())).body(response);
    }

    @PostMapping("/compliance/{txnId}/reject")
    public ResponseEntity<CrossBorderResponse> reject(@PathVariable UUID txnId) {
        return ResponseEntity.ok(crossBorderService.rejectHold(txnId));
    }

    // ── Ledger and treasury ──────────────────────────────────────────────────

    @GetMapping("/ledger/trial-balance")
    public ResponseEntity<List<Map<String, Object>>> trialBalance() {
        return ResponseEntity.ok(ledgerService.trialBalance());
    }

    @GetMapping("/ledger/{txnId}")
    public ResponseEntity<List<LedgerEntry>> ledger(@PathVariable UUID txnId) {
        return ResponseEntity.ok(ledgerService.forTxn(txnId));
    }

    @GetMapping("/liquidity")
    public ResponseEntity<List<LiquidityPool>> liquidity() {
        return ResponseEntity.ok(liquidityService.pools());
    }

    // ── Reference data and views (used by the dashboard) ─────────────────────

    @GetMapping("/banks")
    public ResponseEntity<List<Bank>> getBanks() {
        return ResponseEntity.ok(bankRepository.findAll());
    }

    @GetMapping("/rates")
    public ResponseEntity<List<FxRate>> getRates() {
        return ResponseEntity.ok(fxRateRepository.findAll());
    }

    @GetMapping("/transactions")
    public ResponseEntity<List<CrossBorderTxn>> getTransactions() {
        return ResponseEntity.ok(txnRepository.findAllByOrderByCreatedAtAsc());
    }

    @GetMapping("/nostro")
    public ResponseEntity<List<NostroVostroAccount>> getNostroAccounts() {
        return ResponseEntity.ok(nostroVostroService.getAll());
    }

    @GetMapping("/nostro/{bic}")
    public ResponseEntity<List<NostroVostroAccount>> getNostroByBank(@PathVariable String bic) {
        return ResponseEntity.ok(nostroVostroService.getAccountsForBank(bic));
    }

    @GetMapping("/arbitrage")
    public ResponseEntity<List<ArbitrageOpportunity>> getArbitrage() {
        return ResponseEntity.ok(arbitrageEngine.getRecent());
    }

    @GetMapping("/swift/{txnId}")
    public ResponseEntity<List<SwiftMessage>> getSwiftMessages(@PathVariable UUID txnId) {
        return ResponseEntity.ok(swiftNetworkService.getMessagesForTxn(txnId));
    }

    private static HttpStatus httpStatus(String status) {
        return switch (status) {
            case "ON_HOLD" -> HttpStatus.ACCEPTED;
            case "REJECTED" -> HttpStatus.UNPROCESSABLE_ENTITY;
            default -> HttpStatus.OK;
        };
    }
}
