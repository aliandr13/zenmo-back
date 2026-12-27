package com.github.aliandr13.zenmo.category;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for categories.
 */
public interface CategoryRepository {

    /**
     * Returns categories for a user, ordered by name.
     */
    List<Category> findByUserIdOrderByName(UUID userId);

    /**
     * Finds a category by id and owner user.
     */
    Optional<Category> findByIdAndUserId(UUID id, UUID userId);

    /**
     * Returns whether a category exists for the given id and user.
     */
    boolean existsByIdAndUserId(UUID id, UUID userId);

    /**
     * Saves a category.
     *
     * @throws org.springframework.dao.DuplicateKeyException if the user already has a category with this name
     *     (case-insensitive)
     */
    void save(Category category);

    /**
     * Updates name, parent and color of an existing category owned by the category's user.
     *
     * @return number of rows updated (0 when the category does not exist for the user)
     * @throws org.springframework.dao.DuplicateKeyException if another category of the user has this name
     *     (case-insensitive)
     */
    int update(Category category);

    /**
     * Deletes a category by id if it belongs to the user; the database cascades the delete to its subcategories.
     *
     * @return the number of rows deleted (0 if there is no such category for the user)
     */
    int deleteByIdAndUserId(UUID id, UUID userId);
}
