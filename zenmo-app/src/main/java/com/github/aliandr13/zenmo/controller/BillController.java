package com.github.aliandr13.zenmo.controller;

import com.github.aliandr13.zenmo.bill.BillService;
import com.github.aliandr13.zenmo.bill.dto.BillRequest;
import com.github.aliandr13.zenmo.bill.dto.BillResponse;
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
 * REST controller for recurring monthly bills.
 */
@RestController
@RequestMapping("/api/bills")
public class BillController {

    private final BillService billService;

    /**
     * Constructor.
     */
    public BillController(BillService billService) {
        this.billService = billService;
    }

    /**
     * Returns all bills of the current user, ordered by name, each with its next due date.
     */
    @GetMapping
    public ResponseEntity<List<BillResponse>> list() {
        return ResponseEntity.ok(billService.list());
    }

    /**
     * Creates a bill.
     */
    @PostMapping
    public ResponseEntity<BillResponse> create(@Valid @RequestBody BillRequest request) {
        return ResponseEntity.ok(billService.create(request));
    }

    /**
     * Replaces a bill. Full replace: an omitted {@code accountId} clears the paying account.
     */
    @PutMapping("/{id}")
    public ResponseEntity<BillResponse> update(@PathVariable UUID id, @Valid @RequestBody BillRequest request) {
        return ResponseEntity.ok(billService.update(id, request));
    }

    /**
     * Deletes a bill. Idempotent: always 204.
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        billService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
