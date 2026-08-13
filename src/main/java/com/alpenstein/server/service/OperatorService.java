package com.alpenstein.server.service;

import com.alpenstein.server.dto.request.CreateCategoryRequest;
import com.alpenstein.server.dto.request.CreateIngredientRequest;
import com.alpenstein.server.dto.response.CategoryResponse;
import com.alpenstein.server.dto.response.IngredientResponse;
import com.alpenstein.server.entity.ProductBatch;

import java.util.List;
import java.util.Map;

public interface OperatorService {
    // Category CRUD (trực tiếp, không cần duyệt)
    CategoryResponse createCategory(CreateCategoryRequest req);
    CategoryResponse updateCategory(Long id, CreateCategoryRequest req);
    void deleteCategory(Long id);

    // Ingredient CRUD (trực tiếp, không cần duyệt)
    IngredientResponse createIngredient(CreateIngredientRequest req);
    IngredientResponse updateIngredient(Long id, CreateIngredientRequest req);

    // Product: tạo/sửa thông qua batch chờ Admin duyệt
    ProductBatch submitBatch(Long operatorId, String operatorName,
                             ProductBatch.BatchType type,
                             String note,
                             List<Map<String, Object>> items);

    List<ProductBatch> getMyBatches(Long operatorId);
}
