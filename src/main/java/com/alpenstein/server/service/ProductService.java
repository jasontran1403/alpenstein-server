package com.alpenstein.server.service;

import com.alpenstein.server.dto.request.CreateCompleteProductRequest;
import com.alpenstein.server.dto.request.TierRequest;
import com.alpenstein.server.dto.response.ProductResponse;

import java.util.List;

public interface ProductService {
    ProductResponse addTier(Long productId, TierRequest req);
    ProductResponse updateTier(Long productId, Long tierId, TierRequest req);
    ProductResponse deleteTier(Long productId, Long tierId);

    ProductResponse createCompleteProduct(CreateCompleteProductRequest request);
    ProductResponse updateProduct(Long id, CreateCompleteProductRequest request);
    void deleteProduct(Long id);

    ProductResponse getProductById(Long id);
    List<ProductResponse> getAllProducts(Long warehouseId);
    List<ProductResponse> getProductsByCategory(String category, Long warehouseId);
}