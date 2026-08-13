package com.alpenstein.server.service;

import com.alpenstein.server.dto.expense.*;
import com.alpenstein.server.dto.common.PageResponse;
import com.alpenstein.server.dto.expense.CreateExpenseVoucherRequest;
import com.alpenstein.server.dto.expense.ExpenseImportResultDto;
import com.alpenstein.server.dto.expense.ExpenseVoucherDto;
import org.springframework.data.domain.Pageable;
import org.springframework.web.multipart.MultipartFile;

public interface ExpenseVoucherService {
    ExpenseVoucherDto create(Long createdByUserId, CreateExpenseVoucherRequest req);
    ExpenseVoucherDto getById(Long id);

    /** File Excel mẫu để nhập phiếu chi hàng loạt (kèm dropdown NCC + khoản chi từ DB). */
    byte[] buildImportTemplate();

    /**
     * Nhập phiếu chi hàng loạt từ file Excel. Các dòng cùng "Mã phiếu (nhóm)" gộp thành
     * MỘT phiếu; mỗi nhóm gọi lại {@link #create} nên quy tắc duyệt giữ nguyên.
     * Lỗi ở một nhóm không làm hỏng các nhóm khác.
     */
    ExpenseImportResultDto importFromExcel(Long createdByUserId, MultipartFile file);

    /**
     * Xuất báo cáo phiếu chi (Excel) theo khoảng thời gian [from, to].
     * @param paymentType "CASH" | "BANK_TRANSFER" | null/""/"ALL"/"BOTH" (cả 2, thêm cột PTTT)
     */
    byte[] exportReport(Long from, Long to, String exportedBy, String paymentType) throws Exception;

    /**
     * Danh sách phiếu chi lọc theo PHÒNG BAN của người gọi ({@code callerRole}):
     * ACCOUNTANT/SUPER_ACCOUNTANT thấy phiếu của phòng kế toán; SUPER_WAREHOUSE
     * thấy phòng kho; SUPER_FACTORY_WORKER thấy phòng xưởng; ADMIN/OWNER thấy tất cả.
     * {@code callerRole} = null ⇒ không lọc (tất cả).
     */
//    PageResponse<ExpenseVoucherDto> listAll(String callerRole, Pageable pageable);
//    PageResponse<ExpenseVoucherDto> listByDateRange(String callerRole, Long from, Long to, Pageable pageable);
//    PageResponse<ExpenseVoucherDto> search(String callerRole, String q, Long from, Long to, Pageable pageable);

    PageResponse<ExpenseVoucherDto> listAll(String callerRole, Long callerUserId, Pageable pageable);

    PageResponse<ExpenseVoucherDto> listByDateRange(String callerRole, Long callerUserId,
                                                    Long from, Long to, Pageable pageable);

    PageResponse<ExpenseVoucherDto> search(String callerRole, Long callerUserId,
                                           String q, Long from, Long to, Pageable pageable);

    ExpenseVoucherDto approve(Long id, Long approverUserId, String note);
    ExpenseVoucherDto reject(Long id, Long approverUserId, String reason);

    /**
     * Duyệt NHIỀU phiếu chi một lần. Mỗi phiếu xử lý độc lập (giao dịch riêng) nên
     * một phiếu lỗi không làm hỏng các phiếu còn lại.
     */
    BulkExpenseActionResultDto bulkApprove(
            Long approverUserId, BulkExpenseActionRequest req);

    /** Từ chối NHIỀU phiếu chi một lần (cùng một lý do từ chối). */
    BulkExpenseActionResultDto bulkReject(
            Long approverUserId, BulkExpenseActionRequest req);

    /**
     * Chuyển phiếu ĐÃ DUYỆT hoặc ĐÃ TỪ CHỐI về lại CHỜ DUYỆT — chỉ OWNER/ADMIN.
     *
     * <p>Xoá dấu vết duyệt/từ chối cũ, tính lại cấp duyệt theo tổng tiền hiện tại,
     * và ghi một dòng nhật ký {@code REOPENED} kèm vai trò đang active trong JWT.
     */
    ExpenseVoucherDto reopen(Long id, Long editorUserId, String note);

    /** Nhật ký thao tác của một phiếu chi, mới nhất trước. */
    java.util.List<ExpenseVoucherLogDto> getLogs(Long voucherId);

    /** Sửa lý do phiếu chi — chỉ PENDING hoặc APPROVED (REJECTED không cho sửa). */
    ExpenseVoucherDto updateReason(Long id, Long editorUserId, String newReason);

    /**
     * Sửa DANH SÁCH khoản chi của một phiếu chi (thay thế toàn bộ: sửa / thêm / xoá).
     * <ul>
     *   <li>Phiếu CHỜ DUYỆT — ACCOUNTANT, SUPER_ACCOUNTANT, OWNER, ADMIN: sửa nhãn,
     *       số tiền, thêm và xoá khoản chi.</li>
     *   <li>Phiếu ĐÃ DUYỆT — chỉ OWNER/ADMIN. Kế toán chỉ được sửa lý do chi.</li>
     *   <li>Phiếu ĐÃ TỪ CHỐI — không sửa được.</li>
     * </ul>
     * Sau khi sửa, cấp duyệt ({@code approverScope}) được tính lại theo tổng tiền mới.
     */
    ExpenseVoucherDto updateItems(Long id, Long editorUserId,
                                  UpdateExpenseItemsRequest req);

    /** Gợi ý số phiếu chi kế tiếp = số phiếu gần nhất + 1 (quay vòng về 1 khi đạt 15000). */
    String suggestNextPaymentNumber();

    // ── Cấu hình duyệt (OWNER quản lý) ────────────────────────────────────────
    ExpenseApprovalConfigDto getApprovalConfig();
    ExpenseApprovalConfigDto updateApprovalConfig(Long editorUserId, ExpenseApprovalConfigDto dto);
}