package com.github.aliandr13.zenmo.controller;

import com.github.aliandr13.zenmo.loan.LoanPaymentService;
import com.github.aliandr13.zenmo.loan.dto.LoanPaymentRequest;
import com.github.aliandr13.zenmo.loan.dto.LoanPaymentResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for the payments of a loan account.
 */
@RestController
@RequestMapping("/api/accounts/{accountId}/loan-payments")
public class LoanPaymentController {

    private final LoanPaymentService loanPaymentService;

    /**
     * Constructor.
     */
    public LoanPaymentController(LoanPaymentService loanPaymentService) {
        this.loanPaymentService = loanPaymentService;
    }

    /**
     * Returns the loan's payment history, newest first.
     */
    @GetMapping
    public ResponseEntity<List<LoanPaymentResponse>> list(@PathVariable UUID accountId) {
        return ResponseEntity.ok(loanPaymentService.list(accountId));
    }

    /**
     * Records a payment.
     */
    @PostMapping
    public ResponseEntity<LoanPaymentResponse> create(@PathVariable UUID accountId,
                                                      @Valid @RequestBody LoanPaymentRequest request) {
        return ResponseEntity.ok(loanPaymentService.create(accountId, request));
    }

    /**
     * Replaces a payment and all its transactions.
     */
    @PutMapping("/{id}")
    public ResponseEntity<LoanPaymentResponse> update(@PathVariable UUID accountId, @PathVariable UUID id,
                                                      @Valid @RequestBody LoanPaymentRequest request) {
        return ResponseEntity.ok(loanPaymentService.update(accountId, id, request));
    }

    /**
     * Deletes a payment and all its transactions.
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID accountId, @PathVariable UUID id) {
        loanPaymentService.delete(accountId, id);
        return ResponseEntity.noContent().build();
    }
}
