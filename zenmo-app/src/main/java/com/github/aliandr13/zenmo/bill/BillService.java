package com.github.aliandr13.zenmo.bill;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.bill.dto.BillRequest;
import com.github.aliandr13.zenmo.bill.dto.BillResponse;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.repository.AccountRepository;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import com.github.aliandr13.zenmo.utils.StringUtils;
import com.github.aliandr13.zenmo.utils.UuidUtils;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for recurring monthly bills. The next due date is computed on read from "today" of the
 * request's {@link Clock}.
 */
@Slf4j
@Service
public class BillService {

    private static final String DUPLICATE_NAME = "Bill with this name already exists";
    private static final String BILL_NOT_FOUND = "Bill not found";
    private static final String ACCOUNT_NOT_FOUND = "Account not found";

    private final BillRepository billRepository;
    private final AccountRepository accountRepository;
    private final AuthFacade authFacade;
    private final Clock clock;

    /**
     * Constructor.
     */
    public BillService(BillRepository billRepository, AccountRepository accountRepository, AuthFacade authFacade,
                       Clock clock) {
        this.billRepository = billRepository;
        this.accountRepository = accountRepository;
        this.authFacade = authFacade;
        this.clock = clock;
    }

    /**
     * Returns all bills of the current user, ordered by name.
     */
    @Transactional(readOnly = true)
    public List<BillResponse> list() {
        CurrentUser user = authFacade.currentUser();
        LocalDate today = LocalDate.now(clock);
        return billRepository.findByUserIdOrderByName(user.userId()).stream()
                .map(b -> BillResponse.from(b, today))
                .toList();
    }

    /**
     * Creates a bill for the current user. The name is trimmed and the currency upper-cased; a name the user already
     * has (case-insensitive, enforced by the database) is rejected with a {@link ConflictException}.
     */
    @Transactional
    public BillResponse create(BillRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Bill create requested: dueDay={}, accountId={}", request.dueDay(), request.accountId());
        Bill bill = toBill(UuidUtils.uuidV7(), user.userId(), request,
                Instant.now(clock).truncatedTo(ChronoUnit.MICROS)); // as stored (TIMESTAMPTZ)
        validateAccount("create", null, user, bill, null);
        try {
            billRepository.save(bill);
        } catch (DuplicateKeyException e) {
            throw rejected("create", null, new ConflictException(DUPLICATE_NAME, e));
        } catch (DataIntegrityViolationException e) {
            // The paying account was deleted after it was checked (FK violation).
            throw rejected("create", null, new IllegalArgumentException(ACCOUNT_NOT_FOUND, e));
        }
        log.info("Bill created: id={}", bill.getId());
        return BillResponse.from(bill, LocalDate.now(clock));
    }

    /**
     * Replaces a bill of the current user (full replace: a {@code null} {@code accountId} clears the paying account).
     * A name another bill of the user has (case-insensitive) is rejected with a {@link ConflictException}.
     */
    @Transactional
    public BillResponse update(UUID id, BillRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Bill update requested: id={}, dueDay={}, accountId={}", id, request.dueDay(), request.accountId());
        Bill existing = billRepository.findByIdAndUserId(id, user.userId())
                .orElseThrow(() -> rejected("update", id, new NotFoundException(BILL_NOT_FOUND)));
        Bill bill = toBill(id, user.userId(), request, existing.getCreatedAt());
        validateAccount("update", id, user, bill, existing.getAccountId());
        int updated;
        try {
            updated = billRepository.update(bill);
        } catch (DuplicateKeyException e) {
            throw rejected("update", id, new ConflictException(DUPLICATE_NAME, e));
        } catch (DataIntegrityViolationException e) {
            throw rejected("update", id, new IllegalArgumentException(ACCOUNT_NOT_FOUND, e));
        }
        if (updated == 0) {
            // Deleted between the read and the update (DELETE does not wait for this transaction).
            throw rejected("update", id, new NotFoundException(BILL_NOT_FOUND));
        }
        log.info("Bill updated: id={}", id);
        return BillResponse.from(bill, LocalDate.now(clock));
    }

    /**
     * Deletes a bill of the current user. Idempotent: a missing bill (or one of another user) is a no-op.
     */
    @Transactional
    public void delete(UUID id) {
        CurrentUser user = authFacade.currentUser();
        log.info("Bill delete requested: id={}", id);
        int deleted = billRepository.deleteByIdAndUserId(id, user.userId());
        log.info("Bill delete done: id={}, deleted={}", id, deleted);
    }

    private static Bill toBill(UUID id, UUID userId, BillRequest request, Instant createdAt) {
        return Bill.builder()
                .id(id)
                .userId(userId)
                .name(StringUtils.trimToEmpty(request.name()))
                .dueDay(request.dueDay())
                .expectedAmount(request.expectedAmount().setScale(2)) // as stored (NUMERIC(19, 2))
                .currency(request.currency().toUpperCase(Locale.ROOT))
                .accountId(request.accountId())
                .createdAt(createdAt)
                .build();
    }

    /**
     * Ensures the paying account (if any) is the user's, not a loan, not archived (unless the bill already uses it),
     * and in the bill's currency. A missing account and one of another user get the same message so account ids of
     * other users are not disclosed. The account row is locked, so a concurrent change of its currency (which
     * {@code AccountService} rejects while bills in another currency use the account) waits for this transaction.
     *
     * @param currentAccountId the account the bill uses now ({@code null} on create)
     */
    private void validateAccount(String operation, UUID id, CurrentUser user, Bill bill, UUID currentAccountId) {
        if (bill.getAccountId() == null) {
            return;
        }
        Account account = accountRepository.findByIdAndUserIdForUpdate(bill.getAccountId(), user.userId())
                .orElseThrow(() -> rejected(operation, id, new IllegalArgumentException(ACCOUNT_NOT_FOUND)));
        if (account.getType() == AccountType.LOAN) {
            throw rejected(operation, id, new IllegalArgumentException("A loan cannot pay a bill"));
        }
        if (account.isArchived() && !account.getId().equals(currentAccountId)) {
            throw rejected(operation, id, new IllegalArgumentException("An archived account cannot pay a bill"));
        }
        if (!account.getCurrency().equalsIgnoreCase(bill.getCurrency())) {
            throw rejected(operation, id,
                    new IllegalArgumentException("Bill currency must match the paying account's currency"));
        }
    }

    private static <E extends RuntimeException> E rejected(String operation, UUID id, E ex) {
        log.warn("Bill {} rejected: id={}: {}", operation, id, ex.getMessage());
        return ex;
    }
}
