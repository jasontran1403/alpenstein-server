package com.alpenstein.server.repository;

import com.alpenstein.server.entity.LandingpageCategory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LandingpageCategoryRepository extends JpaRepository<LandingpageCategory, Long> {
    List<LandingpageCategory> findAllByOrderBySortOrderAscNameAsc();
    boolean existsByName(String name);
}