package com.github.aliandr13.zenmo.service;

import com.github.aliandr13.zenmo.category.Category;
import com.github.aliandr13.zenmo.category.CategoryService;
import com.github.aliandr13.zenmo.category.dto.CategoryRequest;
import com.github.aliandr13.zenmo.category.dto.CategoryResponse;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.category.CategoryRepository;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import org.mockito.ArgumentCaptor;

@ExtendWith(MockitoExtension.class)
class CategoryServiceTest {

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private AuthFacade authFacade;

    @InjectMocks
    private CategoryService categoryService;

    @Test
    void listReturnsCategoriesForCurrentUser() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));

        Category category = new Category(UUID.randomUUID(), userId, "Food", null, "#ffffff", Instant.now());
        given(categoryRepository.findByUserIdOrderByName(userId)).willReturn(List.of(category));

        List<CategoryResponse> result = categoryService.list();

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().name()).isEqualTo("Food");
    }

    @Test
    void getReturnsCategoryForCurrentUser() {
        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));

        Category category = new Category(categoryId, userId, "Food", null, "#ffffff", Instant.now());
        given(categoryRepository.findByIdAndUserId(categoryId, userId)).willReturn(Optional.of(category));

        CategoryResponse response = categoryService.get(categoryId);

        assertThat(response.id()).isEqualTo(categoryId);
        assertThat(response.name()).isEqualTo("Food");
    }

    @Test
    void getThrowsWhenCategoryNotFound() {
        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.findByIdAndUserId(categoryId, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> categoryService.get(categoryId))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Category not found");
    }

    @Test
    void createPersistsCategoryWhenNameNotExistsForUser() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        CategoryRequest request = new CategoryRequest("Food", null, "#ffffff");

        CategoryResponse response = categoryService.create(request);

        assertThat(response.name()).isEqualTo("Food");
        verify(categoryRepository).save(any(Category.class));
        verify(categoryRepository, never()).existsByIdAndUserId(any(), any());
    }

    @Test
    void createTrimsName() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        CategoryResponse response = categoryService.create(new CategoryRequest("  Food  ", null, null));

        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryRepository).save(captor.capture());
        assertThat(captor.getValue().getName()).isEqualTo("Food");
        assertThat(response.name()).isEqualTo("Food");
    }

    @Test
    void createPersistsCategoryWithOwnedParent() {
        UUID userId = UUID.randomUUID();
        UUID parentId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.existsByIdAndUserId(parentId, userId)).willReturn(true);

        CategoryResponse response = categoryService.create(new CategoryRequest("Groceries", parentId, null));

        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryRepository).save(captor.capture());
        assertThat(captor.getValue().getParentId()).isEqualTo(parentId);
        assertThat(response.name()).isEqualTo("Groceries");
    }

    @Test
    void createThrowsWhenParentNotFoundForUser() {
        UUID userId = UUID.randomUUID();
        UUID parentId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.existsByIdAndUserId(parentId, userId)).willReturn(false);

        assertThatThrownBy(() -> categoryService.create(new CategoryRequest("Groceries", parentId, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Parent category not found");
        verify(categoryRepository, never()).save(any(Category.class));
    }

    @Test
    void createThrowsWhenNameAlreadyExistsForUser() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        willThrow(new DuplicateKeyException("dup")).given(categoryRepository).save(any(Category.class));

        CategoryRequest request = new CategoryRequest("Food", null, "#ffffff");

        assertThatThrownBy(() -> categoryService.create(request))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Category with this name already exists")
                .hasCauseInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void updateMergesRequestOntoExistingCategory() {
        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID parentId = UUID.randomUUID();
        Instant created = Instant.parse("2026-01-01T00:00:00Z");
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.findByIdAndUserId(categoryId, userId)).willReturn(
                Optional.of(new Category(categoryId, userId, "Food", null, "#ffffff", created)));
        given(categoryRepository.existsByIdAndUserId(parentId, userId)).willReturn(true);
        given(categoryRepository.update(any(Category.class))).willReturn(1);

        CategoryResponse response = categoryService.update(
                categoryId, new CategoryRequest("Groceries", parentId, "#00aa00"));

        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryRepository).update(captor.capture());
        Category saved = captor.getValue();
        assertThat(saved.getId()).isEqualTo(categoryId);
        assertThat(saved.getUserId()).isEqualTo(userId);
        assertThat(saved.getName()).isEqualTo("Groceries");
        assertThat(saved.getParentId()).isEqualTo(parentId);
        assertThat(saved.getColor()).isEqualTo("#00aa00");
        assertThat(saved.getCreatedAt()).isEqualTo(created);
        assertThat(response.name()).isEqualTo("Groceries");
        assertThat(response.color()).isEqualTo("#00aa00");
    }

    @Test
    void updateTrimsName() {
        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.findByIdAndUserId(categoryId, userId)).willReturn(
                Optional.of(new Category(categoryId, userId, "Food", null, null, Instant.now())));
        given(categoryRepository.update(any(Category.class))).willReturn(1);

        CategoryResponse response = categoryService.update(categoryId, new CategoryRequest(" Groceries\t", null, null));

        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryRepository).update(captor.capture());
        assertThat(captor.getValue().getName()).isEqualTo("Groceries");
        assertThat(response.name()).isEqualTo("Groceries");
    }

    @Test
    void updateThrowsWhenCategoryNotFoundForUser() {
        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.findByIdAndUserId(categoryId, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> categoryService.update(categoryId, new CategoryRequest("Food", null, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Category not found");
        verify(categoryRepository, never()).update(any(Category.class));
    }

    @Test
    void updateThrowsWhenCategoryDeletedBeforeTheWrite() {
        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.findByIdAndUserId(categoryId, userId)).willReturn(
                Optional.of(new Category(categoryId, userId, "Food", null, null, Instant.now())));
        given(categoryRepository.update(any(Category.class))).willReturn(0);

        assertThatThrownBy(() -> categoryService.update(categoryId, new CategoryRequest("Groceries", null, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Category not found");
    }

    @Test
    void updateThrowsWhenNameTakenByAnotherCategory() {
        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.findByIdAndUserId(categoryId, userId)).willReturn(
                Optional.of(new Category(categoryId, userId, "Food", null, null, Instant.now())));
        willThrow(new DuplicateKeyException("dup")).given(categoryRepository).update(any(Category.class));

        assertThatThrownBy(() -> categoryService.update(categoryId, new CategoryRequest("Travel", null, null)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Category with this name already exists")
                .hasCauseInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void updateThrowsWhenCategoryIsItsOwnParent() {
        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.findByIdAndUserId(categoryId, userId)).willReturn(
                Optional.of(new Category(categoryId, userId, "Food", null, null, Instant.now())));

        assertThatThrownBy(() -> categoryService.update(categoryId, new CategoryRequest("Food", categoryId, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("own parent");
        verify(categoryRepository, never()).update(any(Category.class));
    }

    @Test
    void updateThrowsWhenParentNotFoundForUser() {
        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID parentId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.findByIdAndUserId(categoryId, userId)).willReturn(
                Optional.of(new Category(categoryId, userId, "Food", null, null, Instant.now())));
        given(categoryRepository.existsByIdAndUserId(parentId, userId)).willReturn(false);

        assertThatThrownBy(() -> categoryService.update(categoryId, new CategoryRequest("Food", parentId, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Parent category not found");
        verify(categoryRepository, never()).update(any(Category.class));
    }

    @Test
    void deleteDeletesScopedToCurrentUser() {
        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.deleteByIdAndUserId(categoryId, userId)).willReturn(1);

        categoryService.delete(categoryId);

        verify(categoryRepository).deleteByIdAndUserId(eq(categoryId), eq(userId));
        verifyNoMoreInteractions(categoryRepository);
    }

    @Test
    void deleteIsNoOpWhenCategoryNotFoundForUser() {
        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(categoryRepository.deleteByIdAndUserId(categoryId, userId)).willReturn(0);

        categoryService.delete(categoryId);

        verify(categoryRepository).deleteByIdAndUserId(eq(categoryId), eq(userId));
        verifyNoMoreInteractions(categoryRepository);
    }
}

