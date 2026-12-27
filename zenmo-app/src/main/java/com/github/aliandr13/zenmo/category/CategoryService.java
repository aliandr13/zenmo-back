package com.github.aliandr13.zenmo.category;

import com.github.aliandr13.zenmo.category.dto.CategoryRequest;
import com.github.aliandr13.zenmo.category.dto.CategoryResponse;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import com.github.aliandr13.zenmo.utils.StringUtils;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for category operations.
 */
@Slf4j
@Service
public class CategoryService {

    private static final String DUPLICATE_NAME = "Category with this name already exists";

    private final CategoryRepository categoryRepository;
    private final AuthFacade authFacade;

    /**
     * Constructor.
     */
    public CategoryService(CategoryRepository categoryRepository, AuthFacade authFacade) {
        this.categoryRepository = categoryRepository;
        this.authFacade = authFacade;
    }

    /**
     * Returns all categories for the current user.
     */
    @Transactional(readOnly = true)
    public List<CategoryResponse> list() {
        CurrentUser user = authFacade.currentUser();
        return categoryRepository.findByUserIdOrderByName(user.userId())
                .stream()
                .map(CategoryResponse::from)
                .toList();
    }

    /**
     * Returns a single category by id for the current user.
     */
    @Transactional(readOnly = true)
    public CategoryResponse get(UUID id) {
        CurrentUser user = authFacade.currentUser();
        Category category = categoryRepository.findByIdAndUserId(id, user.userId())
                .orElseThrow(() -> new NotFoundException("Category not found"));
        return CategoryResponse.from(category);
    }

    /**
     * Creates a new category for the current user. The name is trimmed before saving; a name the user already has
     * (case-insensitive, enforced by the database) is rejected with a {@link ConflictException}.
     */
    @Transactional
    public CategoryResponse create(CategoryRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Category create requested: parent={}", request.parentId());
        String name = StringUtils.trimToEmpty(request.name());
        validateParent("create", request.parentId(), null, user.userId());
        Category category = new Category(
                UUID.randomUUID(),
                user.userId(),
                name,
                request.parentId(),
                request.color(),
                Instant.now().truncatedTo(ChronoUnit.MICROS) // as stored (TIMESTAMPTZ)
        );
        try {
            categoryRepository.save(category);
        } catch (DuplicateKeyException e) {
            throw rejected("create", null, new ConflictException(DUPLICATE_NAME, e));
        }
        log.info("Category created: id={}, parent={}", category.getId(), category.getParentId());
        return CategoryResponse.from(category);
    }

    /**
     * Updates name, parent and color of a category owned by the current user. The name is trimmed before saving; a
     * name another category of the user has (case-insensitive) is rejected with a {@link ConflictException}. Full
     * replace: a {@code null} parent or color in the request clears the stored value.
     */
    @Transactional
    public CategoryResponse update(UUID id, CategoryRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Category update requested: id={}, parent={}", id, request.parentId());
        String name = StringUtils.trimToEmpty(request.name());
        Category existing = categoryRepository.findByIdAndUserId(id, user.userId())
                .orElseThrow(() -> rejected("update", id, new NotFoundException("Category not found")));
        validateParent("update", request.parentId(), id, user.userId());
        Category merged = Category.builder()
                .id(existing.getId())
                .userId(existing.getUserId())
                .name(name)
                .parentId(request.parentId())
                .color(request.color())
                .createdAt(existing.getCreatedAt())
                .build();
        int updated;
        try {
            updated = categoryRepository.update(merged);
        } catch (DuplicateKeyException e) {
            throw rejected("update", id, new ConflictException(DUPLICATE_NAME, e));
        }
        if (updated == 0) {
            // Deleted between the read and the update (DELETE does not wait for this transaction).
            throw rejected("update", id, new NotFoundException("Category not found"));
        }
        log.info("Category updated: id={}, parent={} -> {}", id, existing.getParentId(), merged.getParentId());
        return CategoryResponse.from(merged);
    }

    /**
     * Deletes a category by id for the current user. Its subcategories (at any depth) are deleted too by the
     * {@code ON DELETE CASCADE} on {@code category.parent_id}; their transactions become uncategorized. Idempotent: a
     * missing category (or one of another user) is a no-op, not an error.
     */
    @Transactional
    public void delete(UUID id) {
        CurrentUser user = authFacade.currentUser();
        log.info("Category delete requested: id={}", id);
        int deleted = categoryRepository.deleteByIdAndUserId(id, user.userId());
        // deleted = 0: missing or another user's category (idempotent no-op). Subcategories are deleted by cascade
        // and not counted.
        log.info("Category delete done: id={}, deleted={}", id, deleted);
    }

    /**
     * Ensures the parent (if any) is not the category itself and is owned by the user. A missing parent and one owned
     * by another user get the same message so category ids of other users are not disclosed. Rejections are logged
     * with the operation ({@code create}/{@code update}).
     */
    private void validateParent(String operation, UUID parentId, UUID selfId, UUID userId) {
        if (parentId == null) {
            return;
        }
        if (parentId.equals(selfId)) {
            throw rejected(operation, selfId, new IllegalArgumentException("Category cannot be its own parent"));
        }
        if (!categoryRepository.existsByIdAndUserId(parentId, userId)) {
            throw rejected(operation, selfId, new IllegalArgumentException("Parent category not found"));
        }
    }

    private static <E extends RuntimeException> E rejected(String operation, UUID id, E ex) {
        log.warn("Category {} rejected: id={}: {}", operation, id, ex.getMessage());
        return ex;
    }
}
