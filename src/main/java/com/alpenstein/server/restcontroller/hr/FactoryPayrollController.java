package com.alpenstein.server.restcontroller.hr;

import com.alpenstein.server.dto.factorypayroll.FactoryPayrollDtos.*;
import com.alpenstein.server.dto.response.ApiResponse;
import com.alpenstein.server.entity.FactoryKpiBonus;
import com.alpenstein.server.entity.User;
import com.alpenstein.server.enumtype.PayrollDepartment;
import com.alpenstein.server.enumtype.StatusCode;
import com.alpenstein.server.service.FactoryKpiService;
import com.alpenstein.server.service.FactoryPayrollService;
import com.alpenstein.server.entity.MonthlyAdjustment;
import com.alpenstein.server.service.attendance.AttendanceTemplateService;
import com.alpenstein.server.service.attendance.PayrollAdjustmentTemplateService;
import com.alpenstein.server.service.hr.HrService;
import com.alpenstein.server.service.hr.PayrollAdjustmentService;
import com.alpenstein.server.service.hr.PayrollDepartmentResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * API "QUẢN LÝ LƯƠNG" cho nhân viên MỌI BỘ PHẬN + quản trị bảng chấm công.
 *
 * <pre>
 *  ── Nhân viên ───────────────────────────────────────────────────────────────
 *  GET  /api/factory-payroll/me                    → bộ phận / role nhận lương của tôi
 *  GET  /api/factory-payroll/periods               → danh sách tháng ĐÃ QUA để chọn
 *  GET  /api/factory-payroll/my-payslip?month&year → phiếu lương tháng đó
 *
 *  ── OWNER / ADMIN / HR / SUPER_ACCOUNTANT ───────────────────────────────────
 *  GET  /api/factory-payroll/departments                        → 5 bộ phận
 *  GET  /api/factory-payroll/sheets?department                  → các bảng đã upload
 *  GET  /api/factory-payroll/sheets/periods?department          → tháng thao tác được
 *  GET  /api/factory-payroll/sheets/status?month&year&department→ trạng thái 1 bộ phận
 *  GET  /api/factory-payroll/sheets/status-all?month&year       → trạng thái CẢ 5 bộ phận
 *  POST /api/factory-payroll/sheets/upload?month&year&department
 *  POST /api/factory-payroll/exceptions/upload?month&year&department
 *  POST /api/factory-payroll/leaves/upload?month&year&department
 *  DEL  /api/factory-payroll/files/{kind}?month&year&department
 *  POST /api/factory-payroll/finalize?month&year&department     → HOÀN TẤT
 *  POST /api/factory-payroll/reopen?month&year&department       → mở lại
 *  GET  /api/factory-payroll/department-payroll?month&year&department
 *                                                → 2 bảng Phiếu lương + Ngày công
 *  GET  /api/factory-payroll/employee-attendance?userId&month&year
 *  GET  /api/factory-payroll/employee-driver?userId&month&year
 *  GET  /api/factory-payroll/kpi?month&year
 *  POST /api/factory-payroll/kpi/recompute?month&year&securityRate
 * </pre>
 */
@Slf4j
@RestController
@RequestMapping("/api/factory-payroll")
@RequiredArgsConstructor
public class FactoryPayrollController {

    private final FactoryPayrollService payrollService;
    private final FactoryKpiService kpiService;
    private final PayrollDepartmentResolver deptResolver;
    private final PayrollAdjustmentService adjustmentService;
    private final HrService hrService;

    /** Các role được quản trị bảng chấm công. */
    private static final String ADMIN_ROLES = "hasAnyRole('OWNER','ADMIN','HR','SUPER_ACCOUNTANT')";

    // ══════════════════════════════════════════════════════════════════════════
    // NHÂN VIÊN
    // ══════════════════════════════════════════════════════════════════════════

    /**
     * Bộ phận + role NHẬN LƯƠNG của tài khoản đang đăng nhập.
     * FE dùng để biết có hiện bảng "Thưởng KPI sản xuất" hay panel số km hay không.
     */
    @GetMapping("/me")
    public ResponseEntity<ApiResponse<Map<String, Object>>> me(@AuthenticationPrincipal User user) {
        try {
            PayrollDepartment d = deptResolver.departmentOf(user);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", user.getId());
            m.put("fullName", user.getFullName());
            m.put("payrollRole", deptResolver.payrollRoleOf(user) != null
                    ? deptResolver.payrollRoleOf(user).name() : null);
            m.put("roleLabel", deptResolver.roleLabelOf(user));
            m.put("department", d != null ? d.name() : null);
            m.put("departmentLabel", d != null ? d.getLabel() : null);
            m.put("hasKpiBonus", d != null && d.isKpiBonus());
            m.put("attendanceBased", d != null && d.isAttendanceBased());
            m.put("hasPayroll", d != null);
            return ResponseEntity.ok(ApiResponse.success(m, "OK"));
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    /** Các tháng ĐÃ KẾT THÚC — tháng hiện tại không có trong danh sách. */
    @GetMapping("/periods")
    public ResponseEntity<ApiResponse<List<PeriodOptionDto>>> periods(
            @AuthenticationPrincipal User user) {
        try {
            PayrollDepartment d = deptResolver.departmentOf(user);
            return ResponseEntity.ok(ApiResponse.success(payrollService.availablePeriods(d), "OK"));
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    /**
     * Phiếu lương của chính nhân viên đang đăng nhập.
     * {@code status = PROCESSING} khi OWNER chưa bấm "Hoàn tất" cho tháng + bộ phận.
     */
    @GetMapping("/my-payslip")
    public ResponseEntity<ApiResponse<MyPayslipDto>> myPayslip(
            @AuthenticationPrincipal User user,
            @RequestParam int month,
            @RequestParam int year) {
        try {
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.getMyPayslip(user, month, year), "OK"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            log.error("[FactoryPayroll] Lỗi lấy phiếu lương {}/{}", month, year, e);
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // QUẢN TRỊ BẢNG CHẤM CÔNG
    // ══════════════════════════════════════════════════════════════════════════

    /** Danh sách 5 bộ phận để FE dựng tab. */
    @GetMapping("/departments")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> departments() {
        List<Map<String, Object>> out = Arrays.stream(PayrollDepartment.values())
                .map(d -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("code", d.name());
                    m.put("label", d.getLabel());
                    m.put("attendanceBased", d.isAttendanceBased());
                    m.put("hasKpiBonus", d.isKpiBonus());
                    m.put("employeeCount", payrollService.employeesOf(d).size());
                    return m;
                })
                .toList();
        return ResponseEntity.ok(ApiResponse.success(out, "OK"));
    }

    @GetMapping("/sheets")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<List<AttendanceSheetDto>>> sheets(
            @RequestParam(required = false) String department) {
        try {
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.listSheets(PayrollDepartment.parse(department)), "OK"));
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    /** OWNER upload bảng chấm công Excel cho 1 tháng × bộ phận. Upload lại = GHI ĐÈ. */
    @PostMapping(value = "/sheets/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<AttendanceImportResultDto>> uploadSheet(
            @AuthenticationPrincipal User user,
            @RequestParam("file") MultipartFile file,
            @RequestParam int month,
            @RequestParam int year,
            @RequestParam(defaultValue = "FACTORY") String department) {
        try {
            if (file == null || file.isEmpty())
                return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, "Vui lòng chọn file"));

            PayrollDepartment d = requireDept(department);
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.uploadSheet(file, month, year, d, user),
                    "Đã tải lên bảng chấm công %s tháng %d/%d".formatted(d.getLabel(), month, year)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            log.error("[FactoryPayroll] Lỗi upload chấm công {}/{}", month, year, e);
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    /** Các tháng được phép thao tác: tháng hiện tại + quá khứ, KHÔNG có tương lai. */
    @GetMapping("/sheets/periods")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<List<PeriodOptionDto>>> uploadablePeriods(
            @RequestParam(defaultValue = "FACTORY") String department) {
        try {
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.uploadablePeriods(requireDept(department)), "OK"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    /** Trạng thái 3 loại file + cờ Hoàn tất của 1 tháng × bộ phận. */
    @GetMapping("/sheets/status")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<AttendanceSheetDto>> monthStatus(
            @RequestParam int month, @RequestParam int year,
            @RequestParam(defaultValue = "FACTORY") String department) {
        try {
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.monthStatus(month, year, requireDept(department)), "OK"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    /** Trạng thái của CẢ 5 bộ phận trong 1 tháng — FE dựng tab bar 1 lần. */
    @GetMapping("/sheets/status-all")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<List<AttendanceSheetDto>>> monthStatusAll(
            @RequestParam int month, @RequestParam int year) {
        try {
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.monthStatusAll(month, year), "OK"));
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    // ── Lịch nghỉ / đi trễ / về sớm của BỘ PHẬN ───────────────────────────────

    @PostMapping(value = "/exceptions/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<AttendanceImportResultDto>> uploadExceptions(
            @AuthenticationPrincipal User user,
            @RequestParam("file") MultipartFile file,
            @RequestParam int month, @RequestParam int year,
            @RequestParam(defaultValue = "FACTORY") String department) {
        try {
            if (file == null || file.isEmpty())
                return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, "Vui lòng chọn file"));
            PayrollDepartment d = requireDept(department);
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.uploadExceptionFile(file, month, year, d, user),
                    "Đã tải lên lịch nghỉ %s tháng %d/%d".formatted(d.getLabel(), month, year)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            log.error("[FactoryPayroll] Lỗi upload lịch nghỉ {}/{}", month, year, e);
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    // ── Đơn xin đi trễ / về sớm / nghỉ phép CÁ NHÂN ───────────────────────────

    @PostMapping(value = "/leaves/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<AttendanceImportResultDto>> uploadLeaves(
            @AuthenticationPrincipal User user,
            @RequestParam("file") MultipartFile file,
            @RequestParam int month, @RequestParam int year,
            @RequestParam(defaultValue = "FACTORY") String department) {
        try {
            if (file == null || file.isEmpty())
                return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, "Vui lòng chọn file"));
            PayrollDepartment d = requireDept(department);
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.uploadLeaveFile(file, month, year, d, user),
                    "Đã tải lên đơn xin nghỉ %s tháng %d/%d".formatted(d.getLabel(), month, year)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            log.error("[FactoryPayroll] Lỗi upload đơn xin nghỉ {}/{}", month, year, e);
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    // ── Xoá file của tháng × bộ phận ──────────────────────────────────────────

    /** @param kind ATTENDANCE | EXCEPTION | LEAVE */
    @DeleteMapping("/files/{kind}")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<String>> deleteFile(
            @PathVariable String kind,
            @RequestParam int month, @RequestParam int year,
            @RequestParam(defaultValue = "FACTORY") String department) {
        try {
            FactoryPayrollService.FileKind k =
                    FactoryPayrollService.FileKind.valueOf(kind.toUpperCase());
            PayrollDepartment d = requireDept(department);
            payrollService.deleteFile(k, month, year, d);
            return ResponseEntity.ok(ApiResponse.success("OK",
                    "Đã xoá file của %s tháng %d/%d".formatted(d.getLabel(), month, year)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            log.error("[FactoryPayroll] Lỗi xoá file {} {}/{}", kind, month, year, e);
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    // ── HOÀN TẤT / MỞ LẠI ─────────────────────────────────────────────────────

    /** OWNER bấm "Hoàn tất" — nhân viên bộ phận đó xem được phiếu lương của tháng. */
    @PostMapping("/finalize")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<AttendanceSheetDto>> finalizePeriod(
            @AuthenticationPrincipal User user,
            @RequestParam int month, @RequestParam int year,
            @RequestParam(defaultValue = "FACTORY") String department) {
        try {
            PayrollDepartment d = requireDept(department);
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.finalizePeriod(month, year, d, user),
                    "Đã hoàn tất xử lý lương %s tháng %d/%d".formatted(d.getLabel(), month, year)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            log.error("[FactoryPayroll] Lỗi hoàn tất lương {}/{}", month, year, e);
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    /** Mở lại tháng đã hoàn tất — nhân viên quay về "Đang xử lý lương". */
    @PostMapping("/reopen")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<AttendanceSheetDto>> reopenPeriod(
            @RequestParam int month, @RequestParam int year,
            @RequestParam(defaultValue = "FACTORY") String department) {
        try {
            PayrollDepartment d = requireDept(department);
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.reopenPeriod(month, year, d),
                    "Đã mở lại tháng %d/%d của %s".formatted(month, year, d.getLabel())));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    // ── 2 bảng OWNER xem sau khi Hoàn tất ─────────────────────────────────────

    @GetMapping("/department-payroll")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<DepartmentPayrollDto>> departmentPayroll(
            @RequestParam int month, @RequestParam int year,
            @RequestParam(defaultValue = "FACTORY") String department) {
        try {
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.departmentPayroll(month, year, requireDept(department)), "OK"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            log.error("[FactoryPayroll] Lỗi lấy bảng lương bộ phận {}/{}", month, year, e);
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    /** Chi tiết ngày công của 1 nhân viên — OWNER bấm vào 1 dòng trong bảng. */
    @GetMapping("/employee-attendance")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<AttendanceSummaryDto>> employeeAttendance(
            @RequestParam Long userId, @RequestParam int month, @RequestParam int year) {
        try {
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.employeeAttendance(userId, month, year), "OK"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    /** Số km theo ngày của 1 tài xế — OWNER bấm vào 1 dòng tài xế. */
    @GetMapping("/employee-driver")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<DriverMonthDto>> employeeDriver(
            @RequestParam Long userId, @RequestParam int month, @RequestParam int year) {
        try {
            return ResponseEntity.ok(ApiResponse.success(
                    payrollService.employeeDriverMonth(userId, month, year), "OK"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    // ── Tải file Excel mẫu ────────────────────────────────────────────────────

    /** Template lịch nghỉ — đã kê sẵn từng ngày của tháng. */
    @GetMapping("/templates/exception")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<Resource> exceptionTemplate(
            @RequestParam int month, @RequestParam int year) throws Exception {
        byte[] data = AttendanceTemplateService.buildExceptionTemplate(month, year);
        return xlsx(data, AttendanceTemplateService.exceptionFileName(month, year));
    }

    /**
     * DANH SÁCH NHÂN SỰ CỦA BỘ PHẬN — modal "Chi tiết bộ phận".
     *
     * <p>Không nhận tháng/năm: trả về ai đang thuộc bộ phận ngay lúc gọi, để
     * OWNER đối chiếu trước khi tải bảng chấm công lên.
     */
    @GetMapping("/departments/{department}/members")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<DepartmentMembersDto>> departmentMembers(
            @PathVariable String department) {
        PayrollDepartment d = requireDept(department);
        return ResponseEntity.ok(ApiResponse.success(payrollService.departmentMembers(d), "OK"));
    }

    /**
     * Template đơn xin nghỉ cá nhân — cột Nhân viên là dropdown lấy đúng danh
     * sách nhân sự CỦA BỘ PHẬN đang chọn nên không lo gõ sai tên.
     */
    @GetMapping("/templates/leave")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<Resource> leaveTemplate(
            @RequestParam int month, @RequestParam int year,
            @RequestParam(defaultValue = "FACTORY") String department) throws Exception {
        PayrollDepartment d = requireDept(department);
        List<String> names = payrollService.employeesOf(d).stream()
                .map(User::getFullName)
                .filter(n -> n != null && !n.isBlank())
                .distinct()
                .toList();
        byte[] data = AttendanceTemplateService.buildLeaveRequestTemplate(month, year, names);
        return xlsx(data, AttendanceTemplateService.leaveFileName(month, year));
    }

    // ══════════════════════════════════════════════════════════════════════════
    // THƯỞNG & PHỤ CẤP THEO THÁNG
    // ══════════════════════════════════════════════════════════════════════════

    /**
     * Template import THƯỞNG — ID + Họ tên điền sẵn theo bộ phận đang chọn,
     * nhãn thưởng gõ 1 lần ở ô B2 và áp dụng cho cả file.
     */
    @GetMapping("/templates/bonus")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<Resource> bonusTemplate(
            @RequestParam int month, @RequestParam int year,
            @RequestParam(defaultValue = "FACTORY") String department) throws Exception {
        PayrollDepartment d = requireDept(department);
        byte[] data = PayrollAdjustmentTemplateService.buildBonusTemplate(
                month, year, payrollService.employeesOf(d));
        return xlsx(data, PayrollAdjustmentTemplateService.bonusFileName(month, year));
    }

    /**
     * Template import PHỤ CẤP — mỗi nhân viên có sẵn 4 cặp (Khoản, Số tiền),
     * ô Khoản là dropdown lấy từ danh mục {@code AllowanceLabel}.
     */
    @GetMapping("/templates/allowance")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<Resource> allowanceTemplate(
            @RequestParam int month, @RequestParam int year,
            @RequestParam(defaultValue = "FACTORY") String department) throws Exception {
        PayrollDepartment d = requireDept(department);
        List<String> labels = hrService.listAllowanceLabels().stream()
                .map(l -> l.getName())
                .filter(n -> n != null && !n.isBlank())
                .toList();
        byte[] data = PayrollAdjustmentTemplateService.buildAllowanceTemplate(
                month, year, payrollService.employeesOf(d), labels);
        return xlsx(data, PayrollAdjustmentTemplateService.allowanceFileName(month, year));
    }

    @PostMapping(value = "/bonus/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<PayrollAdjustmentService.ImportResult>> uploadBonus(
            @RequestParam("file") MultipartFile file,
            @RequestParam int month, @RequestParam int year) {
        try {
            if (file == null || file.isEmpty())
                return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, "Vui lòng chọn file"));
            return ResponseEntity.ok(ApiResponse.success(
                    adjustmentService.importBonus(file, month, year),
                    "Đã import thưởng tháng %d/%d".formatted(month, year)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            log.error("[FactoryPayroll] Lỗi import thưởng {}/{}", month, year, e);
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    @PostMapping(value = "/allowance/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<PayrollAdjustmentService.ImportResult>> uploadAllowance(
            @RequestParam("file") MultipartFile file,
            @RequestParam int month, @RequestParam int year) {
        try {
            if (file == null || file.isEmpty())
                return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, "Vui lòng chọn file"));
            return ResponseEntity.ok(ApiResponse.success(
                    adjustmentService.importAllowance(file, month, year),
                    "Đã import phụ cấp tháng %d/%d".formatted(month, year)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            log.error("[FactoryPayroll] Lỗi import phụ cấp {}/{}", month, year, e);
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    /** Số dòng thưởng / phụ cấp đã import của kỳ — FE hiện badge "Đã có". */
    @GetMapping("/adjustments/status")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<Map<String, Long>>> adjustmentStatus(
            @RequestParam int month, @RequestParam int year) {
        return ResponseEntity.ok(ApiResponse.success(adjustmentService.counts(month, year), "OK"));
    }

    /**
     * DANH SÁCH CÁC KHOẢN THƯỞNG đã có trong kỳ.
     *
     * <p>Mỗi khoản là một nhãn riêng, tải lên từ một file riêng. FE dùng danh
     * sách này để hiện "đã tải những khoản nào" kèm nút xoá từng khoản, thay vì
     * chỉ hiện một con số tổng không nói lên điều gì.
     */
    @GetMapping("/adjustments/bonus/batches")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<List<PayrollAdjustmentService.AdjustmentBatch>>> bonusBatches(
            @RequestParam int month, @RequestParam int year) {
        return ResponseEntity.ok(ApiResponse.success(
                adjustmentService.bonusBatches(month, year), "OK"));
    }

    /**
     * Xoá ĐÚNG MỘT khoản thưởng của kỳ.
     *
     * <p>Cần thiết vì import thưởng nay chỉ THÊM phần còn thiếu, không ghi đè.
     * Muốn sửa số tiền đã nhập thì xoá khoản đó rồi tải lại file mới — các khoản
     * khác của cùng tháng không bị ảnh hưởng.
     */
    @DeleteMapping("/adjustments/bonus")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<String>> clearBonusLabel(
            @RequestParam int month, @RequestParam int year,
            @RequestParam String label) {
        try {
            adjustmentService.clearBonusLabel(month, year, label);
            return ResponseEntity.ok(ApiResponse.success("OK", "Đã xoá khoản thưởng \"" + label + "\""));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        }
    }

    @DeleteMapping("/adjustments/{type}")
    @PreAuthorize(ADMIN_ROLES)
    public ResponseEntity<ApiResponse<String>> clearAdjustments(
            @PathVariable String type,
            @RequestParam int month, @RequestParam int year) {
        try {
            MonthlyAdjustment.Type t = MonthlyAdjustment.Type.valueOf(type.toUpperCase());
            adjustmentService.clear(month, year, t);
            return ResponseEntity.ok(ApiResponse.success("OK", "Đã xoá dữ liệu đã import"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, "Loại không hợp lệ: " + type));
        }
    }

    private ResponseEntity<Resource> xlsx(byte[] data, String filename) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .contentLength(data.length)
                .body(new ByteArrayResource(data));
    }

    // ══════════════════════════════════════════════════════════════════════════
    // KPI (chỉ bộ phận Xưởng sản xuất)
    // ══════════════════════════════════════════════════════════════════════════

    @GetMapping("/kpi")
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','HR','SUPER_ACCOUNTANT','SUPER_FACTORY_WORKER','FACTORY_MANAGER')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> kpi(
            @RequestParam int month, @RequestParam int year) {
        try {
            payrollService.validatePastPeriod(month, year);
            return ResponseEntity.ok(ApiResponse.success(toKpiMap(kpiService.getOrCompute(month, year)), "OK"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    @PostMapping("/kpi/recompute")
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> recompute(
            @RequestParam int month, @RequestParam int year,
            @RequestParam(required = false) Long securityRate) {
        try {
            payrollService.validatePastPeriod(month, year);
            // Bỏ trống securityRate = giữ nguyên mức đã dùng cho tháng này.
            return ResponseEntity.ok(ApiResponse.success(
                    toKpiMap(kpiService.recompute(month, year, securityRate)),
                    "Đã tính lại thưởng KPI"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.BAD_REQUEST, e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(StatusCode.INTERNAL_SERVER_ERROR, e.getMessage()));
        }
    }

    private Map<String, Object> toKpiMap(FactoryKpiBonus k) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("month", k.getMonth());
        m.put("year", k.getYear());
        m.put("totalOutputKg", k.getTotalOutputKg());
        m.put("totalOutputTon", k.getTotalOutputTon());
        m.put("ratePerTon", k.getRatePerTon());
        m.put("securityRate", k.getSecurityRate());
        m.put("bonusPool", k.getBonusPool());
        m.put("carryOverIn", k.getCarryOverIn());
        m.put("carryOverOut", k.getCarryOverOut());
        m.put("securityTotal", k.getSecurityTotal());
        m.put("distributedTotal", k.getDistributedTotal());
        m.put("totalWeight", k.getTotalWeight());
        // Quỹ dư đầu vào tách theo tháng phát sinh — để card tổng hợp nói được
        // "513.000đ gồm 113.000đ của T6 và 400.000đ của T7"
        m.put("carryOverInDetail", kpiService.carryOverInDetail(k.getMonth(), k.getYear()).stream()
                .map(e -> {
                    Map<String, Object> cm = new LinkedHashMap<>();
                    cm.put("month", e.getMonth());
                    cm.put("year", e.getYear());
                    cm.put("amount", e.getAmount());
                    cm.put("label", "T%d/%d".formatted(e.getMonth(), e.getYear()));
                    return cm;
                }).toList());
        m.put("items", k.getItems().stream().map(i -> {
            Map<String, Object> im = new LinkedHashMap<>();
            im.put("userId", i.getUser() != null ? i.getUser().getId() : null);
            im.put("userFullName", i.getUserFullName());
            im.put("role", i.getRole() != null ? i.getRole().name() : null);
            im.put("roleLabel", i.getRoleLabel());
            im.put("weight", i.getWeight());
            im.put("fixedAmountRole", i.getFixedAmountRole());
            im.put("rawAmount", i.getRawAmount());
            im.put("amount", i.getAmount());
            return im;
        }).toList());
        return m;
    }

    // ══════════════════════════════════════════════════════════════════════════

    private PayrollDepartment requireDept(String raw) {
        PayrollDepartment d = PayrollDepartment.parse(raw);
        if (d == null) throw new IllegalArgumentException("Bộ phận không hợp lệ: " + raw);
        return d;
    }
}