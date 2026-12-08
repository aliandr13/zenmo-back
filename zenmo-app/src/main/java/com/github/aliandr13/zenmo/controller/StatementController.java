package com.github.aliandr13.zenmo.controller;

import com.github.aliandr13.zenmo.statement.StatementService;
import com.github.aliandr13.zenmo.statement.dto.StatementRequest;
import com.github.aliandr13.zenmo.statement.dto.StatementResponse;
import com.github.aliandr13.zenmo.statement.dto.StatementSuggestion;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for the statements of a credit card account.
 */
@RestController
@RequestMapping("/api/accounts/{accountId}/statements")
public class StatementController {

    private final StatementService statementService;

    /**
     * Constructor.
     */
    public StatementController(StatementService statementService) {
        this.statementService = statementService;
    }

    /**
     * Returns the account's statements, newest closing date first.
     */
    @GetMapping
    public ResponseEntity<List<StatementResponse>> list(@PathVariable UUID accountId) {
        return ResponseEntity.ok(statementService.list(accountId));
    }

    /**
     * Returns a prefilled statement for {@code closingDate} (default: the most recent closing date before today).
     */
    @GetMapping("/suggestion")
    public ResponseEntity<StatementSuggestion> suggestion(
            @PathVariable UUID accountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate closingDate) {
        return ResponseEntity.ok(statementService.suggest(accountId, closingDate));
    }

    /**
     * Adds a statement.
     */
    @PostMapping
    public ResponseEntity<StatementResponse> create(@PathVariable UUID accountId,
                                                    @Valid @RequestBody StatementRequest request) {
        return ResponseEntity.ok(statementService.create(accountId, request));
    }

    /**
     * Replaces a statement's closing date, due date and balance.
     */
    @PutMapping("/{id}")
    public ResponseEntity<StatementResponse> update(@PathVariable UUID accountId, @PathVariable UUID id,
                                                    @Valid @RequestBody StatementRequest request) {
        return ResponseEntity.ok(statementService.update(accountId, id, request));
    }

    /**
     * Deletes a statement.
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID accountId, @PathVariable UUID id) {
        statementService.delete(accountId, id);
        return ResponseEntity.noContent().build();
    }
}
