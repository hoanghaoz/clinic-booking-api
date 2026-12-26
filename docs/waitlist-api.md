# API Danh sách chờ (Waitlist) · WAIT-01 đến WAIT-03 & NOTI-02

Gốc API là `/api/v1/waitlists`. Mọi endpoint yêu cầu JWT của tài khoản `PATIENT` đã liên kết hồ sơ bệnh nhân. Response thành công bọc `ApiResult<T>` (`{"data": ...}`, danh sách thêm `"meta"`), lỗi theo RFC 9457 `ProblemDetail` kèm `code`.

## Quy tắc nghiệp vụ đã chốt

- **Đăng ký chờ (`WAIT-01`):** Bệnh nhân đăng ký chờ cho bác sĩ/gói khám hoặc dịch vụ lẻ tại cơ sở và ca khám đã đầy (`status = OPEN`). Có thể bỏ trống `requestedStartAt`/`requestedEndAt` để chờ bất kỳ khung giờ nào trong ca, hoặc chỉ định khung giờ cụ thể khớp bước 10 phút của ca. Nếu khung giờ mong muốn vẫn còn chỗ trống → `409 WAITLIST_SLOT_AVAILABLE`; nếu đã qua giờ → `400 BOOKING_START_IN_PAST`.
- **Thứ tự ưu tiên & chống trùng (`WAIT-02`):** Hàng chờ sắp theo `priority DESC, created_at ASC, id ASC`. `priority` do server tính qua `CompanyBookingPolicyService.priorityForPatient` (`VIP = 100`, hợp đồng doanh nghiệp theo `booking_priority` 0–1000, cá nhân = `0`); cùng mức ưu tiên thì ai đăng ký trước đứng trước. Chặn đăng ký trùng mục tiêu và khung giờ giao nhau khi đang `WAITING`/`OFFERED` ở cả service và partial unique index `uk_appointment_waitlists_active_entry` → `409 WAITLIST_DUPLICATE`.
- **Bệnh nhân bị khóa đặt lịch trực tuyến:** Chặn cả khi đăng ký (`403 ONLINE_BOOKING_RESTRICTED`) lẫn khi xét mời (bỏ qua và xét người phù hợp kế tiếp).
- **Tự động mời và giữ chỗ tạm (`WAIT-03`):** Khi lịch hẹn bị hủy hoặc đổi giờ (`AppointmentSlotReleased`), listener `AFTER_COMMIT` chọn ứng viên đứng đầu phù hợp (không quá hạn, không bị khóa, đủ ô liên tiếp 20/30 phút, không trùng giờ và không có lịch ở cơ sở khác cùng ca), tạo lịch `HELD` với thời hạn mặc định 15 phút (`app.waitlist.offer-duration: 15m`, không vượt quá `startAt`) và giữ chỗ qua `AppointmentReservationService.reserve`.
- **Xác nhận & hết hạn giữ chỗ:**
  - Nếu không yêu cầu tạm ứng (`depositRequired = 0`): bệnh nhân xác nhận trong hạn qua `POST /api/v1/waitlists/me/{publicId}/confirm` → lịch `HELD` chuyển `CONFIRMED`, mục chờ chuyển `BOOKED`, trả phiếu đặt lịch kèm QR.
  - Nếu bật tạm ứng (`DEPOSIT_PERCENT > 0`, `depositRequired > 0`): xác nhận qua thanh toán VNPAY (`POST /api/v1/payments/vnpay`); khi IPN/querydr xác nhận tiền cọc, mục chờ tự chuyển `BOOKED`.
  - Xác nhận sau hạn → `409 WAITLIST_OFFER_EXPIRED`. Job `WaitlistExpiryJob` (`app.waitlist.expiry-cron`) tự hết hạn lời mời quá hạn, nhả slot rồi mời người phù hợp kế tiếp (`EXT-06`) và chuyển `EXPIRED` các mục `WAITING` đã qua giờ. Lời mời cần tạm ứng mà không được thanh toán (`HoldExpiryJob`) hoặc bị bệnh nhân từ chối cũng chuyển sang người kế tiếp.
- **Thông báo ưu tiên (`NOTI-02`):** Gửi đồng thời qua `IN_APP` và `EMAIL` thông qua `NotificationDispatcher` với `type = WAITLIST_OFFER` và `deduplicationKey = "<CHANNEL>:WAITLIST_OFFER:waitlist:<waitlistId>:offer:<appointmentId>"`. Khi SMTP lỗi, `IN_APP` vẫn giao thành công còn `EMAIL` ghi `FAILED` để `WaitlistOfferRetryJob` (`app.notification.waitlist-retry-cron`) hoặc RabbitMQ (`notification.waitlist-offer.queue`) thử lại mà không bao giờ gửi trùng.

## Endpoint

| Method | Đường dẫn | Status | Công dụng |
|---|---|---|---|
| `POST` | `/api/v1/waitlists` | `201` + `Location` | Đăng ký vào danh sách chờ |
| `GET` | `/api/v1/waitlists/me` | `200` (`data`, `meta`) | Danh sách đăng ký chờ của tôi (lọc `status`, phân trang `page`/`size`/`sort`) |
| `GET` | `/api/v1/waitlists/me/{publicId}` | `200` | Chi tiết một mục chờ kèm `queuePosition` và thông tin giữ chỗ |
| `POST` | `/api/v1/waitlists/me/{publicId}/confirm` | `200` | Xác nhận lời mời giữ chỗ `OFFERED` trong hạn, trả `BookingDtos.Ticket` |
| `DELETE` | `/api/v1/waitlists/me/{publicId}` | `204` | Hủy mục `WAITING` hoặc từ chối lời mời `OFFERED` (giải phóng ô giữ chỗ) |

### Payload đăng ký (`POST /api/v1/waitlists`)

```json
{
  "schedulePublicId": "9580cbde-8501-41b8-ab41-5b2f28a150ef",
  "clinicId": 13,
  "doctorId": 11,
  "requestedStartAt": "2026-12-20T01:00:00Z",
  "requestedEndAt": "2026-12-20T01:30:00Z",
  "packagePublicId": "c102cfcb-c5bf-4f5e-b135-f8ba0fdabccf",
  "packageVersion": "v1.0"
}
```

## Mã lỗi

| Code | HTTP | Khi nào |
|---|---:|---|
| `WAITLIST_SLOT_AVAILABLE` | 409 | Khung giờ mong muốn vẫn còn chỗ trống |
| `WAITLIST_DUPLICATE` | 409 | Đã có mục chờ `WAITING`/`OFFERED` trùng mục tiêu và khung giờ |
| `WAITLIST_NOT_FOUND` | 404 | Không tìm thấy mục chờ hoặc không thuộc bệnh nhân hiện tại |
| `WAITLIST_NOT_OFFERED` | 409 | Mục chờ không ở trạng thái `OFFERED` |
| `WAITLIST_OFFER_EXPIRED` | 409 | Đã quá hạn xác nhận giữ chỗ |
| `WAITLIST_DEPOSIT_REQUIRED` | 409 | Lịch giữ chỗ cần thanh toán tạm ứng qua VNPAY để xác nhận |
| `WAITLIST_NOT_CANCELLABLE` | 409 | Không thể hủy mục chờ đã `BOOKED` hoặc `EXPIRED` |
| `ONLINE_BOOKING_RESTRICTED` | 403 | Bệnh nhân đang bị khóa đặt lịch trực tuyến |
| `BOOKING_START_IN_PAST` | 400 | Khung giờ mong muốn đã qua |
