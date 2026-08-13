package com.alpenstein.server.service;

import com.alpenstein.server.dto.request.ManualImportRequest;
import com.alpenstein.server.dto.response.ManualImportResponse;
import com.alpenstein.server.entity.User;

public interface ManualImportService {
    ManualImportResponse importBatch(ManualImportRequest request, User actor);
}