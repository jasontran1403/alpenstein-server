package com.alpenstein.server.repository;

import com.alpenstein.server.entity.ExpenseVoucher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;

public interface ExpenseVoucherRepository extends JpaRepository<ExpenseVoucher, Long> {

    boolean existsByVoucherCode(String voucherCode);

    /**
     * Số phiếu chi của phiếu được tạo GẦN NHẤT — dùng để gợi ý số kế tiếp
     * (số này + 1, quay vòng về 1 khi đạt 15000).
     */
    @Query("SELECT v.paymentNumber FROM ExpenseVoucher v WHERE v.paymentNumber IS NOT NULL AND v.paymentNumber != '' ORDER BY v.createdAt DESC, v.id DESC LIMIT 1")
    String findLatestPaymentNumber();

    /**
     * Đã tồn tại phiếu chi mang SỐ PHIẾU này trong CÙNG NGÀY chưa?
     * (Số phiếu quay vòng tới 15000 nên có thể trùng ở các ngày khác nhau — chỉ chặn trùng trong cùng ngày.)
     * Khoảng [dayStart, dayEnd] là mốc đầu/cuối ngày theo giờ VN.
     */
    @Query("""
           SELECT COUNT(v) > 0 FROM ExpenseVoucher v
           WHERE v.paymentNumber = :paymentNumber
             AND v.expenseDate BETWEEN :dayStart AND :dayEnd
           """)
    boolean existsByPaymentNumberOnDay(@Param("paymentNumber") String paymentNumber,
                                       @Param("dayStart") Long dayStart,
                                       @Param("dayEnd") Long dayEnd);

    /** Đã tồn tại phiếu chi mang SỐ PHIẾU này trong CÙNG KỲ (yyyy-MM) chưa? */
    @Query("""
           SELECT COUNT(v) > 0 FROM ExpenseVoucher v
           WHERE v.paymentNumber = :paymentNumber
             AND v.expensePeriod = :period
             AND v.expenseDate IS NULL
           """)
    boolean existsByPaymentNumberInPeriod(@Param("paymentNumber") String paymentNumber,
                                          @Param("period") String period);

    /**
     * Dữ liệu tối thiểu để TÍNH LẠI cấp duyệt cho các phiếu theo trạng thái:
     * id, danh mục và tổng tiền các khoản chi — gộp bằng {@code SUM} ngay trong SQL.
     *
     * <p>Trước đây chỗ này nạp cả entity {@code ExpenseVoucher} rồi duyệt
     * {@code getItems()} để cộng tiền, khiến mỗi phiếu phát sinh thêm một query lazy
     * (N+1). Với projection này toàn bộ chỉ còn MỘT query, không nạp entity vào
     * persistence context nên cũng không tốn bộ nhớ khi số phiếu chờ duyệt lớn.
     */
    @Query("""
           SELECT v.id AS id,
                  v.vendorType AS vendorType,
                  v.approverScope AS approverScope,
                  COALESCE(SUM(i.amount), 0) AS totalAmount
           FROM ExpenseVoucher v
           LEFT JOIN v.items i
           WHERE v.status = :status
           GROUP BY v.id, v.vendorType, v.approverScope
           """)
    List<ScopeRecalcRow> findScopeRecalcRows(@Param("status") ExpenseVoucher.VoucherStatus status);

    /** Projection cho {@link #findScopeRecalcRows}. */
    interface ScopeRecalcRow {
        Long getId();
        String getVendorType();
        ExpenseVoucher.ApproverScope getApproverScope();
        BigDecimal getTotalAmount();
    }

    /**
     * Gán cấp duyệt mới cho một loạt phiếu bằng MỘT câu UPDATE.
     *
     * <p>{@code updatedAt} phải truyền tay vì UPDATE dạng bulk của JPQL không kích hoạt
     * callback {@code @PreUpdate} của entity. {@code clearAutomatically} để các entity
     * đang nằm trong persistence context không giữ giá trị cũ sau khi update.
     */
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
           UPDATE ExpenseVoucher v
           SET v.approverScope = :scope, v.updatedAt = :now
           WHERE v.id IN :ids
           """)
    int updateApproverScopeByIds(@Param("ids") List<Long> ids,
                                 @Param("scope") ExpenseVoucher.ApproverScope scope,
                                 @Param("now") Long now);

    /** Các phiếu chi chưa có mốc tổng hợp effectiveAt (dữ liệu cũ) — để backfill 1 lần. */
    List<ExpenseVoucher> findByEffectiveAtIsNull();

    Page<ExpenseVoucher> findByCreatedByIdOrderByCreatedAtDesc(Long userId, Pageable pageable);

    Page<ExpenseVoucher> findAllByOrderByCreatedAtDesc(Pageable pageable);

    @Query("SELECT v FROM ExpenseVoucher v WHERE COALESCE(v.effectiveAt, v.createdAt) BETWEEN :from AND :to ORDER BY v.createdAt DESC")
    Page<ExpenseVoucher> findByDateRange(@Param("from") Long from, @Param("to") Long to, Pageable pageable);

    // Search không kèm ngày
    @Query("""
        SELECT DISTINCT v FROM ExpenseVoucher v
        WHERE LOWER(v.voucherCode)   LIKE LOWER(CONCAT('%', :q, '%'))
           OR LOWER(v.paymentNumber) LIKE LOWER(CONCAT('%', :q, '%'))
           OR LOWER(v.reason)        LIKE LOWER(CONCAT('%', :q, '%'))
           OR LOWER(v.vendorName)    LIKE LOWER(CONCAT('%', :q, '%'))
           OR CAST(v.id AS string)   LIKE CONCAT('%', :q, '%')
           OR (:amountExact IS NOT NULL AND
               (SELECT COALESCE(SUM(ei.amount), 0) FROM ExpenseItem ei WHERE ei.voucher = v) = :amountExact)
        ORDER BY v.createdAt DESC
        """)
    Page<ExpenseVoucher> searchAll(@Param("q") String q, @Param("amountExact") java.math.BigDecimal amountExact, Pageable pageable);

    // Search kèm filter ngày
    @Query("""
        SELECT DISTINCT v FROM ExpenseVoucher v
        WHERE COALESCE(v.effectiveAt, v.createdAt) BETWEEN :from AND :to
          AND (LOWER(v.voucherCode)   LIKE LOWER(CONCAT('%', :q, '%'))
           OR LOWER(v.paymentNumber) LIKE LOWER(CONCAT('%', :q, '%'))
           OR LOWER(v.reason)        LIKE LOWER(CONCAT('%', :q, '%'))
           OR LOWER(v.vendorName)    LIKE LOWER(CONCAT('%', :q, '%'))
           OR CAST(v.id AS string)   LIKE CONCAT('%', :q, '%')
           OR (:amountExact IS NOT NULL AND
               (SELECT COALESCE(SUM(ei.amount), 0) FROM ExpenseItem ei WHERE ei.voucher = v) = :amountExact))
        ORDER BY v.createdAt DESC
        """)
    Page<ExpenseVoucher> searchWithDateRange(
            @Param("q") String q,
            @Param("amountExact") java.math.BigDecimal amountExact,
            @Param("from") Long from,
            @Param("to") Long to,
            Pageable pageable);

    @Query("SELECT COALESCE(SUM(ei.amount), 0) FROM ExpenseVoucher ev JOIN ev.items ei " +
            "WHERE ev.status = :status AND ev.expensePeriod IN :periods")
    BigDecimal sumApprovedByExpensePeriods(@Param("periods") java.util.Collection<String> periods,
                                           @Param("status") ExpenseVoucher.VoucherStatus status);

    @Query("SELECT COALESCE(SUM(ei.amount), 0) FROM ExpenseVoucher ev JOIN ev.items ei " +
            "WHERE ev.status = :status AND ev.approvedAt BETWEEN :from AND :to")
    BigDecimal sumApprovedExpenses(@Param("from") long from, @Param("to") long to,
                                   @Param("status") ExpenseVoucher.VoucherStatus status);

    @Query("SELECT ev FROM ExpenseVoucher ev WHERE ev.status = :status " +
            "AND ev.approvedAt BETWEEN :from AND :to ORDER BY ev.approvedAt DESC")
    List<ExpenseVoucher> findApprovedBetween(@Param("from") long from, @Param("to") long to,
                                             @Param("status") ExpenseVoucher.VoucherStatus status);

    /**
     * Tổng tiền chi (đã duyệt) rơi vào khoảng [from, to] theo NGÀY TỔNG HỢP của
     * phiếu = ngày đã set / đầu tháng của kỳ ({@code effectiveAt}). Phiếu cũ chưa
     * có {@code effectiveAt} thì fallback về {@code createdAt} (giữ nguyên số liệu
     * lịch sử). Dùng cho dashboard phân tích lãi/lỗ và Sale KPI.
     */
    @Query("SELECT COALESCE(SUM(ei.amount), 0) FROM ExpenseVoucher ev JOIN ev.items ei " +
            "WHERE ev.status = :status " +
            "AND COALESCE(ev.effectiveAt, ev.createdAt) BETWEEN :from AND :to")
    BigDecimal sumApprovedInPeriod(@Param("from") Long from, @Param("to") Long to,
                                   @Param("status") ExpenseVoucher.VoucherStatus status);

    /** Phiếu chi ĐÃ DUYỆT có mốc tổng hợp COALESCE(effectiveAt,createdAt) trong [from,to]. */
    @Query("SELECT v FROM ExpenseVoucher v WHERE v.status = :status " +
            "AND COALESCE(v.effectiveAt, v.createdAt) BETWEEN :from AND :to ORDER BY COALESCE(v.effectiveAt, v.createdAt) ASC")
    List<ExpenseVoucher> findApprovedByEffectiveBetween(@Param("status") ExpenseVoucher.VoucherStatus status,
                                                        @Param("from") Long from, @Param("to") Long to);
}