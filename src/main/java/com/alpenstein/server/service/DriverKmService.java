package com.alpenstein.server.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.alpenstein.server.dto.factorypayroll.FactoryPayrollDtos.DriverDayDto;
import com.alpenstein.server.dto.factorypayroll.FactoryPayrollDtos.DriverMonthDto;
import com.alpenstein.server.dto.factorypayroll.FactoryPayrollDtos.DriverOrderDto;
import com.alpenstein.server.entity.Driver;
import com.alpenstein.server.entity.DriverAttendance;
import com.alpenstein.server.entity.Order;
import com.alpenstein.server.entity.User;
import com.alpenstein.server.enumtype.OrderStatus;
import com.alpenstein.server.repository.DriverAttendanceRepository;
import com.alpenstein.server.repository.DriverRepository;
import com.alpenstein.server.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * SỐ KM CHẠY TRONG NGÀY CỦA TÀI XẾ.
 *
 * <p>Tài xế KHÔNG có bảng chấm công. Thay vào đó, trang "Quản lý lương" của tài
 * xế hiển thị lịch tháng y hệt các bộ phận khác, nhưng bấm vào 1 ngày thì cột
 * phải hiện <b>tổng số km đã chạy trong ngày đó</b>.
 *
 * <h3>Nguồn số liệu — ưu tiên giảm dần</h3>
 * <ol>
 *   <li><b>ODOMETER</b> — nhân viên kho chốt odo Vào ca / Kết ca trong
 *       {@link DriverAttendance}. Hiệu số odo chính là số km THẬT của ngày đó.
 *       Tài xế dùng cả xe máy lẫn xe tải thì cộng km của cả hai loại xe.</li>
 *   <li><b>ESTIMATED</b> — không có odo thì ước tính từ các đơn hàng ĐÃ và
 *       ĐANG GIAO được phân công cho tài xế trong ngày:
 *       <pre>km ≈ Σ(số chuyến của đơn) × {@link #kmPerTrip}</pre></li>
 * </ol>
 *
 * <p>Số km ước tính mỗi chuyến cấu hình bằng {@code app.driver.km-per-trip}
 * trong {@code application.yml} (mặc định 20 km/chuyến — quãng đường trung bình
 * kho → khách trong nội thành và ngược lại).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DriverKmService {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /** Đơn được tính km: đã giao xong hoặc đang trên đường giao. */
    private static final Set<OrderStatus> COUNTED_STATUSES = EnumSet.of(
            OrderStatus.DELIVERING,
            OrderStatus.PENDING_PAYMENT,
            OrderStatus.COMPLETED
    );

    private static final Map<OrderStatus, String> STATUS_LABELS = Map.of(
            OrderStatus.DELIVERING, "Đang giao",
            OrderStatus.PENDING_PAYMENT, "Đã giao — chờ thanh toán",
            OrderStatus.COMPLETED, "Hoàn thành"
    );

    /** Số km ƯỚC TÍNH cho mỗi chuyến khi không có dữ liệu odo. */
    @Value("${app.driver.km-per-trip:20}")
    private double kmPerTrip;

    private final OrderRepository orderRepo;
    private final DriverRepository driverRepo;
    private final DriverAttendanceRepository driverAttendanceRepo;

    // ══════════════════════════════════════════════════════════════════════════
    // API CHÍNH
    // ══════════════════════════════════════════════════════════════════════════

    /**
     * Toàn bộ ngày trong tháng của 1 tài xế — luôn trả đủ số ngày của tháng để
     * FE dựng lịch, ngày không chạy thì {@code totalKm = 0}.
     */
    @Transactional(readOnly = true)
    public DriverMonthDto monthOf(User user, int month, int year) {
        Driver driver = driverRepo.findByUser_Id(user.getId()).orElse(null);

        YearMonth ym = YearMonth.of(year, month);
        int len = ym.lengthOfMonth();

        // ── Gom đơn theo NGÀY GIAO ───────────────────────────────────────────
        Map<Integer, List<DriverOrderDto>> ordersByDay = new HashMap<>();
        Map<Integer, Integer> tripsByDay = new HashMap<>();

        if (driver != null) {
            long from = ym.atDay(1).atStartOfDay(VN).toInstant().toEpochMilli();
            long to = ym.atEndOfMonth().atTime(23, 59, 59).atZone(VN).toInstant().toEpochMilli();

            for (Order o : orderRepo.findAll()) {
                if (o.getStatus() == null || !COUNTED_STATUSES.contains(o.getStatus())) continue;

                Long ts = deliveryTimestamp(o);
                if (ts == null || ts < from || ts > to) continue;

                int trips = tripsOf(o, driver);
                if (trips <= 0) continue;      // đơn không phân công cho tài xế này

                int day = Instant.ofEpochMilli(ts).atZone(VN).getDayOfMonth();

                ordersByDay.computeIfAbsent(day, k -> new ArrayList<>()).add(DriverOrderDto.builder()
                        .orderId(o.getId())
                        .orderCode(o.getOrderCode())
                        .status(o.getStatus().name())
                        .statusLabel(STATUS_LABELS.getOrDefault(o.getStatus(), o.getStatus().name()))
                        .customerName(firstNonBlank(o.getCompanyName(), o.getCustomerName()))
                        .deliveryAddress(firstNonBlank(
                                o.getDeliveryAddress(), o.getShippingAddress(), o.getCompanyAddress()))
                        .warehouseName(o.getWarehouseName())
                        .trips(trips)
                        .km(round1(trips * kmPerTrip))
                        .build());

                tripsByDay.merge(day, trips, Integer::sum);
            }
        }

        // ── Km thật từ odo (nếu nhân viên kho có chốt) ────────────────────────
        Map<Integer, Double> odoKmByDay = driver != null
                ? odometerKmByDay(driver, ym)
                : Map.of();

        // ── Dựng đủ các ngày của tháng ───────────────────────────────────────
        List<DriverDayDto> days = new ArrayList<>(len);
        double totalKm = 0;
        int totalOrders = 0, activeDays = 0;

        for (int d = 1; d <= len; d++) {
            LocalDate date = LocalDate.of(year, month, d);
            int weekday = date.getDayOfWeek() == DayOfWeek.SUNDAY ? 8
                    : date.getDayOfWeek().getValue() + 1;

            List<DriverOrderDto> orders = ordersByDay.getOrDefault(d, List.of());
            int trips = tripsByDay.getOrDefault(d, 0);

            Double odoKm = odoKmByDay.get(d);
            boolean useOdo = odoKm != null && odoKm > 0;
            double km = useOdo ? odoKm : round1(trips * kmPerTrip);

            if (km > 0) { totalKm += km; activeDays++; }
            totalOrders += orders.size();

            days.add(DriverDayDto.builder()
                    .day(d).weekday(weekday).weekdayLabel(weekdayLabel(weekday))
                    .orderCount(orders.size())
                    .trips(trips)
                    .totalKm(round1(km))
                    .kmSource(useOdo ? "ODOMETER" : "ESTIMATED")
                    .orders(orders)
                    .build());
        }

        return DriverMonthDto.builder()
                .month(month).year(year)
                .driverId(driver != null ? driver.getId() : null)
                .driverName(driver != null ? driver.getName() : user.getFullName())
                .vehicleType(driver != null && driver.getVehicleType() != null
                        ? driver.getVehicleType().name() : null)
                .totalKm(round1(totalKm))
                .totalOrders(totalOrders)
                .activeDays(activeDays)
                .kmPerTrip(kmPerTrip)
                .days(days)
                .build();
    }

    /** Tổng km cả tháng — dùng cho bảng tổng hợp của OWNER. */
    @Transactional(readOnly = true)
    public double totalKmOf(User user, int month, int year) {
        DriverMonthDto m = monthOf(user, month, year);
        return m.getTotalKm() != null ? m.getTotalKm() : 0.0;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // HELPERS
    // ══════════════════════════════════════════════════════════════════════════

    /**
     * Km thật theo odo của từng ngày trong tháng.
     * Tài xế loại BOTH có 2 cặp record (MOTORBIKE + TRUCK) → cộng dồn cả hai.
     */
    private Map<Integer, Double> odometerKmByDay(Driver driver, YearMonth ym) {
        String from = ym.atDay(1).format(ISO_DATE);
        String to = ym.atEndOfMonth().format(ISO_DATE);

        // ngày → loại xe → (START, END)
        Map<Integer, Map<Driver.VehicleType, int[]>> raw = new HashMap<>();

        for (DriverAttendance a : driverAttendanceRepo.findByDateRange(from, to)) {
            if (a.getDriver() == null || !Objects.equals(a.getDriver().getId(), driver.getId())) continue;
            if (a.getOdometer() == null || a.getAttendanceDate() == null) continue;

            int day;
            try {
                day = LocalDate.parse(a.getAttendanceDate(), ISO_DATE).getDayOfMonth();
            } catch (Exception e) {
                continue;
            }

            int[] pair = raw.computeIfAbsent(day, k -> new HashMap<>())
                    .computeIfAbsent(a.getVehicleType(), k -> new int[]{-1, -1});
            if (a.getSessionType() == DriverAttendance.SessionType.START) pair[0] = a.getOdometer();
            else pair[1] = a.getOdometer();
        }

        Map<Integer, Double> out = new HashMap<>();
        raw.forEach((day, byVehicle) -> {
            double km = 0;
            for (int[] pair : byVehicle.values()) {
                if (pair[0] >= 0 && pair[1] >= 0 && pair[1] > pair[0]) km += (pair[1] - pair[0]);
            }
            if (km > 0) out.put(day, km);
        });
        return out;
    }

    /**
     * NGÀY GIAO của đơn — ưu tiên {@code deliveryDatetime} (lịch giao đã hẹn),
     * fallback {@code pendingPaymentAt} (thời điểm tài xế bấm giao xong), cuối
     * cùng mới tới {@code createdAt}.
     */
    private Long deliveryTimestamp(Order o) {
        if (o.getDeliveryDatetime() != null && o.getDeliveryDatetime() > 0) return o.getDeliveryDatetime();
        if (o.getPendingPaymentAt() != null && o.getPendingPaymentAt() > 0) return o.getPendingPaymentAt();
        return o.getCreatedAt();
    }

    /** Số chuyến của tài xế này trên đơn — 0 nếu đơn không phân công cho họ. */
    private int tripsOf(Order o, Driver driver) {
        for (Map<String, Object> d : parseDeliveryInfo(o)) {
            Object id = d.get("driverId");
            Object name = d.get("name");
            boolean hit = (id instanceof Number n && n.longValue() == driver.getId())
                    || (name != null && driver.getName() != null
                    && normalize(String.valueOf(name)).equals(normalize(driver.getName())));
            if (hit) {
                Object t = d.get("trips");
                int trips = t instanceof Number n2 ? n2.intValue() : 1;
                return Math.max(1, trips);
            }
        }
        return 0;
    }

    private List<Map<String, Object>> parseDeliveryInfo(Order order) {
        String json = order.getDeliveryInfoJson();
        if (json == null || json.isBlank()) return List.of();
        try {
            return MAPPER.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String weekdayLabel(int weekday) {
        return switch (weekday) {
            case 2 -> "Hai"; case 3 -> "Ba";  case 4 -> "Tư";
            case 5 -> "Năm"; case 6 -> "Sáu"; case 7 -> "Bảy";
            default -> "CN";
        };
    }

    private static String firstNonBlank(String... vals) {
        for (String v : vals) if (v != null && !v.isBlank()) return v;
        return null;
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }

    private static String normalize(String s) {
        return java.text.Normalizer.normalize(s.trim().toLowerCase(), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replaceAll("\\s+", " ");
    }
}