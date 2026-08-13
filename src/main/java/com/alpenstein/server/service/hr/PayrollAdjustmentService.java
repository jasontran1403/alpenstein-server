package com.alpenstein.server.service.hr;

import com.alpenstein.server.entity.MonthlyAdjustment;
import com.alpenstein.server.entity.MonthlyAdjustment.Type;
import com.alpenstein.server.entity.User;
import com.alpenstein.server.repository.AllowanceLabelRepository;
import com.alpenstein.server.repository.MonthlyAdjustmentRepository;
import com.alpenstein.server.repository.UserRepository;
import com.alpenstein.server.service.attendance.PayrollAdjustmentTemplateService;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.text.Normalizer;
import java.util.*;

/**
 * IMPORT THƯỞNG & PHỤ CẤP THEO THÁNG từ file Excel do OWNER tải lên.
 *
 * <h3>Nguyên tắc</h3>
 * <ul>
 *   <li><b>Khớp bằng ID nhân viên</b>, không khớp bằng họ tên. Tên trong file chỉ
 *       để người nhập nhìn; lệch tên thì cảnh báo chứ không chặn.</li>
 *   <li><b>Import lại = thay thế</b> toàn bộ khoản cùng loại của tháng đó. File
 *       Excel là nguồn sự thật duy nhất, tránh cộng dồn khi tải lên nhiều lần.</li>
 *   <li><b>Nhãn phụ cấp phải có sẵn</b> trong danh mục. Nhãn lạ bị từ chối theo
 *       dòng thay vì âm thầm tạo nhãn mới — nếu không danh mục sẽ loạn vì lỗi gõ.</li>
 *   <li><b>Không nhận phụ cấp cơm</b> qua file: hệ thống đã tự tính theo số ngày
 *       đi làm, nhận thêm ở đây sẽ cộng trùng.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PayrollAdjustmentService {

    private final MonthlyAdjustmentRepository adjustmentRepo;
    private final AllowanceLabelRepository allowanceLabelRepo;
    private final UserRepository userRepo;

    /** Kết quả import, trả về cho FE hiển thị. */
    @Data @Builder
    public static class ImportResult {
        private int rowsRead;
        private int saved;
        private long totalAmount;
        private String label;
        private List<String> warnings;
        private List<String> errors;

        /**
         * Số dòng BỊ BỎ QUA vì nhân viên đã có khoản cùng nhãn trong kỳ.
         * Đây là con số quan trọng nhất khi tải lại file sau lúc thêm nhân viên:
         * người cũ phải nằm hết ở đây, chỉ người mới mới được ghi vào.
         */
        private int skippedExisting;

        /** Số dòng đã có sẵn trong hệ thống TRƯỚC khi import lần này. */
        private int existingBefore;

        /** TRUE nếu nhãn này đã từng được tải lên trong kỳ. */
        private boolean labelExisted;
    }

    /** Một khoản thưởng đã có trong kỳ — FE liệt kê để biết đã tải những gì. */
    @Data @Builder
    public static class AdjustmentBatch {
        private String label;
        private int employeeCount;
        private long totalAmount;
        private Long createdAt;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // TRUY VẤN
    // ══════════════════════════════════════════════════════════════════════════

    /** Khoản theo tháng của CẢ KỲ, gom theo userId — nạp 1 lần khi dựng bảng lương. */
    @Transactional(readOnly = true)
    public Map<Long, List<MonthlyAdjustment>> byUserForPeriod(int month, int year) {
        Map<Long, List<MonthlyAdjustment>> out = new HashMap<>();
        for (MonthlyAdjustment a : adjustmentRepo.findByPeriod(month, year)) {
            if (a.getUser() == null) continue;
            out.computeIfAbsent(a.getUser().getId(), k -> new ArrayList<>()).add(a);
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<MonthlyAdjustment> forUser(Long userId, int month, int year) {
        return adjustmentRepo.findByUserAndPeriod(userId, month, year);
    }

    /** Số dòng đã import của từng loại — FE hiện "Đã có / Chưa có". */
    @Transactional(readOnly = true)
    public Map<String, Long> counts(int month, int year) {
        Map<String, Long> m = new LinkedHashMap<>();
        m.put("bonus", adjustmentRepo.countByMonthAndYearAndType(month, year, Type.BONUS));
        m.put("allowance", adjustmentRepo.countByMonthAndYearAndType(month, year, Type.ALLOWANCE));
        return m;
    }

    @Transactional
    public void clear(int month, int year, Type type) {
        adjustmentRepo.deleteByPeriodAndType(month, year, type);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // IMPORT THƯỞNG
    // ══════════════════════════════════════════════════════════════════════════

    /**
     * IMPORT MỘT KHOẢN THƯỞNG.
     *
     * <h3>Vì sao KHÔNG xoá rồi ghi lại như phụ cấp</h3>
     * Một tháng có thể có nhiều khoản thưởng khác nhau (lì xì Tết, thưởng chuyên
     * cần, thưởng dự án…), mỗi khoản một file. Nếu vẫn xoá theo (kỳ + loại) như
     * trước thì tải file thứ hai lên sẽ thổi bay khoản thứ nhất — mà lỗi này im
     * lặng, chỉ lộ ra khi kế toán phát hiện thiếu tiền ở phiếu lương.
     *
     * <h3>Quy tắc</h3>
     * Phạm vi thao tác là (kỳ + BONUS + NHÃN). Trong một nhãn, mỗi nhân viên chỉ
     * có đúng một dòng:
     * <ul>
     *   <li>Nhân viên ĐÃ CÓ khoản mang nhãn này → BỎ QUA, giữ nguyên số cũ.</li>
     *   <li>Nhân viên CHƯA CÓ → thêm mới.</li>
     * </ul>
     * Nhờ vậy khi thêm người giữa tháng, OWNER chỉ cần tải lại đúng file cũ:
     * người cũ không bị đụng tới, người mới được bổ sung.
     *
     * <p>Muốn SỬA số tiền đã nhập thì xoá hẳn khoản đó bằng
     * {@link #clearBonusLabel} rồi tải lại — cố tình bắt phải thao tác rõ ràng,
     * để không ai vô tình ghi đè tiền thưởng đã chốt.
     */
    @Transactional
    public ImportResult importBonus(MultipartFile file, int month, int year) {
        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        List<MonthlyAdjustment> batch = new ArrayList<>();
        int rowsRead = 0, skipped = 0;
        long total = 0;
        String label;
        int existingBefore;

        try (InputStream in = file.getInputStream(); Workbook wb = WorkbookFactory.create(in)) {
            Sheet sh = wb.getSheetAt(0);

            label = str(cell(sh, PayrollAdjustmentTemplateService.BONUS_LABEL_ROW,
                    PayrollAdjustmentTemplateService.BONUS_LABEL_COL));
            if (label == null || label.isBlank())
                throw new IllegalArgumentException(
                        "Chưa điền \"Nhãn thưởng\" ở ô B2 — đây là tên khoản thưởng dùng chung cho cả file.");
            label = label.trim();

            // Ai đã có khoản mang ĐÚNG nhãn này trong kỳ.
            List<MonthlyAdjustment> existing =
                    adjustmentRepo.findByPeriodTypeAndLabel(month, year, Type.BONUS, label);
            existingBefore = existing.size();
            Set<Long> alreadyHave = new HashSet<>();
            for (MonthlyAdjustment a : existing) {
                if (a.getUser() != null) alreadyHave.add(a.getUser().getId());
            }

            Map<Long, User> users = userIndex();

            // Trong PHẠM VI MỘT FILE cũng phải chống trùng: người nhập hay copy
            // nhầm một dòng thành hai, nếu không chặn thì nhân viên đó lĩnh đôi.
            Set<Long> seenInFile = new HashSet<>();

            for (int r = 0; r <= sh.getLastRowNum(); r++) {
                Row row = sh.getRow(r);
                if (row == null) continue;

                Long userId = asLong(cell(row, 0));
                if (userId == null) continue;          // dòng tiêu đề / dòng trống

                rowsRead++;
                User u = users.get(userId);
                if (u == null) {
                    errors.add("Dòng %d: không tìm thấy nhân viên ID %d".formatted(r + 1, userId));
                    continue;
                }
                warnIfNameMismatch(warnings, r, u, str(cell(row, 1)));

                if (alreadyHave.contains(userId)) {
                    skipped++;
                    continue;                          // đã có — giữ nguyên số cũ
                }
                if (!seenInFile.add(userId)) {
                    warnings.add("Dòng %d: nhân viên %s xuất hiện nhiều lần trong file — chỉ lấy dòng đầu"
                            .formatted(r + 1, u.getFullName()));
                    continue;
                }

                long amount = asMoney(cell(row, 2));
                if (amount <= 0) continue;             // để trống = không có thưởng

                batch.add(MonthlyAdjustment.builder()
                        .user(u).month(month).year(year)
                        .type(Type.BONUS).label(label).amount(amount)
                        .build());
                total += amount;
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.error("[Adjustment] Lỗi đọc file thưởng {}/{}", month, year, e);
            throw new IllegalArgumentException("Không đọc được file Excel: " + e.getMessage());
        }

        // KHÔNG xoá gì cả — chỉ thêm phần còn thiếu.
        adjustmentRepo.saveAll(batch);

        if (existingBefore > 0 && batch.isEmpty()) {
            warnings.add(("Khoản \"%s\" đã có đủ %d nhân viên trong tháng %d/%d — "
                    + "không có ai mới để thêm.").formatted(label, existingBefore, month, year));
        }

        log.info("[Adjustment] Thưởng \"{}\" {}/{}: đọc {} dòng · thêm mới {} · bỏ qua {} (đã có) · tổng thêm {}đ",
                label, month, year, rowsRead, batch.size(), skipped, total);

        return ImportResult.builder()
                .rowsRead(rowsRead).saved(batch.size()).totalAmount(total)
                .label(label)
                .skippedExisting(skipped)
                .existingBefore(existingBefore)
                .labelExisted(existingBefore > 0)
                .warnings(warnings).errors(errors).build();
    }

    /** Các khoản thưởng đã có trong kỳ — FE hiện danh sách kèm nút xoá từng khoản. */
    @Transactional(readOnly = true)
    public List<AdjustmentBatch> bonusBatches(int month, int year) {
        Map<String, List<MonthlyAdjustment>> byLabel = new LinkedHashMap<>();
        for (MonthlyAdjustment a : adjustmentRepo.findByPeriodAndTypeWithUser(month, year, Type.BONUS)) {
            byLabel.computeIfAbsent(a.getLabel(), k -> new ArrayList<>()).add(a);
        }

        List<AdjustmentBatch> out = new ArrayList<>();
        byLabel.forEach((label, rows) -> out.add(AdjustmentBatch.builder()
                .label(label)
                .employeeCount(rows.size())
                .totalAmount(rows.stream().mapToLong(a -> a.getAmount() == null ? 0L : a.getAmount()).sum())
                .createdAt(rows.stream().map(MonthlyAdjustment::getCreatedAt)
                        .filter(java.util.Objects::nonNull).min(Long::compareTo).orElse(null))
                .build()));
        return out;
    }

    /** Xoá ĐÚNG MỘT khoản thưởng của kỳ, không đụng tới các khoản khác. */
    @Transactional
    public void clearBonusLabel(int month, int year, String label) {
        if (label == null || label.isBlank())
            throw new IllegalArgumentException("Chưa chỉ định khoản thưởng cần xoá.");
        adjustmentRepo.deleteByPeriodTypeAndLabel(month, year, Type.BONUS, label.trim());
        log.info("[Adjustment] Đã xoá khoản thưởng \"{}\" của {}/{}", label, month, year);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // IMPORT PHỤ CẤP
    // ══════════════════════════════════════════════════════════════════════════

    @Transactional
    public ImportResult importAllowance(MultipartFile file, int month, int year) {
        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        List<MonthlyAdjustment> batch = new ArrayList<>();
        int rowsRead = 0;
        long total = 0;

        // Đối chiếu nhãn KHÔNG phân biệt hoa thường / dấu, nhưng LƯU theo đúng
        // chính tả trong danh mục để phiếu lương hiển thị nhất quán.
        Map<String, String> labelIndex = new HashMap<>();
        allowanceLabelRepo.findAll().forEach(l -> labelIndex.put(norm(l.getName()), l.getName()));

        try (InputStream in = file.getInputStream(); Workbook wb = WorkbookFactory.create(in)) {
            Sheet sh = wb.getSheetAt(0);
            Map<Long, User> users = userIndex();

            for (int r = 0; r <= sh.getLastRowNum(); r++) {
                Row row = sh.getRow(r);
                if (row == null) continue;

                Long userId = asLong(cell(row, 0));
                if (userId == null) continue;

                rowsRead++;
                User u = users.get(userId);
                if (u == null) {
                    errors.add("Dòng %d: không tìm thấy nhân viên ID %d".formatted(r + 1, userId));
                    continue;
                }
                warnIfNameMismatch(warnings, r, u, str(cell(row, 1)));

                // Duyệt các cặp (Nhãn, Số tiền) từ cột C trở đi
                for (int c = 2; c + 1 <= row.getLastCellNum(); c += 2) {
                    String rawLabel = str(cell(row, c));
                    long amount = asMoney(cell(row, c + 1));

                    if ((rawLabel == null || rawLabel.isBlank()) && amount <= 0) continue;

                    if (rawLabel == null || rawLabel.isBlank()) {
                        errors.add("Dòng %d: có số tiền %,dđ nhưng chưa chọn khoản phụ cấp"
                                .formatted(r + 1, amount));
                        continue;
                    }
                    if (isMealLabel(rawLabel)) {
                        warnings.add("Dòng %d: bỏ qua \"%s\" — phụ cấp cơm do hệ thống tự tính theo ngày đi làm"
                                .formatted(r + 1, rawLabel));
                        continue;
                    }
                    String canonical = labelIndex.get(norm(rawLabel));
                    if (canonical == null) {
                        errors.add("Dòng %d: khoản \"%s\" không có trong danh mục phụ cấp"
                                .formatted(r + 1, rawLabel));
                        continue;
                    }
                    if (amount <= 0) continue;

                    batch.add(MonthlyAdjustment.builder()
                            .user(u).month(month).year(year)
                            .type(Type.ALLOWANCE).label(canonical).amount(amount)
                            .build());
                    total += amount;
                }
            }
        } catch (Exception e) {
            log.error("[Adjustment] Lỗi đọc file phụ cấp {}/{}", month, year, e);
            throw new IllegalArgumentException("Không đọc được file Excel: " + e.getMessage());
        }

        adjustmentRepo.deleteByPeriodAndType(month, year, Type.ALLOWANCE);
        adjustmentRepo.flush();
        adjustmentRepo.saveAll(batch);

        log.info("[Adjustment] Phụ cấp {}/{}: {} dòng, lưu {} khoản, tổng {}đ",
                month, year, rowsRead, batch.size(), total);

        return ImportResult.builder()
                .rowsRead(rowsRead).saved(batch.size()).totalAmount(total)
                .warnings(warnings).errors(errors).build();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // TIỆN ÍCH
    // ══════════════════════════════════════════════════════════════════════════

    private Map<Long, User> userIndex() {
        Map<Long, User> m = new HashMap<>();
        for (User u : userRepo.findAll()) if (!u.isDeleted()) m.put(u.getId(), u);
        return m;
    }

    private void warnIfNameMismatch(List<String> warnings, int rowIdx, User u, String nameInFile) {
        if (nameInFile == null || nameInFile.isBlank()) return;
        if (!norm(nameInFile).equals(norm(u.getFullName()))) {
            warnings.add("Dòng %d: tên trong file \"%s\" khác hồ sơ \"%s\" — đã dùng theo ID"
                    .formatted(rowIdx + 1, nameInFile, u.getFullName()));
        }
    }

    /** Bỏ dấu + gộp khoảng trắng + chữ thường, để so khớp mềm. */
    private static String norm(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('đ', 'd').replace('Đ', 'D');
        return n.toLowerCase().replaceAll("\\s+", " ").trim();
    }

    private static boolean isMealLabel(String label) {
        return norm(label).contains("com");
    }

    private static Cell cell(Sheet sh, int r, int c) {
        Row row = sh.getRow(r);
        return row != null ? row.getCell(c) : null;
    }

    private static Cell cell(Row row, int c) {
        return row != null ? row.getCell(c) : null;
    }

    private static String str(Cell c) {
        if (c == null) return null;
        return switch (c.getCellType()) {
            case STRING -> c.getStringCellValue().trim();
            case NUMERIC -> String.valueOf((long) c.getNumericCellValue());
            case FORMULA -> {
                try { yield c.getStringCellValue().trim(); }
                catch (Exception e) { yield null; }
            }
            default -> null;
        };
    }

    private static Long asLong(Cell c) {
        if (c == null) return null;
        try {
            if (c.getCellType() == CellType.NUMERIC) return (long) c.getNumericCellValue();
            String s = str(c);
            if (s == null || s.isBlank()) return null;
            return Long.parseLong(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Đọc số tiền. Chấp nhận cả ô số lẫn ô text kiểu "1.200.000" hay "1,200,000"
     * — người dùng hay copy/paste từ nơi khác nên định dạng rất tuỳ hứng.
     */
    private static long asMoney(Cell c) {
        if (c == null) return 0L;
        try {
            if (c.getCellType() == CellType.NUMERIC) return Math.round(c.getNumericCellValue());
            String s = str(c);
            if (s == null || s.isBlank()) return 0L;
            String digits = s.replaceAll("[^0-9]", "");
            return digits.isEmpty() ? 0L : Long.parseLong(digits);
        } catch (Exception e) {
            return 0L;
        }
    }
}