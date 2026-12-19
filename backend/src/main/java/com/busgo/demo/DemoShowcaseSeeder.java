package com.busgo.demo;

import static com.busgo.common.time.BusGoTime.BUSINESS_ZONE;
import static com.busgo.common.time.BusGoTime.businessTime;
import static com.busgo.common.time.BusGoTime.utc;

import com.busgo.booking.AssistedBookingDtos;
import com.busgo.booking.AssistedBookingService;
import com.busgo.booking.BookingDtos;
import com.busgo.booking.BookingService;
import com.busgo.common.security.CurrentUser;
import com.busgo.fleet.entity.Bus;
import com.busgo.fleet.entity.BusStatus;
import com.busgo.fleet.repository.BusRepository;
import com.busgo.fleet.repository.BusTypeRepository;
import com.busgo.hold.SeatHoldDtos;
import com.busgo.hold.SeatHoldService;
import com.busgo.payment.PaymentTicketService;
import com.busgo.payment.entity.PaymentMethod;
import com.busgo.trip.TripAggregateCreator;
import com.busgo.trip.repository.TripRepository;
import com.busgo.user.entity.RoleCode;
import com.busgo.user.entity.User;
import com.busgo.user.entity.UserRole;
import com.busgo.user.entity.UserStatus;
import com.busgo.user.repository.RoleRepository;
import com.busgo.user.repository.UserRepository;
import com.busgo.user.repository.UserRoleRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Dữ liệu trình diễn bổ sung (chỉ profile demo, chạy SAU DemoDataSeeder).
 *
 * <ul>
 *   <li>Thêm xe và chuyến cho nhiều tuyến hơn (chiều về, Nha Trang, Buôn Ma Thuột, Đà Nẵng ⇄ Huế),
 *       kể cả các chuyến còn lại của <b>hôm nay</b>, từ hôm nay đến hôm nay+3.</li>
 *   <li>Tạo 5 tài khoản khách hàng demo và đặt vé qua đúng nghiệp vụ thật (giữ ghế → đặt vé → thanh toán mô phỏng),
 *       cùng các đơn đặt qua điện thoại của nhà xe (đã thu / chưa thu tiền), để dashboard, báo cáo,
 *       danh sách khách hàng và sơ đồ ghế có số liệu.</li>
 * </ul>
 *
 * Chỉ thêm, không bao giờ xóa/sửa dữ liệu có sẵn. Chuyến đã có bất kỳ booking nào sẽ không được đặt thêm.
 * Mọi lỗi chỉ ghi cảnh báo, không chặn khởi động. Tắt bằng BUSGO_DEMO_SHOWCASE=false.
 */
@Component
@Profile("demo & !prod & !production")
public class DemoShowcaseSeeder {
    public static final String CUSTOMER_PASSWORD = "DemoKhach!2026";
    private static final Logger log = LoggerFactory.getLogger(DemoShowcaseSeeder.class);

    private final BusRepository buses;
    private final BusTypeRepository busTypes;
    private final TripRepository trips;
    private final TripAggregateCreator aggregateCreator;
    private final UserRepository users;
    private final RoleRepository roles;
    private final UserRoleRepository userRoles;
    private final PasswordEncoder passwords;
    private final SeatHoldService holds;
    private final BookingService bookings;
    private final AssistedBookingService assisted;
    private final PaymentTicketService payments;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final boolean enabled;

    public DemoShowcaseSeeder(BusRepository buses, BusTypeRepository busTypes, TripRepository trips,
            TripAggregateCreator aggregateCreator, UserRepository users, RoleRepository roles,
            UserRoleRepository userRoles, PasswordEncoder passwords, SeatHoldService holds,
            BookingService bookings, AssistedBookingService assisted, PaymentTicketService payments,
            JdbcTemplate jdbc, Clock clock, PlatformTransactionManager manager,
            @Value("${busgo.demo.showcase.enabled:true}") boolean enabled) {
        this.buses = buses; this.busTypes = busTypes; this.trips = trips; this.aggregateCreator = aggregateCreator;
        this.users = users; this.roles = roles; this.userRoles = userRoles; this.passwords = passwords;
        this.holds = holds; this.bookings = bookings; this.assisted = assisted; this.payments = payments;
        this.jdbc = jdbc; this.clock = clock; this.enabled = enabled;
        this.tx = new TransactionTemplate(manager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    // ---------------------------------------------------------------- catalogue bổ sung

    private record ExtraBus(String plate, String operatorCode, String busTypeName, String imageUrl) {}
    private record Slot(String operatorCode, String routeName, String plate, LocalTime time, boolean todayOnly) {}
    private record DemoCustomer(String email, String name, String phone) {}
    private record SeededCustomer(CurrentUser user, DemoCustomer info) {}

    private static final String LIMO = "Limousine 22 chỗ";
    private static final String SLEEPER = "Giường nằm 34 chỗ";
    private static final String STANDARD = "Ghế ngồi 40 chỗ";

    private static final List<ExtraBus> EXTRA_BUSES = List.of(
            new ExtraBus("51B-770.04", "DEMO-ANPHU", SLEEPER, "/images/busgo/bus-sleeper.jpg"),
            new ExtraBus("51B-770.05", "DEMO-ANPHU", STANDARD, "/images/busgo/bus-standard.jpg"),
            new ExtraBus("51B-770.06", "DEMO-ANPHU", SLEEPER, "/images/busgo/bus-sleeper.jpg"),
            new ExtraBus("51B-770.07", "DEMO-ANPHU", SLEEPER, "/images/busgo/bus-sleeper.jpg"),
            new ExtraBus("51B-770.08", "DEMO-ANPHU", LIMO, "/images/busgo/bus-limousine.jpg"),
            new ExtraBus("50F-880.03", "DEMO-MINHTHANH", LIMO, "/images/busgo/bus-limousine.jpg"),
            new ExtraBus("50F-880.06", "DEMO-MINHTHANH", LIMO, "/images/busgo/bus-limousine.jpg"),
            new ExtraBus("43B-880.04", "DEMO-MINHTHANH", LIMO, "/images/busgo/bus-limousine.jpg"),
            new ExtraBus("75B-880.05", "DEMO-MINHTHANH", LIMO, "/images/busgo/bus-limousine.jpg"),
            new ExtraBus("47B-660.03", "DEMO-TAYNGUYEN", SLEEPER, "/images/busgo/bus-sleeper.jpg"),
            new ExtraBus("47B-660.04", "DEMO-TAYNGUYEN", SLEEPER, "/images/busgo/bus-sleeper.jpg"),
            new ExtraBus("47B-660.05", "DEMO-TAYNGUYEN", STANDARD, "/images/busgo/bus-standard.jpg"));

    /** Mỗi xe một khung giờ cố định trong ngày, hành trình < 24h nên không chồng lịch giữa các ngày. */
    private static final List<Slot> SLOTS = List.of(
            // Chiều về và tuyến mới
            new Slot("DEMO-ANPHU", "Đà Lạt → TP. Hồ Chí Minh", "51B-770.04", LocalTime.of(7, 0), false),
            new Slot("DEMO-ANPHU", "Đà Lạt → TP. Hồ Chí Minh", "51B-770.05", LocalTime.of(21, 0), false),
            new Slot("DEMO-ANPHU", "TP. Hồ Chí Minh → Nha Trang", "51B-770.06", LocalTime.of(20, 0), false),
            new Slot("DEMO-ANPHU", "Nha Trang → TP. Hồ Chí Minh", "51B-770.07", LocalTime.of(19, 0), false),
            new Slot("DEMO-ANPHU", "TP. Hồ Chí Minh → Đà Lạt", "51B-770.08", LocalTime.of(16, 0), false),
            new Slot("DEMO-MINHTHANH", "Đà Lạt → TP. Hồ Chí Minh", "50F-880.03", LocalTime.of(10, 0), false),
            new Slot("DEMO-MINHTHANH", "TP. Hồ Chí Minh → Đà Lạt", "50F-880.06", LocalTime.of(11, 0), false),
            new Slot("DEMO-MINHTHANH", "Đà Nẵng → Huế", "43B-880.04", LocalTime.of(8, 0), false),
            new Slot("DEMO-MINHTHANH", "Huế → Đà Nẵng", "75B-880.05", LocalTime.of(15, 0), false),
            new Slot("DEMO-TAYNGUYEN", "TP. Hồ Chí Minh → Buôn Ma Thuột", "47B-660.03", LocalTime.of(21, 30), false),
            new Slot("DEMO-TAYNGUYEN", "Buôn Ma Thuột → TP. Hồ Chí Minh", "47B-660.04", LocalTime.of(20, 30), false),
            new Slot("DEMO-TAYNGUYEN", "Đà Lạt → TP. Hồ Chí Minh", "47B-660.05", LocalTime.of(12, 0), false),
            // Các khung giờ gốc của DemoDataSeeder, chỉ bổ sung cho HÔM NAY (seeder gốc bắt đầu từ ngày mai)
            new Slot("DEMO-ANPHU", "TP. Hồ Chí Minh → Đà Lạt", "51B-770.01", LocalTime.of(6, 30), true),
            new Slot("DEMO-MINHTHANH", "TP. Hồ Chí Minh → Đà Lạt", "50F-880.01", LocalTime.of(8, 0), true),
            new Slot("DEMO-TAYNGUYEN", "TP. Hồ Chí Minh → Đà Lạt", "47B-660.01", LocalTime.of(9, 30), true),
            new Slot("DEMO-ANPHU", "TP. Hồ Chí Minh → Đà Lạt", "51B-770.02", LocalTime.of(13, 0), true),
            new Slot("DEMO-MINHTHANH", "TP. Hồ Chí Minh → Đà Lạt", "50F-880.02", LocalTime.of(18, 30), true),
            new Slot("DEMO-TAYNGUYEN", "TP. Hồ Chí Minh → Đà Lạt", "47B-660.02", LocalTime.of(22, 0), true));

    private static final List<DemoCustomer> CUSTOMERS = List.of(
            new DemoCustomer("khachhang1@busgo-demo.example", "Nguyễn Thu Hà", "0912000101"),
            new DemoCustomer("khachhang2@busgo-demo.example", "Trần Minh Quân", "0912000102"),
            new DemoCustomer("khachhang3@busgo-demo.example", "Lê Hoàng Yến", "0912000103"),
            new DemoCustomer("khachhang4@busgo-demo.example", "Phạm Gia Bảo", "0912000104"),
            new DemoCustomer("khachhang5@busgo-demo.example", "Võ Ngọc Trâm", "0912000105"));

    /** Hành khách gọi điện đặt vé tại nhà xe (không có tài khoản). */
    private static final String[][] PHONE_PASSENGERS = {
            {"Đặng Văn Hùng", "0903100201"}, {"Bùi Thị Lan", "0903100202"}, {"Hồ Quốc Việt", "0903100203"},
            {"Ngô Thanh Tâm", "0903100204"}, {"Dương Mỹ Linh", "0903100205"}, {"Lý Minh Khoa", "0903100206"},
            {"Huỳnh Kim Ngân", "0903100207"}, {"Phan Đức Thịnh", "0903100208"}, {"Vũ Thị Hồng", "0903100209"},
            {"Trịnh Công Sơn", "0903100210"}, {"Mai Phương Thảo", "0903100211"}, {"Đỗ Anh Tuấn", "0903100212"},
            {"Châu Ngọc Hân", "0903100213"}, {"Tạ Quang Huy", "0903100214"}, {"La Bích Ngọc", "0903100215"},
            {"Kiều Minh Trí", "0903100216"}, {"Tôn Nữ Diệu", "0903100217"}, {"Quách Thế Vinh", "0903100218"}};

    // ---------------------------------------------------------------- entry point

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (!enabled) { log.info("Demo showcase disabled (busgo.demo.showcase.enabled=false)."); return; }
        try {
            int newBuses = seedBuses();
            int[] tripStats = seedTrips();
            List<SeededCustomer> customers = seedCustomers();
            int[] bookingStats = seedBookings(customers);
            log.info("BusGo demo showcase: {} xe mới, {} chuyến mới ({} đã có, {} bỏ qua), {} booking mới ({} đã thanh toán) trên {} chuyến. Khách demo: khachhang1..5@busgo-demo.example / {}",
                    newBuses, tripStats[0], tripStats[1], tripStats[2], bookingStats[0], bookingStats[1], bookingStats[2], CUSTOMER_PASSWORD);
        } catch (RuntimeException e) {
            log.warn("BusGo demo showcase stopped early; existing data preserved. Cause: {}", e.toString());
        }
    }

    // ---------------------------------------------------------------- buses

    private int seedBuses() {
        int created = 0;
        for (ExtraBus spec : EXTRA_BUSES) {
            Boolean made = tx.execute(status -> {
                if (buses.findByLicensePlateIgnoreCase(spec.plate()).isPresent()) return false;
                Long operatorId = operatorId(spec.operatorCode());
                var type = busTypes.findFirstByName(spec.busTypeName()).orElse(null);
                if (operatorId == null || type == null) return false;
                Bus bus = new Bus();
                bus.setLicensePlate(spec.plate());
                bus.setOperator(jdbcOperatorRef(operatorId));
                bus.setBusType(type);
                bus.setImageUrl(spec.imageUrl());
                bus.setStatus(BusStatus.AVAILABLE);
                buses.saveAndFlush(bus);
                return true;
            });
            if (Boolean.TRUE.equals(made)) created++;
        }
        return created;
    }

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    private com.busgo.operator.entity.TransportOperator jdbcOperatorRef(Long id) {
        return entityManager.getReference(com.busgo.operator.entity.TransportOperator.class, id);
    }

    // ---------------------------------------------------------------- trips

    private int[] seedTrips() {
        int created = 0, reused = 0, skipped = 0;
        LocalDate today = LocalDate.now(clock.withZone(BUSINESS_ZONE));
        LocalDateTime earliest = utc(clock.instant()).plusMinutes(45);
        for (int day = 0; day <= 3; day++) {
            for (Slot slot : SLOTS) {
                if (slot.todayOnly() && day > 0) continue;
                LocalDateTime departure = businessTime(today.plusDays(day), slot.time());
                if (!departure.isAfter(earliest)) continue;
                final int d = day;
                try {
                    String result = tx.execute(status -> createTrip(slot, departure));
                    switch (result == null ? "SKIP" : result) {
                        case "CREATED" -> created++;
                        case "REUSED" -> reused++;
                        default -> skipped++;
                    }
                } catch (RuntimeException e) {
                    skipped++;
                    log.warn("Demo showcase skipped trip {} {} day+{}: {}", slot.plate(), slot.routeName(), d, e.getMessage());
                }
            }
        }
        return new int[] {created, reused, skipped};
    }

    private String createTrip(Slot slot, LocalDateTime departure) {
        var rows = jdbc.queryForList("""
                SELECT orr.id AS orid, o.id AS opid, r.estimated_duration_min AS dur
                FROM operator_routes orr
                JOIN transport_operators o ON o.id=orr.operator_id
                JOIN routes r ON r.id=orr.route_id
                WHERE o.code=? AND r.name=? AND o.status='ACTIVE' AND orr.status='ACTIVE' AND r.status='ACTIVE'
                """, slot.operatorCode(), slot.routeName());
        if (rows.size() != 1) return "SKIP";
        long operatorRouteId = ((Number) rows.get(0).get("orid")).longValue();
        long operatorId = ((Number) rows.get(0).get("opid")).longValue();
        int duration = ((Number) rows.get(0).get("dur")).intValue();
        Bus bus = buses.findByLicensePlateIgnoreCase(slot.plate()).orElse(null);
        if (bus == null || !bus.getOperator().getId().equals(operatorId) || bus.getStatus() != BusStatus.AVAILABLE
                || bus.getDeletedAt() != null) return "SKIP";
        if (trips.findByOperatorRouteIdAndBusIdAndDepartureTime(operatorRouteId, bus.getId(), departure).isPresent())
            return "REUSED";
        buses.findOwnedByIdForUpdate(bus.getId(), operatorId).orElseThrow();
        if (trips.hasScheduleConflict(bus.getId(), departure, departure.plusMinutes(duration))) return "SKIP";
        aggregateCreator.create(operatorId, operatorRouteId, bus.getId(), departure);
        return "CREATED";
    }

    // ---------------------------------------------------------------- customers

    private List<SeededCustomer> seedCustomers() {
        List<SeededCustomer> result = new ArrayList<>();
        for (DemoCustomer c : CUSTOMERS) {
            Long id = tx.execute(status -> {
                User existing = users.findByEmail(c.email()).orElse(null);
                if (existing != null) {
                    // Chỉ dùng lại đúng tài khoản khách hàng đang hoạt động; không sửa mật khẩu/trạng thái.
                    var codes = userRoles.findRoleCodesByUserId(existing.getId());
                    return existing.getStatus() == UserStatus.ACTIVE && existing.getDeletedAt() == null
                            && codes.equals(List.of(RoleCode.CUSTOMER)) ? existing.getId() : null;
                }
                var role = roles.findByCode(RoleCode.CUSTOMER).orElseThrow();
                User user = new User();
                user.setEmail(c.email()); user.setFullName(c.name()); user.setPhone(c.phone());
                user.setPasswordHash(passwords.encode(CUSTOMER_PASSWORD)); user.setStatus(UserStatus.ACTIVE);
                users.saveAndFlush(user);
                userRoles.saveAndFlush(new UserRole(user, role));
                return user.getId();
            });
            if (id != null) result.add(new SeededCustomer(new CurrentUser(id, List.of(RoleCode.CUSTOMER)), c));
        }
        return result;
    }

    private CurrentUser operatorAdmin(String email) {
        User user = users.findByEmail(email).orElse(null);
        if (user == null || user.getStatus() != UserStatus.ACTIVE) return null;
        return new CurrentUser(user.getId(), List.of(RoleCode.OPERATOR_ADMIN));
    }

    // ---------------------------------------------------------------- bookings

    private int[] seedBookings(List<SeededCustomer> customers) {
        Map<String, CurrentUser> admins = new java.util.HashMap<>();
        CurrentUser anphu = operatorAdmin(DemoDataSeeder.OPERATOR_ADMIN_EMAIL);
        CurrentUser minhthanh = operatorAdmin(DemoDataSeeder.SECONDARY_ADMIN_EMAIL);
        if (anphu != null) admins.put("DEMO-ANPHU", anphu);
        if (minhthanh != null) admins.put("DEMO-MINHTHANH", minhthanh);

        LocalDate today = LocalDate.now(clock.withZone(BUSINESS_ZONE));
        LocalDateTime from = utc(clock.instant()).plusMinutes(30);
        LocalDateTime to = businessTime(today.plusDays(3), LocalTime.MIDNIGHT);
        LocalDateTime tomorrowEnd = businessTime(today.plusDays(2), LocalTime.MIDNIGHT);

        var candidates = jdbc.queryForList("""
                SELECT t.id, t.departure_time, o.code, r.origin_location_id AS o_loc, r.destination_location_id AS d_loc
                FROM trips t
                JOIN operator_routes orr ON orr.id=t.operator_route_id
                JOIN transport_operators o ON o.id=orr.operator_id
                JOIN routes r ON r.id=orr.route_id
                WHERE o.code IN ('DEMO-ANPHU','DEMO-MINHTHANH','DEMO-TAYNGUYEN') AND o.status='ACTIVE'
                  AND t.status='SCHEDULED' AND t.departure_time>? AND t.departure_time<?
                  AND NOT EXISTS (SELECT 1 FROM bookings b WHERE b.trip_id=t.id)
                ORDER BY t.departure_time, t.id
                """, com.busgo.common.time.JpaJdbcTime.parameter(from), com.busgo.common.time.JpaJdbcTime.parameter(to));

        int made = 0, paid = 0, touchedTrips = 0, phoneIndex = 0, customerIndex = 0;
        for (var row : candidates) {
            long tripId = ((Number) row.get("id")).longValue();
            String operator = (String) row.get("code");
            long pickup = ((Number) row.get("o_loc")).longValue();
            long dropoff = ((Number) row.get("d_loc")).longValue();
            LocalDateTime departure = toLocal(row.get("departure_time"));
            boolean soon = departure.isBefore(tomorrowEnd);
            Random random = new Random(tripId * 7919L);
            int target = soon ? 3 + random.nextInt(4) : 1 + random.nextInt(2);
            int madeHere = 0;
            for (int i = 0; i < target; i++) {
                List<Long> free = jdbc.queryForList("""
                        SELECT s.id FROM trip_seats s WHERE s.trip_id=?
                          AND NOT EXISTS (SELECT 1 FROM trip_seat_segment_inventory i
                                          WHERE i.trip_seat_id=s.id AND i.status<>'AVAILABLE')
                        ORDER BY s.floor_no, s.row_no, s.column_no
                        """, Long.class, tripId);
                if (free.size() <= 6) break; // luôn chừa ghế trống để demo đặt vé trực tiếp
                int seatsWanted = 1 + random.nextInt(3);
                int start = random.nextInt(free.size() - seatsWanted);
                List<Long> seats = new ArrayList<>(free.subList(start, start + seatsWanted));

                CurrentUser admin = admins.get(operator);
                boolean phone = admin != null && (i % 2 == 1 || customers.isEmpty());
                try {
                    Boolean wasPaid;
                    if (phone) {
                        String[] p = PHONE_PASSENGERS[phoneIndex++ % PHONE_PASSENGERS.length];
                        int mode = random.nextInt(3); // 0: trả khi lên xe (chưa thu), 1: đã thu tại quầy, 2: chuyển khoản QR
                        wasPaid = asUser(admin, () -> tx.execute(status -> {
                            PaymentMethod method = mode == 2 ? PaymentMethod.QR_TRANSFER : PaymentMethod.PAY_ON_BOARD;
                            var booking = assisted.create(admin, new AssistedBookingDtos.CreateRequest(tripId, pickup, dropoff,
                                    seats, p[0], p[1], null, method));
                            if (mode == 0) return false;
                            assisted.record(admin, booking.bookingId(), new AssistedBookingDtos.RecordPayment(method,
                                    mode == 1 ? "Demo: thu tiền mặt tại quầy" : "Demo: đã nhận chuyển khoản"));
                            return true;
                        }));
                    } else {
                        if (customers.isEmpty()) break;
                        SeededCustomer picked = customers.get(customerIndex++ % customers.size());
                        CurrentUser customer = picked.user();
                        DemoCustomer info = picked.info();
                        wasPaid = asUser(customer, () -> tx.execute(status -> {
                            var hold = holds.create(customer, new SeatHoldDtos.CreateSeatHoldRequest(tripId, pickup, dropoff, seats));
                            var booking = bookings.create(customer, new BookingDtos.CreateBookingRequest(hold.holdToken(),
                                    info.name(), info.phone(), info.email(), null));
                            payments.confirm(customer, booking.bookingId());
                            return true;
                        }));
                    }
                    made++; madeHere++;
                    if (Boolean.TRUE.equals(wasPaid)) paid++;
                } catch (RuntimeException e) {
                    log.warn("Demo showcase skipped a booking on trip {}: {}", tripId, e.getMessage());
                }
            }
            if (madeHere > 0) touchedTrips++;
        }
        return new int[] {made, paid, touchedTrips};
    }

    /** Các service nghiệp vụ đọc người thao tác từ SecurityContext (audit/phân quyền) như khi gọi qua API. */
    private static <T> T asUser(CurrentUser user, java.util.function.Supplier<T> action) {
        var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                user, null, user.authorities()));
        org.springframework.security.core.context.SecurityContextHolder.setContext(context);
        try { return action.get(); }
        finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
    }

    private static LocalDateTime toLocal(Object value) {
        if (value instanceof LocalDateTime l) return l;
        if (value instanceof java.sql.Timestamp t) return t.toLocalDateTime();
        return LocalDateTime.parse(value.toString().replace(' ', 'T'));
    }

    private Long operatorId(String code) {
        var ids = jdbc.queryForList("SELECT id FROM transport_operators WHERE code=?", Long.class, code);
        return ids.size() == 1 ? ids.get(0) : null;
    }
}
