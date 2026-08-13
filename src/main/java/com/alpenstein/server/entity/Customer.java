package com.alpenstein.server.entity;

import jakarta.persistence.*;
import lombok.*;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "customers")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // ── Thông tin cơ bản ─────────────────────────────────────────

    @Column(nullable = true, length = 70, unique = true)
    private String phone;

    @Column(length = 100)
    private String name;

    @Column(length = 150)
    private String email;

    @Column(name = "customer_code", length = 70, unique = true)
    private String customerCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "customer_type", length = 20)
    @Builder.Default
    private CustomerType customerType = CustomerType.RETAIL;

    @Enumerated(EnumType.STRING)
    @Column(name = "pricing_type", length = 20)
    @Builder.Default
    private PricingType pricingType = PricingType.RETAIL_PRICE;

    @Column(name = "discount_rate", nullable = false)
    @Builder.Default
    private Integer discountRate = 0;

    @Column(name = "invoice_days", nullable = false)
    @Builder.Default
    private Integer invoiceDays = -1;

    @Column(name = "is_active")
    @Builder.Default
    private Boolean isActive = true;

    @Column(name = "debt_days", nullable = false)
    @Builder.Default
    private Integer debtDays = 0;

    /**
     * YÊU CẦU THANH TOÁN TRƯỚC KHI GIAO HÀNG.
     *
     * <p>Chỉ OWNER/ADMIN được bật/tắt. Khi = true:
     * <ul>
     *   <li>Đơn của khách này KHÔNG được chuyển sang "Đang giao" nếu chưa thanh toán đủ.</li>
     *   <li>Kế toán có thể tạo phiếu thu cho đơn khi đơn còn ở trạng thái "Đang chuẩn bị" —
     *       phiếu thu chỉ ghi nhận ĐÃ THU TIỀN, KHÔNG chuyển đơn sang "Hoàn thành".</li>
     * </ul>
     */
    @Column(name = "require_prepayment", nullable = false)
    @Builder.Default
    private Boolean requirePrepayment = false;

    @Column(name = "deleted_at")
    private Long deletedAt;

    // ── Phân loại khách hàng (tuỳ chọn) ─────────────────────────
    // Ví dụ: Nhà hàng, Quán cà phê, Siêu thị, Đại lý...
    // null = chưa phân loại (nhóm "Chưa phân loại" trên UI)

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_category_id")
    private CustomerCategory customerCategory;

    // ── Thông tin công ty (chỉ dùng khi COMPANY) ─────────────────

    @Column(name = "company_name", length = 200)
    private String companyName;

    @Column(name = "tax_code", length = 60, unique = true)
    private String taxCode;

    @Column(name = "company_phone", length = 20)
    private String companyPhone;

    @Column(name = "company_address", length = 300)
    private String companyAddress;

    @Column(name = "contact_name", length = 100)
    private String contactName;

    // ── Tên trên hợp đồng ────────────────────────────────────────
    /**
     * TÊN DÙNG TRÊN HỢP ĐỒNG.
     *
     * <p>Có thể khác tên khách hàng / tên công ty (VD: khách đặt hàng dưới tên chi nhánh
     * nhưng hợp đồng ký với pháp nhân mẹ).
     *
     * <p>Để TRỐNG (null) = mặc định dùng tên công ty (khách COMPANY) hoặc tên khách (RETAIL).
     * Dùng {@link #resolvedContractName()} để lấy tên hiển thị cuối cùng.
     */
    @Column(name = "contract_name", length = 250)
    private String contractName;

    /** Tên hợp đồng thực tế: tự nhập nếu có, không thì fallback về tên công ty / tên khách. */
    public String resolvedContractName() {
        if (contractName != null && !contractName.isBlank()) return contractName;
        return defaultContractName();
    }

    /** Tên mặc định (dùng làm placeholder trên UI + fallback khi contractName trống). */
    public String defaultContractName() {
        if (customerType == CustomerType.COMPANY
                && companyName != null && !companyName.isBlank()) {
            return companyName;
        }
        return name != null ? name : "";
    }

    // ── Địa chỉ / người nhận hàng ────────────────────────────────

    @Builder.Default
    @OneToMany(mappedBy = "customer", cascade = CascadeType.ALL,
            orphanRemoval = true, fetch = FetchType.LAZY)
    private List<CustomerReceiverInfo> receiverInfos = new ArrayList<>();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_seller_id")
    private User createdBySeller;

    @Column(name = "created_by_name", length = 100)
    private String createdByName;

    // ── Timestamps ───────────────────────────────────────────────

    @Column(name = "created_at")
    private Long createdAt;

    @Column(name = "updated_at")
    private Long updatedAt;

    @PrePersist
    void onCreate() { createdAt = updatedAt = System.currentTimeMillis(); }

    @PreUpdate
    void onUpdate() { updatedAt = System.currentTimeMillis(); }

    public enum CustomerType {
        COMPANY,
        RETAIL
    }

    public enum PricingType {
        RETAIL_PRICE,
        WHOLESALE_PRICE
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assigned_seller_id")
    private User assignedSeller;

    @Column(name = "assigned_seller_name", length = 100)
    private String assignedSellerName; // snapshot tên, dùng để hiển thị
}