package com.alpenstein.server.entity;

import com.alpenstein.server.enumtype.PayrollDepartment;
import com.alpenstein.server.enumtype.Role;
import com.alpenstein.server.utils.SeniorityCalculator;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.*;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "_user")
public class User implements UserDetails {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public long id;

  private String username;
  private String fullName;
  private String password;
  private String email;
  private String phoneNumber;
  private long timeCreate;
  private boolean isLockAccount;

  // ══════════════════════════════════════════════════════════════════════════
  // SOFT DELETE
  // ══════════════════════════════════════════════════════════════════════════
  /**
   * ĐÃ XOÁ MỀM.
   *
   * <p>Khi xoá 1 nhân viên:
   * <ul>
   *   <li>{@code deleted = true} và {@code isLockAccount = true} → không đăng nhập được,
   *       và bị loại khỏi mọi truy vấn thông báo (đều lọc {@code isLockAccount = false}).</li>
   *   <li>Các trường UNIQUE ({@code username}, {@code email}, {@code phoneNumber}) được
   *       ĐỔI TÊN thành dạng {@code SOFT_DELETED_{id}_{giá trị cũ}} → có thể tạo lại
   *       nhân viên mới với đúng username/email/SĐT cũ.</li>
   *   <li>Giá trị gốc được giữ lại ở {@code originalUsername/Email/PhoneNumber} để tra cứu.</li>
   * </ul>
   *
   * <p>KHÔNG xoá cứng vì user còn được tham chiếu ở đơn hàng, phiếu kho, log… →
   * xoá cứng sẽ vỡ khoá ngoại và mất lịch sử.
   */
  @Column(name = "deleted", nullable = false)
  @Builder.Default
  private boolean deleted = false;

  @Column(name = "deleted_at")
  private Long deletedAt;

  /** Tên người thực hiện xoá (snapshot) */
  @Column(name = "deleted_by", length = 150)
  private String deletedBy;

  /** Giá trị GỐC trước khi bị gắn tiền tố SOFT_DELETED_ */
  @Column(name = "original_username", length = 150)
  private String originalUsername;

  @Column(name = "original_email", length = 190)
  private String originalEmail;

  @Column(name = "original_phone_number", length = 40)
  private String originalPhoneNumber;

  /** Tiền tố gắn vào các field unique khi xoá mềm. */
  public static final String SOFT_DELETED_PREFIX = "SOFT_DELETED_";

  private boolean mfaEnabled;
  private String secret;

  /** Bộ phận (VD: Kinh doanh, Kế toán, …) */
  private String department;

  /** Phòng ban (VD: Phòng Kinh doanh 1, Phòng Kế toán tổng hợp, …) */
  private String division;

  /** Chức vụ / vị trí công việc */
  private String position;

  /**
   * NGÀY VÀO LÀM VIỆC (epoch millis, mốc 00:00 theo giờ VN) — căn cứ tính THÂM NIÊN.
   *
   * <p>Do SUPER_ACCOUNTANT/HR nhập ở modal "Bộ phận / Chức vụ". Thâm niên (số năm
   * TRÒN) được chốt lại mỗi khi OWNER bấm "Hoàn tất" phiếu lương của tháng, và
   * quyết định mức phụ cấp thâm niên — xem
   * {@link SeniorityCalculator}.
   *
   * <p><b>CỐ Ý ĐỂ NULLABLE.</b> Nhân viên cũ chưa ai nhập ngày vào làm; null được
   * hiểu là "chưa khai báo" ⇒ thâm niên 0 năm ⇒ phụ cấp 0đ, thay vì đoán bừa một
   * ngày rồi trả phụ cấp sai.
   */
  @Column(name = "work_start_date")
  private Long workStartDate;

  @Enumerated(EnumType.STRING)
  private Role role;

  @ElementCollection(fetch = FetchType.EAGER)
  @CollectionTable(name = "_user_roles", joinColumns = @JoinColumn(name = "user_id"))
  @Enumerated(EnumType.STRING)
  @Column(name = "role")
  @Builder.Default
  private Set<Role> roles = new HashSet<>();

  // ══════════════════════════════════════════════════════════════════════════
  // ROLE NHẬN LƯƠNG
  // ══════════════════════════════════════════════════════════════════════════
  /**
   * ROLE DÙNG ĐỂ TÍNH LƯƠNG — role "chính thức" của nhân viên.
   *
   * <p>Một người có thể KIÊM nhiều role nhưng chỉ nhận lương theo MỘT role.
   * Ví dụ Trần Mộng Thuỳ có {@code SELLER} + {@code WAREHOUSE} (quản lý 2 kho)
   * nhưng lương chính nhận từ {@code SELLER} → {@code payrollRole = SELLER}.
   *
   * <p>Bỏ trống thì hệ thống TỰ SUY RA theo thứ tự ưu tiên khai báo trong
   * {@link PayrollDepartment}:
   * FACTORY_* → ACCOUNTANT → SELLER → WAREHOUSE → DRIVER.
   *
   * <p>Migration đã set sẵn {@code payroll_role = role} cho toàn bộ nhân viên
   * hiện có, sau đó nâng lên theo role phụ trong bảng {@code _user_roles}.
   */
  @Enumerated(EnumType.STRING)
  @Column(name = "payroll_role", length = 40)
  private Role payrollRole;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "warehouse_id")
  private Warehouse warehouse;

  @ManyToMany(fetch = FetchType.EAGER)
  @JoinTable(
          name = "_user_warehouses",
          joinColumns = @JoinColumn(name = "user_id"),
          inverseJoinColumns = @JoinColumn(name = "warehouse_id")
  )
  @Builder.Default
  private Set<Warehouse> userWarehouses = new HashSet<>();

  public Set<Warehouse> getAllWarehouses() {
    if (userWarehouses != null && !userWarehouses.isEmpty()) return userWarehouses;
    if (warehouse != null) return new HashSet<>(Set.of(warehouse));
    return new HashSet<>();
  }

  @OneToMany(mappedBy = "user")
  private List<Token> tokens;

  public Set<Role> getAllRoles() {
    Set<Role> all = new HashSet<>(roles != null ? roles : Collections.emptySet());
    if (role != null) all.add(role);
    return all;
  }

  public boolean hasMultipleRoles() {
    return getAllRoles().size() > 1;
  }

  @Override
  public Collection<? extends GrantedAuthority> getAuthorities() {
    return role != null ? role.getAuthorities() : Collections.emptyList();
  }

  @Override public String getPassword() { return password; }
  @Override public String getUsername() { return username; }
  @Override public boolean isAccountNonExpired() { return true; }
  @Override public boolean isAccountNonLocked() { return true; }
  @Override public boolean isCredentialsNonExpired() { return true; }
  @Override public boolean isEnabled() { return true; }
}