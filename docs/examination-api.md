# API khám bệnh của bác sĩ

Module `examination` triển khai REC-05, EXAM-01, EXAM-02, EXAM-03 và EXAM-09 (quyết toán, đóng hồ sơ khám). Quy ước chung về `ApiResult`, `ProblemDetail`, phân trang và thời gian nằm tại [API conventions](conventions/api-conventions.md).

## Ranh giới

- Lễ tân tạo lượt khám (`medical_visits`, có `received_by_staff_id`) khi tiếp nhận bệnh nhân. Module này **không tạo** lượt khám, chỉ đọc và cập nhật phần bác sĩ ghi.
- Danh sách ở đây khác `GET /doctor-schedules/my/{publicId}/patients` của module `schedule`: danh sách đó theo **lịch hẹn** (có cả người chưa đến), danh sách này theo **lượt khám đã tiếp nhận**.
- Tiền sử bệnh lý lấy qua `PatientMedicalHistoryService` (PAT-03) của module `patient`.

## Bác sĩ phụ trách một lượt khám

Là `primary_doctor_id` của lượt khám; nếu chưa có thì là bác sĩ của ca mà lịch hẹn được đặt vào. Lượt khám của bác sĩ khác trả `403 VISIT_NOT_ASSIGNED`. Bác sĩ bấm bắt đầu hoặc lưu lần đầu thì trở thành bác sĩ khám chính.

## Endpoint

Gốc: `/api/v1/medical-visits`. Tất cả cần vai trò `DOCTOR`.

| Method | Đường dẫn | Nội dung |
|---|---|---|
| GET | `/my-queue` | Bệnh nhân đã tiếp nhận của bác sĩ theo thứ tự tiếp nhận |
| GET | `/{publicId}` | Mở hồ sơ lượt khám: bệnh nhân, lịch hẹn, ca, chỉ định, phần đã ghi |
| POST | `/{publicId}/start` | `WAITING` → `IN_PROGRESS`; gọi lại không đổi |
| PUT | `/{publicId}/examination` | Ghi triệu chứng, chẩn đoán ban đầu, tư vấn, sinh hiệu |
| GET | `/{publicId}/patient-history` | Tiền sử, lịch sử khám và kết quả cận lâm sàng cũ |
| GET | `/{publicId}/settlement` | Quyết toán: phí khám + phí chỉ định thêm − tiền đã thu (EXAM-09) |
| POST | `/{publicId}/close` | Đóng hồ sơ khám, chặn khi bệnh nhân còn nợ (EXAM-09) |

### `GET /my-queue`

Query tùy chọn: `schedulePublicId`, `date` (`yyyy-MM-dd`), `status`. Không truyền `schedulePublicId` và `date` thì lấy các ca **hôm nay** (giờ `Asia/Ho_Chi_Minh`). Chỉ gồm lượt khám đã có phiếu tiếp nhận, chưa hủy, và lịch hẹn chưa hủy.

Sắp xếp theo giờ bắt đầu ca, rồi `receivedAt`, rồi id lượt khám, nên thứ tự không đổi giữa các lần tải. `queueNumber` là số thứ tự trong ca, tính trước khi lọc `status` nên lọc không làm đổi số. Không có ai thì `data` là mảng rỗng.

### `PUT /{publicId}/examination`

Thay toàn bộ phần bác sĩ ghi; trường bỏ trống bị xóa.

```json
{
  "version": 0,
  "symptoms": "Ho, sốt 2 ngày",
  "clinicalNotes": null,
  "initialDiagnosis": "Viêm họng cấp",
  "advice": "Uống nhiều nước, nghỉ ngơi",
  "heightCm": 170,
  "weightKg": 65,
  "temperatureC": 38.5,
  "heartRate": 90,
  "systolicBp": 120,
  "diastolicBp": 80
}
```

`version` bắt buộc, lấy từ lần GET gần nhất. Nếu lượt khám đã được lưu ở nơi khác (tab khác, thiết bị khác) thì trả `409 VISIT_VERSION_CONFLICT`; client tải lại rồi lưu lại, dữ liệu đã lưu không bị ghi đè. Khoảng hợp lệ: chiều cao 30–250 cm, cân nặng 1–500 kg, thân nhiệt 30–45 °C, nhịp tim 20–250, huyết áp tâm thu 40–300, tâm trương 20–200 và phải nhỏ hơn tâm thu.

### `GET /{publicId}/patient-history`

```json
{
  "data": {
    "medicalHistory": { "personal": [], "family": [], "allergies": [] },
    "previousVisits": [
      {
        "publicId": "...", "code": "...", "status": "COMPLETED", "receivedAt": "...",
        "symptoms": "...", "initialDiagnosis": "...", "finalDiagnosis": "...", "conclusion": "...",
        "results": [ { "itemName": "Công thức máu", "resultStatus": "VERIFIED", "resultText": "..." } ]
      }
    ]
  }
}
```

Chỉ bác sĩ phụ trách lượt khám mới xem được. `previousVisits` là tối đa 20 lượt cũ hơn của cùng bệnh nhân (không tính lượt hiện tại, không tính lượt đã hủy), mới nhất trước. `results` chỉ gồm kết quả đã duyệt (`VERIFIED`, `RELEASED`), kết quả nháp không hiện. Bệnh nhân chưa có dữ liệu thì các mảng rỗng, không lỗi.

### Quyết toán và đóng hồ sơ (EXAM-09)

`GET /{publicId}/settlement` trả `baseFee`, `additionalFees`, `totalFee`, `collected`, `amountDue`, `amountToReturn`, `outcome` (`DUE`, `REFUND_DUE`, `SETTLED`). Số liệu do `SettlementService` của module `payment` tính (BILL-02): giá chốt lúc đặt (`appointments.price_snapshot`) cộng các dòng `ADDITIONAL` chưa void của hóa đơn không `VOID`, trừ tiền đã thu (mọi payment `SUCCEEDED`, gồm cọc và thu tại quầy) đã trừ refund `PENDING` hoặc `SUCCEEDED`. Không trả id nội bộ của lịch hẹn. Đọc được cả khi lượt khám đã đóng.

`POST /{publicId}/close` không có body:

- Chưa đủ điều kiện: `409 VISIT_NOT_READY` kèm thuộc tính `missing` (xem mục "Điều kiện đóng hồ sơ" bên dưới), lượt khám và lịch hẹn giữ nguyên.
- Đủ điều kiện (`SETTLED` hoặc `REFUND_DUE`): lượt khám sang `COMPLETED` (có `completed_at`), lịch hẹn `CHECKED_IN` sang `COMPLETED` kèm một dòng lịch sử (`action = COMPLETED`, `actor = SYSTEM`). Khi `REFUND_DUE` thì vẫn đóng, response báo `amountToReturn`; việc trả lại tiền là của quầy, không do endpoint này làm: nhân viên quầy gọi `POST /payments/appointments/{code}/refund` (module `payment`, xem `docs/FE-guide/payments.md`).
- Đã đóng: `409 VISIT_CLOSED`.

Hàng của lượt khám bị khóa (`select ... for update`) khi đóng và khi chỉ định thêm (`POST /orders`), nên không có khoản phí nào chen vào giữa lúc kiểm quyết toán và lúc đóng. Thứ tự khóa là lượt khám, bệnh nhân, lịch hẹn; các luồng thanh toán chỉ khóa bệnh nhân rồi lịch hẹn nên không đảo thứ tự.

### Điều kiện đóng hồ sơ (EXAM-09)

`GET /{publicId}/close-check` (bác sĩ phụ trách) trả `{ "ready": bool, "missing": [ { "code", "message", "items": [] } ] }` mà không đổi gì. `POST /{publicId}/close` kiểm tra đúng các điều kiện này; thiếu thì `409 VISIT_NOT_READY`, ProblemDetail có thêm thuộc tính `missing` cùng dạng:

| `code` | Khi nào | `items` |
|---|---|---|
| `ORDERS_PENDING` | còn chỉ định chưa có kết quả đã duyệt và chưa `DEFERRED` / `CANCELLED` | tên hạng mục |
| `SUMMARY_NOT_ISSUED` | phiếu kết quả và tư vấn chưa `ISSUED` | rỗng |
| `UNSETTLED` | `outcome = DUE` | rỗng (số tiền nằm trong `message`) |

Lượt khám đã đóng: cả hai endpoint trả `409 VISIT_CLOSED`. Đóng thành công thì trong cùng transaction phát một sự kiện `VisitCompleted` (Spring `ApplicationEvent`, `com.se100.clinic.examination.VisitCompleted`); vì hàng lượt khám bị khóa và lượt đóng thứ hai thấy `COMPLETED`, sự kiện chỉ phát đúng một lần dù đóng đồng thời. Nghe bằng `@TransactionalEventListener(AFTER_COMMIT)`.

**Quyết định:** chỉ bác sĩ phụ trách được đóng hồ sơ (nhân viên y tế không). Mã `VISIT_UNSETTLED` cũ được thay bằng `VISIT_NOT_READY` + mục `UNSETTLED`.

## Hẹn tái khám (EXAM-08)

Bác sĩ phụ trách (`@DoctorOnly`), áp dụng cho lượt khám đang khám hoặc đã đóng (không áp dụng khi `CANCELLED`).

| Method | Path | Ghi chú |
|---|---|---|
| `GET` | `/medical-visits/{id}/followup/availability?date=yyyy-MM-dd` | `data`: `[{startAt, endAt}]` khung giờ trống của chính bác sĩ, cùng cơ sở, thời lượng như lượt khám gốc; rỗng khi ngày đó không có ca |
| `GET` | `/medical-visits/{id}/followup` | `data`: lịch tái khám hoặc `null` |
| `POST` | `/medical-visits/{id}/followup` | body `{startAt, note?}` (`note` tối đa 1000). `201` + `Location`; gọi lại khi đã có lịch → `200` trả lịch cũ, không tạo thêm |

`Followup = { appointmentPublicId, code, startAt, endAt, doctorName, clinicName, note }`. Lịch được tạo qua đường đặt lịch thường của module `appointment` (`AppointmentFollowupService` → `AppointmentBookingService.bookFollowup`), nên dùng chung kiểm tra sức chứa, trùng giờ, cùng ca khác cơ sở, giờ đã qua. Lưu `appointments.followup_visit_id`; chỉ mục unique một phần chặn hai lịch tái khám còn hiệu lực cho một lượt khám. Bệnh nhân nhận thông báo xác nhận lịch như mọi lịch đã `CONFIRMED`.

Quyết định: tối đa **90 ngày** (`FOLLOWUP_TOO_FAR`, 400; giới hạn 30 ngày của bệnh nhân cá nhân không áp dụng); **không đặt cọc** (trạng thái `CONFIRMED` ngay, giá theo gói/dịch vụ gốc, thu tại quầy khi khám); nguồn `FRONT_DESK`, lịch sử tạo do `SYSTEM`; không bị chặn bởi khóa đặt lịch online của bệnh nhân; cùng gói/dịch vụ (đúng phiên bản đã đặt) và cùng bác sĩ, cơ sở với lượt khám gốc. Lỗi riêng: `FOLLOWUP_SLOT_UNAVAILABLE` (409: không có ca, hoặc hết chỗ/khung giờ không trống), `BOOKING_START_IN_PAST` (400), `FOLLOWUP_VISIT_CANCELLED` (409), `VISIT_NOT_ASSIGNED` (403).

## Bệnh nhân xem kết quả và phiếu PDF (EXAM-10)

`GET /medical-visits/me/{publicId}` trả thêm `followup` (như trên, hoặc `null`) và `feedback` (hoặc `null`); `visit.status` cho biết lượt khám đã `COMPLETED` chưa. Vẫn chỉ trả kết quả đã công bố (bản mới nhất sau hiệu chỉnh), phiếu và đơn đã phát hành; lượt khám của người khác trả `404 VISIT_NOT_FOUND`.

`GET /medical-visits/{id}/report.pdf` — bác sĩ phụ trách hoặc nhân viên y tế làm việc tại cơ sở của lượt khám (`403 VISIT_NOT_ASSIGNED` / `REPORT_NOT_PERMITTED`). `application/pdf`, `Content-Disposition: attachment; filename="phieu-ket-qua-<mã lượt khám>.pdf"`. Nội dung: bệnh nhân, lượt khám, kết quả đã công bố, chẩn đoán và tư vấn, đơn thuốc đã phát hành, lịch tái khám. Lượt khám chưa đóng hồ sơ vẫn in được nhưng có tiêu đề và hình chìm **"BẢN TẠM - CHƯA HOÀN TẤT"**. Thư viện: OpenPDF 4.0.1; phông Noto Sans (Regular, Bold) nhúng trong `src/main/resources/fonts/`, giấy phép SIL Open Font License 1.1 (cho phép đóng gói kèm; văn bản giấy phép là `fonts/OFL-NotoSans.txt`) để tiếng Việt có dấu hiển thị đúng ở mọi máy.

## Đánh giá lượt khám (EXT-13)

`POST /medical-visits/me/{publicId}/feedback` (bệnh nhân, lượt khám của mình): body `{doctorRating 1..5, serviceRating 1..5, comment? ≤ 1000}` → `201` `{doctorRating, serviceRating, comment, createdAt}`. Chỉ khi lượt khám `COMPLETED` (`409 VISIT_NOT_COMPLETED`), đúng một lần và không sửa (`409 FEEDBACK_EXISTS`), lượt khám của người khác `404`, sai điểm hoặc nhận xét quá dài `400 VALIDATION_ERROR`. Bảng `visit_feedbacks` (migration `V20261222_1000`) có ràng buộc `check` và `unique (visit_id)`; bác sĩ và cơ sở được chép từ lượt khám lúc đánh giá.

Quản trị (`@AdminOnly`): `GET /visit-feedbacks?doctorId=&clinicId=&page=&size=&sort=-createdAt` (sort theo `createdAt`, `doctorRating`, `serviceRating`) trả `{publicId, visitCode, patientName, doctorId, doctorName, clinicId, clinicName, doctorRating, serviceRating, comment, createdAt}`; `GET /visit-feedbacks/summary?doctorId=&clinicId=` trả `{count, averageDoctorRating, averageServiceRating}` (trung bình làm tròn 2 chữ số, `null` khi chưa có đánh giá).

## Vòng đời trạng thái lượt khám

`WAITING` → `IN_PROGRESS` → `AWAITING_RESULTS` → `COMPLETED`; `CANCELLED` từ lúc tiếp nhận. Module này chuyển `WAITING` → `IN_PROGRESS`, và `close` (EXAM-09) chuyển sang `COMPLETED` từ bất kỳ trạng thái nào chưa đóng (hiện chưa có chỗ nào đặt `AWAITING_RESULTS`). `COMPLETED` và `CANCELLED` là đã đóng hồ sơ: `start` và `PUT` trả `409 VISIT_CLOSED`.

## Mã lỗi

| Mã | HTTP | Khi nào |
|---|---:|---|
| `VISIT_NOT_FOUND` | 404 | Không có lượt khám với `publicId` |
| `VISIT_NOT_ASSIGNED` | 403 | Lượt khám của bác sĩ khác |
| `VISIT_DOCTOR_PROFILE_NOT_FOUND` | 403 | Tài khoản `DOCTOR` chưa gắn với hồ sơ bác sĩ |
| `VISIT_CLOSED` | 409 | Lượt khám đã `COMPLETED` hoặc `CANCELLED` |
| `VISIT_VERSION_CONFLICT` | 409 | `version` cũ hơn bản đã lưu |
| `VISIT_NOT_READY` | 409 | Đóng hồ sơ khi còn thiếu điều kiện; có thuộc tính `missing` |
| `FOLLOWUP_TOO_FAR` | 400 | Tái khám xa hơn 90 ngày |
| `FOLLOWUP_SLOT_UNAVAILABLE` | 409 | Bác sĩ không có ca hoặc khung giờ tái khám đã hết chỗ |
| `FOLLOWUP_VISIT_CANCELLED` | 409 | Hẹn tái khám cho lượt khám đã hủy |
| `VISIT_NOT_COMPLETED` | 409 | Đánh giá khi lượt khám chưa hoàn tất |
| `FEEDBACK_EXISTS` | 409 | Lượt khám đã được đánh giá |
| `REPORT_NOT_PERMITTED` | 403 | Nhân viên không làm việc tại cơ sở của lượt khám |
| `INVALID_VITAL_SIGNS` | 400 | Huyết áp tâm trương không nhỏ hơn tâm thu |

Thiếu `version` hoặc giá trị ngoài khoảng trả `400` với danh sách trường lỗi. Chưa đăng nhập `401`; sai vai trò `403 FORBIDDEN`.

## Events

| Sự kiện | Khi nào | Nội dung |
|---|---|---|
| `com.se100.clinic.examination.VisitCompleted` | Sau khi `POST /medical-visits/{id}/close` thành công, đúng một lần cho mỗi lượt khám | `visitId, visitPublicId, appointmentId, patientId, doctorId, clinicId, completedAt` |

Là Spring `ApplicationEvent` phát trong transaction đóng hồ sơ; module khác (tiến độ doanh nghiệp, báo cáo, đánh giá) nghe bằng `@TransactionalEventListener(phase = AFTER_COMMIT)`. Đóng lần hai trả `VISIT_CLOSED` và không phát lại.

## Ghi chú kỹ thuật

- Bảng `medical_visits` có cột `version` (migration `V20261116_1000`); entity dùng `@Version` để Hibernate chặn ghi đè đồng thời.
- Các truy vấn nối bảng của nhiều module (`ExaminationReadRepository`) dùng SQL thuần, giống `AppointmentSchedulingService`, vì các module không chia sẻ quan hệ JPA.
