package com.alpenstein.server.repository;

import com.alpenstein.server.entity.AppVersion;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AppVersionRepository
        extends JpaRepository<AppVersion, Long> {
}