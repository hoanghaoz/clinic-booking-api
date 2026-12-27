# API đặt lịch khám

Backend triển khai BOOK-01 đến BOOK-04. Gốc API là `/api/v1/appointments`.
Các endpoint yêu cầu JWT của tài khoản `PATIENT`. Tìm giờ, tạo lịch và đọc phiếu
dùng hồ sơ đã liên kết với tài khoản. Khi chạy dev, bật `JWT_ENABLED=true` và
cấu hình `JWT_SECRET` theo [hướng dẫn JWT](schedule-api.md#đăng-nhập-và-phân-quyền).

| Method | Đường dẫn | Công dụng |
|---|---|---|
| GET | `/clinics` | Liệt kê cơ sở đang mở, trả ID dùng để tìm giờ |
| GET | `/services` | Liệt kê dịch vụ lẻ có thời lượng đặt lịch 20 hoặc 30 phút |
| GET | `/availability` | Tìm khung giờ theo cơ sở, bác sĩ, chuyên khoa, gói hoặc dịch vụ |
| POST | `/` | Xác nhận đặt lịch và trả phiếu có QR, HTTP 201 |
| GET | `/{publicId}/ticket` | Đọc lại phiếu của chính bệnh nhân |

## Tìm giờ và chọn nội dung khám

Bệnh nhân chọn cơ sở từ `/clinics`. Có thể lấy chuyên khoa đang hoạt động từ
`GET /api/v1/specialties?active=true` và bác sĩ đang làm việc từ
`GET /api/v1/doctors?status=WORKING`. Các bộ lọc được kết hợp khi tìm giờ.

`GET /availability` nhận `clinicId`, `fromDate` và `toDate` (ngày theo giờ
Việt Nam). Có thể lọc thêm bằng `doctorId`, `specialtyId`, `packagePublicId`
hoặc `servicePublicId`. Khi chọn gói/dịch vụ, backend lấy thời lượng từ danh mục.
Khi chỉ tìm theo bác sĩ/chuyên khoa, `durationMinutes` nhận 20 hoặc 30, mặc định
20. Tìm giờ theo bác sĩ/chuyên khoa vẫn cần chọn một dịch vụ lẻ hoặc gói khi xác nhận.

Kết quả phân trang theo ca. Mỗi ca có `schedule`, `windows`, `full` và
thông tin giá/phiên bản khi đã chọn gói/dịch vụ. Bệnh nhân cá nhân (`PERSONAL`)
chỉ thấy ngày đến hết ngày thứ 30 tính từ ngày hiện tại.

Gói nhận đặt lịch khi có phiên bản đang hiệu lực, trạng thái `OPENING` hoặc
`DISCOUNT`, thời lượng 20/30 phút và ít nhất một chuyên khoa đã cấu hình.
Admin dùng `PUT /api/v1/medical-packages/{packagePublicId}/specialties` với
`{"specialtyIds":[12,13]}` để cấu hình. Các gói đã tồn tại cần được gán chuyên
khoa trước khi mở đặt lịch. Gọi GET cùng đường dẫn để xem cấu hình.

## Xác nhận và nhận phiếu

Gửi `schedulePublicId`, `clinicId`, `doctorId` và `startAt` từ khung giờ đã
chọn. Gửi một trong hai lựa chọn sau.

- `packagePublicId` và `packageVersion` trả từ kết quả tìm giờ.
- `servicePublicId` từ danh sách dịch vụ lẻ.

```json
{
  "schedulePublicId": "9580cbde-8501-41b8-ab41-5b2f28a150ef",
  "clinicId": 13,
  "doctorId": 11,
  "startAt": "2026-11-20T01:00:00Z",
  "packagePublicId": "c102cfcb-c5bf-4f5e-b135-f8ba0fdabccf",
  "packageVersion": "v1.0"
}
```

Response `201` có `Location` trỏ đến phiếu, chứa mã đặt lịch, ảnh QR PNG mã
hóa Base64, giờ khám, bác sĩ, cơ sở, giá đã chốt, hướng dẫn chuẩn bị, số tạm
ứng và hạn giữ chỗ `holdExpiresAt`. QR mã hóa đúng trường `code`. Có thể hiển thị ảnh bằng
`data:image/png;base64,` nối với `qrPngBase64`.

### Tiền tạm ứng

Biến môi trường `DEPOSIT_PERCENT` (0 đến 100, mặc định 0) là tỷ lệ tạm ứng trên
giá đã chốt, làm tròn xuống đến đồng. Giá trị ngoài khoảng làm ứng dụng không
khởi động.

- Số tạm ứng bằng 0: lịch `CONFIRMED` ngay, `holdExpiresAt` là `null`.
- Số tạm ứng lớn hơn 0: lịch đặt trực tuyến ở trạng thái `HELD`, giữ chỗ 15 phút
  và không quá giờ khám.
- Lịch đặt tại quầy luôn `CONFIRMED`, tạm ứng bằng 0.

Lịch `HELD` chưa được xác nhận sau hạn giữ chỗ thêm 15 phút sẽ chuyển
`EXPIRED`, nhả khung giờ và ghi lịch sử với người thao tác `SYSTEM`. Job chạy mỗi
phút. 15 phút này dành cho kết quả của khoản thanh toán thực hiện sát hạn; trong
thời gian đó khung giờ vẫn được giữ.

`POST /api/v1/payments/vnpay` với `{"appointmentPublicId":"<uuid>"}` tạo trang
thanh toán VNPAY cho phần tạm ứng còn thiếu; `POST /api/v1/payments/sepay` tạo
mã VietQR (xem "Chuyển khoản qua SePay"). Bật tỷ lệ lớn hơn 0 thì phải cấu hình
VNPAY (`VNP_TMNCODE`, `VNP_HASH_SECRET`) hoặc SePay (`SEPAY_ACCOUNT_NUMBER`,
`SEPAY_BANK`, `SEPAY_WEBHOOK_SECRET`), nếu không ứng dụng không khởi động.

VNPAY báo kết quả qua `GET /api/v1/payments/vnpay/ipn` (công khai, kiểm bằng chữ
ký). Trả đủ cọc thì lịch `HELD` chuyển `CONFIRMED` và ghi lịch sử với người thao
tác `SYSTEM`. Mỗi lần thanh toán chỉ được ghi nhận một lần, dù VNPAY gọi lặp hay
gọi đồng thời.

| `RspCode` | Khi nào |
|---|---|
| `00` | Đã ghi nhận kết quả |
| `01` | Không tìm thấy giao dịch, hoặc sai mã terminal |
| `02` | Giao dịch đã được xử lý |
| `04` | Sai số tiền |
| `97` | Sai chữ ký |
| `99` | Lỗi khi xử lý; VNPAY sẽ gọi lại |

VNPAY trả trình duyệt về trang `VNP_RETURN_URL` của frontend; trang đó chuyển
nguyên các tham số cho `GET /api/v1/payments/vnpay/return` (công khai, kiểm bằng
chữ ký). Endpoint chỉ đọc: trả `paymentPublicId`, `status`, `amount` và `refund`
đã ghi trong cơ sở dữ liệu, dù tham số trên địa chỉ báo gì. Sai chữ ký trả
`400 PAYMENT_SIGNATURE_INVALID`; không có giao dịch ứng với tham số trả
`404 PAYMENT_NOT_FOUND`.

Có những khoản backend không giữ lại: tiền về cho lịch đã hủy hoặc đã hết hạn,
cho lịch giữ chỗ quá hạn mà bệnh nhân đã có lịch khác trùng giờ, hoặc khi tiền
cọc đã được trả đủ. Giao dịch vẫn `SUCCEEDED`, và trong cùng transaction backend
ghi một yêu cầu hoàn `PENDING` bằng toàn bộ số tiền (lý do `OTHER`, trả trùng là
`OVERPAYMENT`) rồi trả `00`.

Hủy một lịch đã trả cọc: trong cùng transaction với việc hủy, backend ghi yêu
cầu hoàn `PENDING`.

| Ai hủy | Hoàn | Lý do |
|---|---|---|
| Bệnh nhân, đúng hạn | Theo tỷ lệ trong chính sách đã lưu cùng lịch, làm tròn xuống đến đồng | `EARLY_CANCELLATION` |
| Bệnh nhân, muộn | Không hoàn | |
| Phòng khám (nhân viên), bất kỳ lúc nào trước giờ khám | Toàn bộ | `OTHER` |

Nhân viên gửi `requestedByPatient: true` khi hủy theo yêu cầu của bệnh nhân (ví dụ
gọi đến quầy); khi đó áp dụng hai dòng của bệnh nhân.

Tiền về sau khi lịch đã hủy thì hoàn toàn bộ, kể cả bệnh nhân hủy muộn.
`depositPaid` và `paidAmount` của quầy tiếp đón đã trừ các khoản đang chờ hoàn
hoặc đã hoàn.

Khi thông báo không tới, backend tự hỏi VNPAY (querydr). Job chạy mỗi phút, chỉ
với giao dịch còn `PENDING`, vào các mốc 5, 11, 17, 25, 60 phút và 24 giờ sau khi
tạo (hai lần hỏi cách nhau ít nhất 6 phút), tối đa 20 giao dịch mỗi lượt; lượt
dừng khi VNPAY không trả lời. Mỗi lần hỏi được ghi và commit trước rồi mới gọi,
ngoài transaction, với giới hạn kết nối 10 giây và chờ trả lời 30 giây.

Chỉ câu trả lời đúng chữ ký, đúng mã giao dịch và terminal mới được tin.

| VNPAY báo | Backend làm |
|---|---|
| Truy vấn `00`, giao dịch `00`, đúng số tiền | Ghi nhận như thông báo thành công |
| Truy vấn `00`, giao dịch `02` | `FAILED` |
| Ở lần hỏi cuối: giao dịch `01`, hoặc mã `91` (không tìm thấy) | `CANCELLED` |
| Còn lại, kể cả giao dịch `04`, `07` hoặc sai số tiền | Giữ `PENDING` |

Tiền đã thu thì được ghi nhận: kết quả thành công đến muộn hoặc đến cùng lúc với
kết quả khác vẫn chuyển giao dịch sang `SUCCEEDED`, kể cả từ `FAILED` hay
`CANCELLED`, rồi xác nhận lịch hoặc ghi yêu cầu hoàn như trên. Giao dịch còn
`PENDING` sau lần hỏi cuối không được hỏi nữa và phải xử lý tay (xem log).

Yêu cầu hoàn `PENDING` được job gửi sang VNPAY (`refund`) mỗi phút, từng yêu cầu
một. Việc đã nhận yêu cầu được ghi và commit trước (`requested_at`, và
`provider_reference` là `vnp_RequestId` đã gửi), rồi mới gọi, ngoài transaction.
Hoàn đủ gửi `vnp_TransactionType` `02`, hoàn một phần `03`; mỗi lượt gửi tối đa
20 yêu cầu và dừng khi VNPAY không trả lời.

| Kết quả của lần gọi | Backend làm |
|---|---|
| Chưa kết nối được (từ chối kết nối, hết giờ kết nối, không tìm thấy máy chủ) | Trả yêu cầu về hàng đợi, gửi lại sau 1, 5, 30, 30 phút; sau lần thứ 5 dừng, cần người xử lý (`failure_note`) |
| VNPAY trả `00` hoặc `94` (đã nhận) | Giữ `PENDING`, đặt giờ hỏi kết quả sau 6 phút |
| Mã khác, sai chữ ký, HTTP lỗi, không đọc được, hết giờ chờ, đứt kết nối | Giữ yêu cầu đã nhận, **không gửi lại**, ghi `failure_note`, đặt giờ hỏi kết quả sau 6 phút |

Yêu cầu có thể đã tới VNPAY thì không bao giờ được gửi lại, vì gửi hai lần có thể
hoàn tiền hai lần.

Việc hoàn xong hay chưa chỉ biết qua việc hỏi lại VNPAY (querydr, hỏi về giao dịch
thanh toán gốc), vì câu trả lời của lệnh `refund` mới là đã nhận yêu cầu. Job
chạy mỗi phút ở giây 15, chỉ với yêu cầu hoàn VNPAY còn `PENDING` đã được gửi
đi. Mốc hỏi tính từ lúc gửi: 6, 15, 30 phút, 2 giờ, 12 giờ, rồi mỗi 12 giờ, tối
đa 10 lần (hai lần hỏi cách nhau ít nhất 6 phút); mỗi lượt tối đa 20 yêu cầu và
dừng khi VNPAY không trả lời. Mỗi lần hỏi được ghi và commit trước rồi mới gọi.
Job chỉ hỏi, không bao giờ gửi lại yêu cầu hoàn.

Chỉ câu trả lời đúng chữ ký, đúng mã giao dịch và terminal, mã truy vấn `00`, loại
giao dịch `02` hoặc `03` mới được tin.

| VNPAY báo | Backend làm |
|---|---|
| Trạng thái `00` và đúng số tiền hoàn | `refund.status` = `SUCCEEDED`, `refundedAt` = ngày VNPAY ghi (`vnp_PayDate`) |
| Trạng thái `09` (bị từ chối) và đúng số tiền hoàn | `FAILED`, `failure_note` ghi cần người xử lý; không tự gửi lại |
| `05`, `06` (đang xử lý) | Giữ `PENDING`, hỏi lại theo mốc |
| Còn lại: chưa thấy bản ghi hoàn (loại `01`, mã `91`), chưa kết luận được, sai số tiền, sai chữ ký, VNPAY không trả lời | Giữ `PENDING`, hỏi lại theo mốc |

Sau lần hỏi thứ 10 mà vẫn chưa kết luận, yêu cầu hoàn giữ `PENDING`, không được hỏi
nữa, và `failure_note` ghi "No result from VNPAY after 10 queries, needs a
person" (kèm ghi chú cũ nếu có). Yêu cầu hoàn `FAILED` hoặc quá lượt hỏi phải xử lý
tay (xem log); chưa có màn hình cho việc này. Khi yêu cầu hoàn `FAILED`, khoản
đó không còn được trừ khỏi `depositPaid` và `paidAmount`.

Chỉ bật tỷ lệ lớn hơn 0 khi thử nghiệm: các lần gọi VNPAY (hỏi kết quả, hoàn tiền)
chưa được chạy với sandbox, nên chưa biết sandbox có trả đúng như tài liệu không.

### Chuyển khoản qua SePay

`POST /api/v1/payments/sepay` với `{"appointmentPublicId":"<uuid>"}` ghi một lần
thanh toán `PENDING` và trả ảnh VietQR đã điền số tài khoản, số tiền và nội dung
`PK` + 8 ký tự. Đây là tiền thật, vào tài khoản đã liên kết với SePay.

Khi tiền tới, SePay gọi `POST /api/v1/payments/sepay/webhook` (công khai, kiểm chữ
ký HMAC-SHA256 trên `{timestamp}.{body}`). Khoản tiền vào đúng tài khoản, đúng mã
và đúng số tiền được xử lý như VNPAY: trả đủ cọc thì lịch `HELD` chuyển
`CONFIRMED`; lịch không còn nhận được thì ghi yêu cầu hoàn. Một lần thanh toán chỉ
được ghi nhận một lần. Trả lời `{"success":true}` kể cả khi khoản tiền không khớp
(ghi log để xử lý tay); sai chữ ký trả `400`; lỗi khi xử lý trả `5xx` để SePay gửi
lại.

Chưa có: job đối soát khi mất webhook, và hoàn tiền tự động. Yêu cầu hoàn của
khoản SePay nằm ở `PENDING`, phòng khám tự chuyển trả; riêng hoàn tiền thu dư ở
quầy ghi luôn là đã trả, nên nhân viên phải chuyển khoản trước đó hoặc ngay sau đó. Sai số tiền, sai nội dung
hoặc chuyển hai lần cùng một mã chỉ được ghi log.

Trên my.sepay.vn: đặt cấu trúc mã thanh toán tiền tố `PK` + 8 chữ hoặc số; tạo
webhook JSON, xác thực HMAC-SHA256, bật gửi lại khi server trả lỗi.

Backend kiểm tra hồ sơ, quyền đặt, giới hạn ngày, tuổi vào ngày khám, giới tính,
phiên bản gói, trùng giờ và hai cơ sở trong cùng ngày/ca. Khi xác nhận, giao
dịch khóa hồ sơ bệnh nhân trước khi khóa ca, chốt giá và phiên bản, rồi giữ 2
hoặc 3 ô 10 phút liên tiếp. Nếu giữ chỗ thất bại, giao dịch rollback cả lịch
hẹn và lịch sử. Bệnh nhân thuộc hợp đồng doanh nghiệp xếp lịch qua luồng doanh
nghiệp. Kiểm tra thẻ hết hạn sẽ theo quy tắc của hồ sơ bệnh nhân khi nhóm chốt.

| Mã lỗi | HTTP | Xử lý |
|---|---:|---|
| `PATIENT_PROFILE_REQUIRED` | 409 | Hoàn tất liên kết hồ sơ |
| `ONLINE_BOOKING_RESTRICTED` | 403 | Hiển thị lý do hoặc thời điểm hết khóa |
| `BOOKING_DATE_LIMIT`, `BOOKING_START_IN_PAST` | 400 | Chọn ngày giờ hợp lệ |
| `INVALID_BOOKING_PRODUCT` | 400 | Chọn gói kèm phiên bản hoặc dịch vụ lẻ |
| `MEDICAL_PACKAGE_VERSION_CHANGED` | 409 | Tải lại thông tin giá và giờ trống |
| `MEDICAL_PACKAGE_NOT_BOOKABLE`, `MEDICAL_SERVICE_NOT_BOOKABLE` | 409 | Chọn nội dung khám khác |
| `BOOKING_PRODUCT_INELIGIBLE`, `BOOKING_SPECIALTY_MISMATCH` | 409 | Chọn gói hoặc ca phù hợp |
| `APPOINTMENT_OVERLAP`, `APPOINTMENT_OTHER_CLINIC_SAME_SHIFT` | 409 | Chọn ca không xung đột |
| `BOOKING_SCHEDULE_CHANGED`, `SLOT_UNAVAILABLE`, `SLOT_OCCUPIED` | 409 | Tải lại giờ trống |

## Tích hợp nội bộ

- Quản lý lịch hẹn gọi `AppointmentBookingService.bookAtDesk(patientId, staffId, request)`
  sau khi kiểm tra vai trò và phạm vi cơ sở của nhân viên. Khi đổi/hủy, dùng
  `AppointmentReservationService.move/release` theo [hợp đồng giữ chỗ](schedule-api.md#tích-hợp-giữ-chỗ-cho-booking).
  Luồng ghi kiểm tra xung đột bệnh nhân cần lấy khóa qua
  `PatientBookingService.lockForPatient` trước khi khóa ca.
- Tiếp nhận gọi `AppointmentBookingService.findByQr(payload, clinicId)` với cơ
  sở nhân viên được phép truy cập. Kết quả dùng để tra cứu. Bước tiếp nhận vẫn
  kiểm tra ngày, trạng thái lịch hẹn và quyền của nhân viên.
