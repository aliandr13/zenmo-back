package com.github.aliandr13.zenmo.transfer;

import com.github.aliandr13.zenmo.transfer.dto.TransferRequest;
import com.github.aliandr13.zenmo.transfer.dto.TransferResponse;
import jakarta.validation.Valid;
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
 * REST controller for transfers between two accounts. The two sides of a transfer are listed by
 * {@code GET /api/transactions} (with {@code transferId} set).
 */
@RestController
@RequestMapping("/api/transfers")
public class TransferController {

    private final TransferService transferService;

    /**
     * Constructor.
     */
    public TransferController(TransferService transferService) {
        this.transferService = transferService;
    }

    /**
     * Returns a transfer by id.
     */
    @GetMapping("/{id}")
    public ResponseEntity<TransferResponse> get(@PathVariable UUID id) {
        return ResponseEntity.ok(transferService.get(id));
    }

    /**
     * Creates a transfer and updates both account balances if it is POSTED.
     */
    @PostMapping
    public ResponseEntity<TransferResponse> create(@Valid @RequestBody TransferRequest request) {
        return ResponseEntity.ok(transferService.create(request));
    }

    /**
     * Updates a transfer and reconciles both account balances.
     */
    @PutMapping("/{id}")
    public ResponseEntity<TransferResponse> update(@PathVariable UUID id,
            @Valid @RequestBody TransferRequest request) {
        return ResponseEntity.ok(transferService.update(id, request));
    }

    /**
     * Deletes a transfer (both sides) by id.
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        transferService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
