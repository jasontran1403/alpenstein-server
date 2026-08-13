package com.alpenstein.server.dto.customer;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CustomerDto {
    private Long id;
    private String phone;
    private String name;
    private String email;
    private String customerCode;
    private String customerType;

    /** RETAIL_PRICE | WHOLESALE_PRICE */
    private String pricingType;

    private Integer discountRate;
    private Boolean isActive;
    private Integer debtDays;

    /** Bắt buộc thanh toán trước khi giao hàng (chỉ OWNER/ADMIN chỉnh được) */
    private Boolean requirePrepayment;

    /** Tổng công nợ chưa thanh toán (đồng, làm tròn lên từng đơn rồi cộng dồn). */
    private Long unpaidDebt;

    // Company
    private String companyName;
    private String taxCode;
    private String companyPhone;
    private String companyAddress;
    private String contactName;

    /** Tên trên hợp đồng do người dùng nhập (null = chưa đặt riêng) */
    private String contractName;

    /** Tên hợp đồng SAU KHI fallback — luôn có giá trị để hiển thị/in ấn */
    private String contractNameResolved;

    /** Tên mặc định nếu bỏ trống — FE dùng làm placeholder */
    private String contractNameDefault;

    // Seller gắn kèm
    private Long sellerId;
    private String sellerName;
    private String sellerUsername;

    /** true nếu khách do admin/owner tạo (createdBySeller = null) */
    private Boolean createdByAdmin;

    private Long createdAt;
    private Long updatedAt;
}