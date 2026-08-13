package com.alpenstein.server.repository;

import com.alpenstein.server.entity.LandingpageProduct;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LandingpageProductRepository extends JpaRepository<LandingpageProduct, Long> {
    Page<LandingpageProduct> findAllByOrderByCreatedAtDesc(Pageable pageable);
    Page<LandingpageProduct> findByCategoryIdOrderByCreatedAtDesc(Long categoryId, Pageable pageable);
}