package com.alpenstein.server.repository;

import com.alpenstein.server.entity.ProductCertificateFile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProductCertificateFileRepository extends JpaRepository<ProductCertificateFile, Long> {
    List<ProductCertificateFile> findByCertificateId(Long certificateId);
}
