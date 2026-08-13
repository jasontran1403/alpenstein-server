package com.alpenstein.server.service;

import com.alpenstein.server.dto.response.AppVersionCheckResponse;
import com.alpenstein.server.entity.AppVersion;
import com.alpenstein.server.repository.AppVersionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AppVersionService {

    private final AppVersionRepository appVersionRepository;

    public AppVersionCheckResponse getCurrentVersion() {

        AppVersion version = appVersionRepository
                .findById(1L)
                .orElseThrow(() ->
                        new RuntimeException("AppVersion not found"));

        return AppVersionCheckResponse.builder()
                .version(version.getVersion())
                .versionCode(version.getVersionCode())
                .forceRefresh(version.getForceRefresh())
                .message(version.getMessage())
                .build();
    }
}