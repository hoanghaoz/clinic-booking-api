<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/logo-dark.svg">
  <img src="docs/assets/logo-light.svg" alt="Clinic Booking" height="96">
</picture>

# clinic-booking-api

Backend cho hệ thống đặt lịch khám bệnh và dịch vụ y tế của chuỗi phòng khám nhiều chi nhánh.

[![CI](https://github.com/hoanghaoz/clinic-booking-api/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/hoanghaoz/clinic-booking-api/actions/workflows/ci.yml)

[Chạy local](#chạy-local-từng-bước) · [Module](#bảng-module) · [Luồng nghiệp vụ](#luồng-nghiệp-vụ-chính) · [Quy ước API](docs/conventions/api-conventions.md)

</div>

Hệ thống lo trọn một lượt khám: bệnh nhân tìm giờ trống và đặt lịch, trả cọc nếu có, quầy tiếp nhận
bằng mã QR, bác sĩ khám và chỉ định, rồi quyết toán, xuất hóa đơn và trả kết quả. Mô tả nghiệp vụ đầy
đủ ở [`docs/de-tai.md`](docs/de-tai.md). Frontend ReactJS nằm ở **repo riêng**.

## Tech stack

<table>
  <tr>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/java/java-original.svg" width="40" height="40" alt="Java 25"><br><b>Java 25</b><br><sub>Ngôn ngữ</sub></td>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/spring/spring-original.svg" width="40" height="40" alt="Spring Boot 4.1"><br><b>Spring Boot 4.1</b><br><sub>Web, Security, AMQP, Mail</sub></td>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/spring/spring-original.svg" width="40" height="40" alt="Spring AI 2.0"><br><b>Spring AI 2.0</b><br><sub>Trợ lý đặt lịch</sub></td>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/hibernate/hibernate-original.svg" width="40" height="40" alt="Hibernate / JPA"><br><b>Hibernate / JPA</b><br><sub>ORM</sub></td>
    <td align="center" width="140"><img src="https://cdn.simpleicons.org/gradle/1BA8CB" width="40" height="40" alt="Gradle"><br><b>Gradle</b><br><sub>Build, Kotlin DSL</sub></td>
  </tr>
  <tr>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/postgresql/postgresql-original.svg" width="40" height="40" alt="PostgreSQL 17"><br><b>PostgreSQL 17</b><br><sub>Database</sub></td>
    <td align="center" width="140"><img src="https://cdn.simpleicons.org/flyway/CC0200" width="40" height="40" alt="Flyway"><br><b>Flyway</b><br><sub>Migration</sub></td>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/rabbitmq/rabbitmq-original.svg" width="40" height="40" alt="RabbitMQ 4.4"><br><b>RabbitMQ 4.4</b><br><sub>Gửi thông báo qua outbox</sub></td>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/swagger/swagger-original.svg" width="40" height="40" alt="OpenAPI / Swagger"><br><b>OpenAPI / Swagger</b><br><sub>Tài liệu API</sub></td>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/junit/junit-original.svg" width="40" height="40" alt="JUnit"><br><b>JUnit</b><br><sub>Kèm Testcontainers</sub></td>
  </tr>
  <tr>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/docker/docker-original.svg" width="40" height="40" alt="Docker"><br><b>Docker</b><br><sub>Hạ tầng local</sub></td>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/githubactions/githubactions-original.svg" width="40" height="40" alt="GitHub Actions"><br><b>GitHub Actions</b><br><sub>CI</sub></td>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/prometheus/prometheus-original.svg" width="40" height="40" alt="Prometheus"><br><b>Prometheus</b><br><sub>Metrics, cảnh báo</sub></td>
    <td align="center" width="140"><img src="https://cdn.jsdelivr.net/gh/devicons/devicon@v2.17.0/icons/grafana/grafana-original.svg" width="40" height="40" alt="Grafana"><br><b>Grafana</b><br><sub>Xem metrics</sub></td>
    <td align="center" width="140"><img src="https://cdn.simpleicons.org/jsonwebtokens/D63AFF" width="40" height="40" alt="JWT"><br><b>JWT</b><br><sub>Đăng nhập, phân quyền</sub></td>
  </tr>
</table>

Kiến trúc là Modular Monolith, package-by-feature phẳng (xem
[Kiến trúc & quy tắc module](#kiến-trúc--quy-tắc-module)).

## Tài liệu nên đọc

| Tài liệu | Khi nào cần |
|---|---|
| [Quy ước API](docs/conventions/api-conventions.md) | **Bắt buộc đọc** trước khi viết endpoint đầu tiên: dạng response, phân trang, lọc, sắp xếp, mã lỗi |
| [Quy ước migration](docs/conventions/database-migrations.md) | Trước khi đổi entity hoặc schema |
| [Sequence diagram](docs/sequence-diagrams.md) | Muốn hiểu luồng đặt lịch và khám bệnh theo code |
| [Nhật ký quyết định](docs/setup/DECISIONS.md) | Muốn biết vì sao chọn cách làm hiện tại |
| [Java cho dev NestJS](docs/JAVA_FOR_NESTJS_DEVS.md) | Mới học Java/Spring, đã quen C#/NestJS |

## Mục lục

- [Tech stack](#tech-stack)
- [Tài liệu nên đọc](#tài-liệu-nên-đọc)
- [Chạy local từng bước](#chạy-local-từng-bước)
- [Danh sách lệnh hay dùng](#danh-sách-lệnh-hay-dùng)
- [Kiến trúc & quy tắc module](#kiến-trúc--quy-tắc-module)
- [Bảng module](#bảng-module)
- [Luồng nghiệp vụ chính](#luồng-nghiệp-vụ-chính)
- [Cách thêm 1 module mới](#cách-thêm-1-module-mới)
- [Quy ước API (tóm tắt)](#quy-ước-api-tóm-tắt)
- [Commit & branch convention](#commit--branch-convention)
- [Git hooks (Lefthook)](#git-hooks-lefthook)
- [Bảo mật](#bảo-mật)
- [FE generate TypeScript type từ OpenAPI](#fe-generate-typescript-type-từ-openapi)
- [Xử lý sự cố thường gặp](#xử-lý-sự-cố-thường-gặp)
- [Cài đặt IntelliJ IDEA](#cài-đặt-intellij-idea)
- [Bật branch protection cho main (làm tay trên GitHub)](#bật-branch-protection-cho-main-làm-tay-trên-github)
- [Quyết định còn mở](#quyết-định-còn-mở)

## Chạy local từng bước

1. **Cài công cụ cần có trên máy** (không có sẵn trong repo, phải tự cài):
   - JDK **25** (LTS) — kiểm tra bằng `java -version`.
   - Docker + Docker Compose — kiểm tra bằng `docker --version` và `docker compose version`.
   - (Khuyến nghị) Node.js/npm — chỉ dùng để cài Git hooks (Lefthook), KHÔNG dùng để chạy
     backend. Kiểm tra bằng `npm -v`. Không có cũng không sao, xem
     [Git hooks (Lefthook)](#git-hooks-lefthook).
   - KHÔNG cần cài Gradle — dùng `./gradlew` (Gradle Wrapper) đi kèm repo.

2. **Tạo file `.env`** (không bắt buộc nếu dùng giá trị mặc định):
   ```bash
   cp .env.example .env
   ```
   > ⚠️ `.env` **chỉ được `docker compose` đọc** (để đặt cổng/mật khẩu cho Postgres), còn
   > `./gradlew bootRun` **KHÔNG tự đọc** file này. Nếu bạn đổi giá trị trong `.env` (vd. `DB_PORT`),
   > phải đưa cùng giá trị đó cho app: `export DB_PORT=5433` trước khi `bootRun`, hoặc đặt
   > Environment variables trong Run Configuration của IntelliJ.

3. **Bật Postgres + Mailpit + RabbitMQ:**
   ```bash
   make stack
   ```
   - Postgres: `localhost:5432` (user/pass mặc định: `clinic`/`clinic`, DB `clinic_booking`).
   - Mailpit Web UI (xem email "đã gửi"): http://localhost:8025
     Muốn gửi email thật thì đặt `MAIL_SMTP_AUTH`, `MAIL_SMTP_STARTTLS` và các biến `MAIL_*` như
     ghi trong `.env.example`.
   - RabbitMQ: AMQP `localhost:5672`, Web UI http://localhost:15672 (`clinic`/`clinic`). Thông
     báo xác nhận lịch đi qua RabbitMQ (xem
     [sơ đồ outbox](docs/sequence-diagrams.md#5-gửi-thông-báo-xác-nhận-qua-outbox)).
   - Target chỉ bật 3 service hạ tầng, không build hoặc chạy container `clinic-api`.
   - Nếu không dùng Make, phải nêu tên 3 service: `docker compose up -d` không kèm tên còn build và chạy thêm container
     `clinic-api` ở cổng 8080, trùng với `./gradlew bootRun`.
   - Cổng 5432 đã bị chiếm (vd. máy đang có Postgres khác)? Xem
     [Xử lý sự cố thường gặp](#xử-lý-sự-cố-thường-gặp).

4. **(Tuỳ chọn) Làm mới dữ liệu demo local:**
   Dừng `./gradlew bootRun` trước nếu ứng dụng đang chạy.
   ```bash
   make clean-demo CONFIRM=1
   ```
   Lệnh này xoá dữ liệu nghiệp vụ hiện có trong database Docker Compose rồi chạy lại seed demo.
   Tài khoản, hồ sơ bác sĩ, hồ sơ nhân viên và ca khám chuẩn được giữ; token đăng nhập bị thu hồi,
   phân công nhân viên vào cơ sở bị xoá và cần cấu hình lại. **Chỉ dùng với database local**;
   không chạy trên database dùng chung hoặc production. Lệnh không xoá Docker volume.

5. **Build & chạy app:**
   ```bash
   export JWT_SECRET="$(openssl rand -base64 48)"
   ./gradlew bootRun
   ```
   Profile `dev` bật JWT sẵn nên thiếu `JWT_SECRET` (tối thiểu 32 byte) thì app dừng ngay lúc khởi
   động. Giữ nguyên giá trị này giữa các lần chạy, đổi secret thì access token cũ hết hiệu lực.
   Có thể tắt bằng `JWT_ENABLED=false`, nhưng khi đó không có API đăng nhập, còn các API đặt lịch,
   danh sách chờ, doanh nghiệp, báo cáo, thanh toán, thông báo và trợ lý vẫn trả `401`.

   Lần đầu chạy sẽ tự tải Gradle distribution + toàn bộ dependency (có thể mất vài phút tuỳ
   mạng). Flyway tự chạy migration khi app khởi động (xem log `Successfully applied N
   migration`). Git hooks KHÔNG cài ở bước này — chúng chỉ được cài bởi `./gradlew build`
   hoặc `npx lefthook install` (xem [Git hooks (Lefthook)](#git-hooks-lefthook)).

6. **Kiểm tra:**
   - Health check: http://localhost:9091/actuator/health → JSON có `"status":"UP"`
   - Swagger UI: http://localhost:8080/swagger-ui.html
   - OpenAPI spec (JSON): http://localhost:8080/v3/api-docs
   - Thử API mẫu: `curl "http://localhost:8080/api/v1/specialties?page=1&size=10&sort=-createdAt"`
     → `{"data": [...], "meta": {"page":1,"size":10,"totalElements":0,"totalPages":0}}`

## Danh sách lệnh hay dùng

| Lệnh | Mục đích |
|---|---|
| `./gradlew bootRun` | Chạy app (profile mặc định: `dev`), dùng Postgres của `docker compose` |
| `./gradlew bootTestRun` | Chạy app với Postgres tự khởi bằng Testcontainers (cần Docker, KHÔNG cần `docker compose up`, không đụng cổng 5432) |
| `./gradlew build` | Build đầy đủ: compile + unit test + package jar, rồi cài Git hooks (cần `npm`) |
| `./gradlew test` | Chỉ chạy unit test (nhanh, KHÔNG cần Docker) |
| `./gradlew integrationTest` | Chạy integration test (Testcontainers, CẦN Docker đang chạy) |
| `./gradlew spotlessApply` | Tự động format code theo google-java-format |
| `./gradlew spotlessCheck` | Kiểm tra format mà không tự sửa (dùng trong CI) |
| `./gradlew checkstyleMain checkstyleTest` | Xem cảnh báo style (không fail build) |
| `./gradlew jacocoTestReport` | Sinh report coverage tại `build/reports/jacoco/test/html` |
| `./gradlew installGitHooks` | Cài lại Git hooks bằng tay nếu cần |
| `make stack` | Bật Postgres + Mailpit + RabbitMQ cho local dev, không chạy `clinic-api` |
| `make clean-demo CONFIRM=1` | Xoá dữ liệu nghiệp vụ local và seed lại, giữ tài khoản/bác sĩ/nhân viên |
| `docker compose up -d postgres mailpit message-queue` | Bật Postgres + Mailpit + RabbitMQ (hạ tầng cho `bootRun`) |
| `docker compose down` | Tắt các container (giữ lại data, xem `-v` để xoá luôn data) |
| `scripts/db/generate-ddl.sh` | Sinh DDL nháp từ entity ra `build/schema/generated-ddl.sql` (cần Docker, không đụng DB dev) — xem [quy ước migration](docs/conventions/database-migrations.md) |
| `scripts/db/verify-migrations.sh` | Chạy toàn bộ migration trên DB trống + kiểm tra entity khớp schema — chạy trước khi mở PR có đổi entity/migration |

## Kiến trúc & quy tắc module

Modular Monolith — mỗi nghiệp vụ lớn là 1 package Java top-level dưới `com.se100.clinic`,
bên trong PHẲNG (không chia sub-package theo layer kiểu `controller/`, `service/`,
`repository/`):

```
com.se100.clinic
├── appointment/
│   ├── AppointmentBookingController.java ← package-private
│   ├── AppointmentBookingService.java    ← PUBLIC (API duy nhất cho module khác gọi)
│   ├── AppointmentRepository.java        ← package-private
│   ├── Appointment.java                  ← entity, package-private
│   ├── BookingDtos.java                  ← record DTO, public nếu module khác cần
│   └── AppointmentCancelled.java         ← domain event, public
├── doctor/    ← MODULE MẪU, xem chi tiết bên dưới
├── shared/    ← ApiResult/PageParams, exception + ErrorCode, audit entity, Role — module khác
│                được import trực tiếp
└── config/    ← cấu hình framework (Security/CORS/OpenAPI/Scheduling), không phải "module"
```

### 3 quy tắc bắt buộc

1. **Chỉ `Service`, DTO (`record`), và domain event được `public`.** `Controller`,
   `Repository`, `Entity` PHẢI để package-private (không ghi từ khoá truy cập nào trước
   `class`/`interface`). Đây không chỉ là quy ước — Java compiler THỰC SỰ chặn module khác
   import class package-private, khác package sẽ bị lỗi biên dịch.
2. **Module khác chỉ được gọi qua `Service` public**, hoặc lắng nghe domain event qua
   `ApplicationEventPublisher` + `@TransactionalEventListener`. KHÔNG bao giờ
   `@Autowired`/inject thẳng `Repository`/`Entity` của module khác.
3. **Không dùng quan hệ JPA xuyên module** (`@ManyToOne`, `@OneToMany`... trỏ sang entity ở
   module khác). Muốn tham chiếu, lưu ID kiểu nguyên thuỷ (`Long specialtyId`) — coi như
   "khoá ngoại mềm", validate sự tồn tại bằng cách gọi `Service` public của module kia.

> **Vì sao?** Để sau này (nếu cần) tách 1 module thành microservice riêng, việc tách không
> đòi hỏi viết lại logic — chỉ cần thay lời gọi Service trực tiếp bằng lời gọi HTTP/message
> queue. Quy tắc này cũng giúp nhiều người làm song song nhiều module mà không đụng code
> nhau.

### Spring Modulith — CHƯA bật

Dự án CHƯA thêm `spring-modulith-starter-core` (xem
[docs/setup/DECISIONS.md](docs/setup/DECISIONS.md) mục 4) vì lúc dựng khung chỉ có 1 module
đầy đủ — `ApplicationModules.of(...).verify()` sẽ không kiểm chứng được gì. **Khi có module
thứ 2 triển khai xong**, thêm dependency và viết test:

```java
class ModularityTests {
  @Test
  void verifiesModularStructure() {
    ApplicationModules.of(ClinicBookingApiApplication.class).verify();
  }
}
```

## Bảng module

Tên package là cột đầu. Danh sách endpoint đầy đủ xem ở Swagger UI khi chạy profile `dev`.

| Module | Nghiệp vụ | Trạng thái |
|---|---|---|
| `auth` | Tài khoản, vai trò, đăng ký, đăng nhập, access JWT, refresh token xoay vòng (cookie httpOnly), đăng xuất, xác minh email và quên mật khẩu bằng mã OTP | Chạy được. Chưa có màn quản trị tài khoản |
| `patient` | Hồ sơ bệnh nhân, thẻ điện tử, tra cứu SĐT/CCCD, tiền sử bệnh, hạng bệnh nhân | Chạy được. Mã hóa CCCD chưa làm |
| `doctor` | Chuyên khoa, bác sĩ | Chạy được. Module mẫu cho cấu trúc controller/service/repository/DTO/test |
| `employee` | Nhân viên y tế, phân công cơ sở | Dùng nội bộ (`StaffService`) cho quầy tiếp đón và phòng chức năng. Chưa có API quản trị riêng |
| `facility` | Cơ sở, phòng chức năng | [API quản lý cơ sở và phòng](docs/facility-api.md) |
| `catalog` | Hạng mục y tế, gói khám có phiên bản | Chạy được |
| `schedule` | Lịch làm việc, ca, slot, tìm giờ trống, hàng đợi bác sĩ | [Schedule API](docs/schedule-api.md) |
| `appointment` | Đặt lịch online và tại quầy, phiếu QR, giữ chỗ khi chờ cọc, hủy, đổi lịch, vắng hẹn, tái khám, lịch bù, xử lý ca bác sĩ nghỉ, nhắc lịch | [API đặt lịch](docs/booking-api.md), [quản lý lịch hẹn](docs/appointment-management-api.md), [danh sách chờ](docs/waitlist-api.md) (WAIT-01–03), [lịch bù, bác sĩ nghỉ, nhắc lịch](docs/sprint5-appointment-operations.md) |
| `reception` | Tra cứu, tiếp nhận, phiếu khám, phân luồng phòng | [API tiếp nhận](docs/reception-api.md) |
| `examination` | Khám, chỉ định phát sinh, kết quả cận lâm sàng, phiếu kết quả, đơn thuốc, hẹn tái khám, đóng hồ sơ, phiếu kết quả PDF, bệnh nhân xem kết quả và đánh giá | [API khám bệnh](docs/examination-api.md). Đóng hồ sơ khi đủ kết quả, đã phát hành phiếu và thu đủ tiền, lịch hẹn chuyển `COMPLETED`. Chưa dùng trạng thái `AWAITING_RESULTS` |
| `payment` | Tiền cọc qua VNPAY (trang thanh toán, IPN, hỏi lại kết quả, hoàn tiền), quyết toán, hoàn tiền thừa tại quầy, hóa đơn và hóa đơn điều chỉnh, tra cứu hóa đơn và giao dịch theo lịch hẹn | Chạy được. Chưa chạy thử với sandbox VNPAY. Chưa có API thu chi phí khám tại quầy |
| `violation` | Vắng hẹn, vi phạm chuẩn bị, khóa đặt lịch online, báo cáo vi phạm | Ghi vi phạm và khóa có code. [Quản lý vi phạm](docs/violation-management-api.md). Job quét vắng hẹn cuối ngày mới là khung |
| `company` | Doanh nghiệp, hợp đồng, nhập danh sách khám, xếp lịch HR, tiến độ khám theo hợp đồng | [Company API](docs/company-api.md) |
| `notification` | Email + in-app (không dùng Zalo/SMS), hộp thư, bật/tắt thông báo theo kênh | Chạy được. Mới gửi xác nhận lịch, nhắc lịch (24 giờ và 2 giờ), bác sĩ nghỉ, lời mời từ danh sách chờ, thẻ sắp hết hạn, khóa đặt lịch |
| `outbox` | Ghi message cùng transaction rồi gửi sang RabbitMQ, thử lại khi lỗi | Dùng cho thông báo xác nhận lịch, nhắc lịch và bác sĩ nghỉ |
| `assistant` | Trợ lý AI hỏi đáp và gợi ý giờ trống | Có API chat cho khách và bệnh nhân, có giới hạn lượt hỏi; tắt khi `AI_PROVIDERS` để trống (nhận `deepseek`, `groq`, `ollama`, `gemini`) |
| `reporting` | Báo cáo thống kê cho quản trị, xuất Excel/PDF | [API báo cáo](docs/reporting-api.md) (REP-01–06) |
| `metric` | Đếm job lỗi, backlog outbox và hoàn tiền cho Prometheus | Cấu hình ở [`monitoring/`](monitoring/) |
| `shared` | Response wrapper, phân trang, exception/mã lỗi, audit base entity, kiểu dùng chung | **Đầy đủ, nền tảng** |

## Luồng nghiệp vụ chính

Hai sơ đồ dưới đây là bản rút gọn. Bản đầy đủ gồm hủy/đổi lịch, hết hạn giữ chỗ, outbox, tiếp nhận
và kết quả khám nằm ở [`docs/sequence-diagrams.md`](docs/sequence-diagrams.md).

### Đặt lịch online và trả cọc

Tiền cọc chỉ bật khi `DEPOSIT_PERCENT` lớn hơn 0. Mặc định là 0 nên lịch `CONFIRMED` ngay.

```mermaid
sequenceDiagram
    autonumber
    actor BN as Bệnh nhân (FE)
    participant BK as appointment
    participant SC as schedule
    participant PY as payment
    participant VN as VNPAY
    participant OB as outbox

    BN->>BK: GET /appointments/availability
    BK->>SC: Ca OPEN và khung giờ còn trống
    BK-->>BN: Danh sách giờ trống, giá
    BN->>BK: POST /appointments
    BK->>SC: Khóa ca, kiểm tra ràng buộc
    BK->>BK: Giữ slot (unique index chặn trùng)
    alt Có tiền cọc
        BK-->>BN: 201 Ticket, status HELD, holdExpiresAt
        BN->>PY: POST /payments/vnpay
        PY-->>BN: paymentUrl
        BN->>VN: Thanh toán
        VN->>PY: IPN có chữ ký
        PY->>BK: confirmPaidHold: HELD thành CONFIRMED
        BK->>OB: Ghi message xác nhận lịch
        Note over BK: Quá hạn mà chưa trả cọc: job chuyển EXPIRED và nhả slot
    else Không cần cọc
        BK->>OB: Ghi message xác nhận lịch
        BK-->>BN: 201 Ticket, status CONFIRMED, mã QR
    end
```

### Tiếp nhận và khám bệnh

```mermaid
sequenceDiagram
    autonumber
    actor LT as Nhân viên quầy
    actor BS as Bác sĩ
    actor BN as Bệnh nhân
    participant RC as reception
    participant EX as examination

    LT->>RC: GET /receptions/lookup (quét QR, SĐT hoặc CCCD)
    LT->>RC: POST /receptions
    RC->>RC: Lịch CONFIRMED thành CHECKED_IN, tạo phiếu khám WAITING, phân luồng phòng
    BS->>EX: GET /medical-visits/my-queue
    BS->>EX: POST /medical-visits/{id}/start (IN_PROGRESS)
    BS->>EX: PUT /{id}/examination (triệu chứng, chẩn đoán, sinh hiệu)
    opt Cần chỉ định thêm
        BS->>EX: POST /{id}/orders (ghi phí vào hóa đơn nháp)
    end
    EX->>EX: Phòng chức năng nhập kết quả, bác sĩ duyệt (DRAFT thành VERIFIED)
    BS->>EX: POST /{id}/summary/issue (công bố kết quả, RELEASED)
    BS->>EX: POST /{id}/prescription/issue
    BN->>EX: GET /medical-visits/me/{id}
    EX-->>BN: Kết quả, phiếu kết luận, đơn thuốc đã công bố
```

## Cách thêm 1 module mới

1. Tạo package mới `com.se100.clinic.<tên-module>` (tên lấy đúng theo bảng module ở trên).
2. Mở package `doctor` làm mẫu, copy cấu trúc file (không copy nội dung nghiệp vụ):
   `XxxController`, `XxxService`, `XxxRepository`, `Xxx` (entity), `XxxDtos`,
   `XxxErrorCode` (mã lỗi nghiệp vụ của module), `package-info.java`.
3. Viết Flyway migration: `src/main/resources/db/migration/V<yyyyMMdd_HHmm>__<module>_<mô
   tả>.sql` (dùng timestamp, không dùng số tăng dần — tránh đụng version khi nhiều người
   tạo migration song song, xem ví dụ `V20260927_1500__doctor_create_specialty.sql`). Không cần
   viết SQL tay từ đầu: `scripts/db/generate-ddl.sh` sinh DDL từ entity, `scripts/db/verify-migrations.sh`
   kiểm tra migration khớp entity — quy trình đầy đủ ở
   [`docs/conventions/database-migrations.md`](docs/conventions/database-migrations.md).
4. Viết test theo mẫu ở `doctor`: unit test Service (Mockito) + test hợp đồng HTTP của
   Controller (MockMvc) ở `src/test/java`, và integration test (Testcontainers, kế thừa
   `AbstractIntegrationTest`) ở `src/integrationTest/java`. Danh sách test cần có: xem
   [`docs/conventions/api-conventions.md`](docs/conventions/api-conventions.md) mục 5.
5. Nếu module cần dữ liệu từ module khác: gọi `Service` public của module đó, KHÔNG import
   `Repository`/`Entity`.
6. Controller trả `ApiResult<...>`, danh sách dùng `PageParams`, lỗi nghiệp vụ ném `BusinessException`
   với mã trong `XxxErrorCode` — theo
   [quy ước API](docs/conventions/api-conventions.md) (có checklist ở mục 6).
7. Chạy `./gradlew spotlessApply test integrationTest` trước khi mở PR (pre-commit hook chỉ tự
   format, `pre-push` chỉ chạy unit test).

## Quy ước API (tóm tắt)

Đầy đủ + ví dụ + cách áp dụng: [`docs/conventions/api-conventions.md`](docs/conventions/api-conventions.md).

- **Thành công:** `{"data": ...}`; danh sách thêm `"meta": {page, size, totalElements, totalPages}`.
  Tạo mới → `201` + `Location`; xoá → `204` không body.
- **Phân trang:** `page` bắt đầu từ **1** (mặc định 1), `size` mặc định **20**, tối đa **100**,
  `sort=-createdAt,name` (`-` = giảm dần, chỉ field được phép). Tham số sai → `400`, không tự sửa.
- **Lỗi:** `application/problem+json` có `code` (FE rẽ nhánh theo `code`, không theo `detail`),
  lỗi theo field có `errors: [{field, message}]`. Lỗi DB constraint → 409/400 có `code`, không bao giờ
  500 chung.

## Commit & branch convention

**Commit message:** [Conventional Commits](https://www.conventionalcommits.org/), scope là
tên module:

```
feat(booking): thêm chức năng waitlist
fix(doctor): sửa lỗi trùng mã chuyên khoa
docs(setup): cập nhật README
build: nâng cấp Spring Boot lên 4.1.1        ← hạ tầng dùng type build/ci/chore, không bắt buộc scope
```

`feat`/`fix` **bắt buộc** phải có scope. Commit-msg hook (Lefthook) tự kiểm tra và chặn nếu
sai định dạng, in ví dụ đúng ngay trong thông báo lỗi.

**Branch naming** (khuyến nghị, KHÔNG bị hook chặn nếu đặt tên khác):

```
<type>/<module>/<mô-tả-ngắn>
feat/booking/waitlist
fix/doctor/duplicate-specialty-code
```

Push thẳng vào `main` BỊ CHẶN bởi pre-push hook — phải tạo branch riêng rồi mở Pull Request.

## Git hooks (Lefthook)

Cài **tự động** khi chạy `./gradlew build` lần đầu (task `installGitHooks`, xem
`build.gradle.kts`) — nếu máy có `npm`. Cài tay:

```bash
npx lefthook install
```

Không có Node.js/npm? Build vẫn chạy bình thường (task chỉ in cảnh báo, không chặn) — cài
Node từ https://nodejs.org rồi chạy lại lệnh trên khi muốn có hook.

| Hook | Làm gì | Có chặn không? |
|---|---|---|
| `pre-commit` | `spotlessApply` tự format code Java rồi tự re-stage | KHÔNG (chỉ tự sửa) |
| `pre-commit` | Quét secret bằng gitleaks (qua Docker image, không cần cài) | CÓ, nếu tìm thấy secret thật. Bỏ qua (không chặn) nếu Docker chưa chạy |
| `commit-msg` | Kiểm tra Conventional Commits | CÓ, nếu sai định dạng |
| `pre-push` | Chặn push thẳng vào `main` | CÓ |
| `pre-push` | `./gradlew test` (unit only) | CÓ, nếu test đỏ |

Cấu hình đầy đủ: [`lefthook.yml`](lefthook.yml), script hỗ trợ ở
[`scripts/lefthook/`](scripts/lefthook/).

## Bảo mật

- **Đăng nhập:** profile `dev` bật JWT sẵn, cần truyền `JWT_SECRET` ngẫu nhiên tối thiểu
  32 byte vào môi trường chạy Java. Profile `prod` luôn bật JWT và dừng khởi động nếu thiếu
  secret hợp lệ. `POST /api/v1/auth/login` nhận `username` (hoặc email) và `password`, trả
  `data.accessToken`, `data.tokenType=Bearer`, `data.expiresIn=900` (15 phút). Tài khoản hiện có phải
  lưu mật khẩu BCrypt. Gửi `Authorization: Bearer <accessToken>` khi gọi API. Server kiểm tra
  chữ ký HS256, issuer, audience, hạn token và trạng thái/role hiện tại trong DB mỗi request.
  Có `POST /auth/register`, `/auth/refresh` (refresh token xoay vòng, lưu cookie httpOnly) và
  `/auth/logout`. Xem [hướng dẫn schedule](docs/schedule-api.md).

- **Dữ liệu nhạy cảm** (CCCD/hộ chiếu, tiền sử bệnh, kết quả khám): KHÔNG log ở bất kỳ tầng
  nào, KHÔNG trả trong response lỗi (`GlobalExceptionHandler` chỉ trả message chung cho lỗi
  hệ thống — xem `com.se100.clinic.shared.GlobalExceptionHandler`).
- **Đề xuất mã hoá cột nhạy cảm** (CHƯA triển khai, xem "Quyết định còn mở"): dùng JPA
  `AttributeConverter<String, String>` mã hoá/giải mã tự động khi đọc/ghi entity (ứng viên:
  AES-256-GCM, khoá đọc từ biến môi trường/secret manager — KHÔNG hardcode khoá trong code
  hay migration). Cân nhắc thêm cột hash (vd. SHA-256 của CCCD) để vẫn tra cứu/so khớp được
  mà không cần giải mã toàn bộ bảng.
- **Secret:** chỉ đọc từ biến môi trường (`.env`, bị `.gitignore` chặn — xem
  `.env.example` để biết danh sách biến cần có). KHÔNG hardcode secret trong code hay
  `application*.yml`.
- **Actuator:** chạy ở cổng riêng `9091`, chỉ mở `health`, `info` và `prometheus` (`management.endpoints.web.exposure.include` trong
  `application.yml`) — không mở `env`, `beans`, `heapdump`... ra ngoài.
- **CORS:** origin đọc từ biến môi trường `CORS_ALLOWED_ORIGINS`, KHÔNG BAO GIỜ dùng `"*"`
  (xem `com.se100.clinic.config.CorsConfig`).

## FE generate TypeScript type từ OpenAPI

Repo FE (ReactJS, repo riêng) generate type TypeScript trực tiếp từ spec OpenAPI mà backend
này tự sinh, dùng [`openapi-typescript`](https://openapi-ts.dev):

```bash
# Chạy trong repo FE, sau khi backend này đang chạy ở localhost:8080
npx openapi-typescript http://localhost:8080/v3/api-docs -o src/types/api.d.ts
```

Mỗi khi API đổi (thêm field, đổi endpoint...), FE chỉ cần chạy lại lệnh trên để đồng bộ
type — không cần định nghĩa tay.

## Xử lý sự cố thường gặp

| Triệu chứng | Nguyên nhân & cách xử lý |
|---|---|
| App dừng lúc khởi động, báo `JWT requires a secret of at least 32 bytes` | Chưa đặt `JWT_SECRET` trong shell/IDE. Xem bước 5 ở [Chạy local](#chạy-local-từng-bước) |
| `docker compose up` báo `address already in use` / Postgres không lên (cổng 5432) | Máy đã có Postgres khác giữ cổng. Đổi cổng cho **cả Postgres lẫn app**: `DB_PORT=5433 docker compose up -d` rồi `DB_PORT=5433 ./gradlew bootRun`. Hoặc dùng `./gradlew bootTestRun` (Postgres Testcontainers, cổng ngẫu nhiên) |
| Sửa `.env` mà app không đổi hành vi | `.env` chỉ `docker compose` đọc; app đọc **biến môi trường** của shell/IDE — xem bước 2 ở [Chạy local](#chạy-local-từng-bước) |
| `Connection refused` tới `localhost:5432` lúc `bootRun` | Chưa `docker compose up -d`, hoặc Postgres đang dùng cổng khác (xem dòng đầu) |
| `./gradlew integrationTest` lỗi `Could not find a valid Docker environment` | Docker daemon chưa chạy (Docker Desktop/`systemctl start docker`). `./gradlew test` thì không cần Docker |
| Swagger UI 404 / trống | Swagger UI chỉ bật ở profile `dev` (mặc định); profile `test` tắt UI, profile `prod` tắt cả UI lẫn `/v3/api-docs` — có chủ đích |
| FE nhận `400` khi gọi danh sách với `size=500` | Đúng thiết kế: `size` tối đa 100 và bị **từ chối** chứ không tự cắt. Xem [quy ước phân trang](docs/conventions/api-conventions.md#2-pagination-filter-sort) |
| Push bị chặn `Không được push thẳng vào nhánh 'main'` | Hook `pre-push`. Tạo branch riêng rồi mở PR (xem [Commit & branch convention](#commit--branch-convention)) |

## Cài đặt IntelliJ IDEA

1. **Chọn đúng JDK 25:** File → Project Structure → Project → SDK → chọn JDK 25 (nếu chưa
   có, bấm "Add SDK" → "Download JDK" → chọn version 25).
2. **Cài plugin google-java-format** (để format trong IDE khớp với `spotlessApply`):
   Settings → Plugins → tìm "google-java-format" → Install → restart IDE. Sau đó bật ở
   Settings → Other Settings → google-java-format Settings → tick "Enable".
3. **Chạy/debug:** mở `ClinicBookingApiApplication.java`, bấm nút ▶ (Run) cạnh method
   `main` — IntelliJ tự nhận Gradle project, không cần cấu hình Run Configuration thủ công.
   Debug bằng nút 🐞 bên cạnh.
4. **Chạy test:** click phải vào file test (vd. `SpecialtyServiceTest`) → "Run" — hoặc bấm
   ▶ cạnh từng `@Test` method để chạy riêng lẻ.
5. **Xem OpenAPI/Swagger trong IDE:** không cần plugin riêng — mở
   http://localhost:8080/swagger-ui.html sau khi `bootRun`.

## Bật branch protection cho `main` (làm tay trên GitHub)

Việc này KHÔNG được tự động hoá (ghi lên GitHub) — vào GitHub repo → Settings → Branches →
Add branch protection rule cho `main`, bật:

- [ ] Require a pull request before merging
- [ ] Require approvals — ít nhất **1** review
- [ ] Require status checks to pass before merging — chọn job `build` trong CI workflow
- [ ] Do not allow bypassing the above settings (khuyến nghị, kể cả cho admin)

## Quyết định còn mở

Các vấn đề kiến trúc nhóm đã bàn. Mục 2 là mục duy nhất CHƯA chốt:

1. **Đồng thời khi đặt lịch:** đã chốt và chạy. Booking khóa ca bằng
   `ScheduleService.lockForBooking` rồi gọi `AppointmentReservationService.reserve/release/move`
   trong cùng transaction, unique index `appointment_slots(slot_id) WHERE released_at IS NULL` chặn
   trùng slot. Khi đổi ca/giờ, `move` tự khóa cả hai ca theo thứ tự ID, không khóa riêng một ca
   trước khi gọi.
2. **Mã hoá CCCD/hộ chiếu** (module `patient`): xem đề xuất sơ bộ ở mục
   [Bảo mật](#bảo-mật) — cần quyết định thuật toán, nơi lưu khoá, và có cần tra cứu theo
   CCCD hay không (ảnh hưởng cách thiết kế cột hash).
3. **Versioning Gói khám** (module `catalog`): đã chốt và chạy. Mỗi phiên bản là một dòng trong
   `package_versions` trỏ về `medical_packages`, hạng mục của phiên bản nằm ở `package_version_items`.
