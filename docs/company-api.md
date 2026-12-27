# Khám doanh nghiệp và phân loại bệnh nhân — Sprint 4

Phạm vi: CORP-01, CORP-02, CORP-03, PAT-06. Response thành công bọc `data`, danh sách phân
trang có `meta`; lỗi dùng ProblemDetail và `code` theo [quy ước API](conventions/api-conventions.md).
Các response doanh nghiệp có `Cache-Control: no-store`.

## Quy tắc đã chọn

- ADMIN tạo/sửa doanh nghiệp, liên kết tài khoản HR, quản lý hợp đồng và gói. HR đăng ký tài
  khoản `COMPANY` qua API auth hiện có; ADMIN liên kết bằng username/email. Không tự tạo mật khẩu HR.
  Sau khi ký hợp đồng, ADMIN cũng cấp được tài khoản HR bằng `POST K/hr-account` `{email}`: hệ thống
  tạo (hoặc dùng lại) tài khoản `COMPANY`, liên kết luôn và gửi email hướng dẫn tự đặt mật khẩu;
  `GET K/handover?userId=` xuất biên bản bàn giao PDF không ghi mật khẩu.
- HR chỉ xem và thao tác doanh nghiệp có liên kết `company_users.is_active=true`. Bệnh nhân,
  bác sĩ, nhân viên y tế không có quyền sử dụng API doanh nghiệp. Không nhận userId/role từ body.
- Chỉ doanh nghiệp ACTIVE và hợp đồng ACTIVE, đã đến ngày hiệu lực, chưa hết hạn được ghi danh/xếp lịch.
  Ngày khám phải nằm trong hợp đồng, bao gồm hai đầu; ngày tính theo `app.timezone`.
- Hợp đồng đã ghi danh không sửa mã, thời hạn, ưu tiên; có thể đóng (COMPLETED/CANCELLED),
  không kích hoạt lại hợp đồng đã đóng có ghi danh. Gói đã thêm được sửa khi hợp đồng DRAFT
  và chưa ghi danh. Giá, tạm ứng và phiên bản được chốt trước khi ghi danh.
- File `.xlsx` dùng cùng cột và cùng ràng buộc với CSV; ngày sinh nhận thêm `dd/MM/yyyy` và ô kiểu
  ngày, ô số làm mất số 0 của điện thoại/giấy tờ bị từ chối.
- Nạp lại danh sách cập nhật số điện thoại, email, địa chỉ của người đã từng có trong danh sách của
  công ty và chưa có tài khoản riêng. Họ tên, ngày sinh, giới tính, giấy tờ không đổi.
- CSV cố định UTF-8 (chấp nhận BOM), dấu phẩy, có header, tối đa 500 nhân viên/2 MiB.
  Hỗ trợ ô có dấu phẩy, xuống dòng, dấu nháy kép escape bằng `""`. Ngày ISO `yyyy-MM-dd`.
  Không có dòng mẫu chứa thông tin bệnh nhân thật. JSON nhập danh sách có cùng ràng buộc.
- Nhập danh sách là một transaction: bất kỳ lỗi nào đều rollback cả hồ sơ mới, thẻ và ghi danh.
  `errors[].field` dạng `employees[0].patient.dateOfBirth` (index 0 tương ứng dòng CSV 2).
  Lỗi định dạng CSV được thu thập theo dòng; lỗi nghiệp vụ trả dòng đầu tiên không hợp lệ.
  Không trả lại giá trị giấy tờ/email sai trong thông báo lỗi.
- Trùng giấy tờ (loại + nơi cấp + số chuẩn hóa) dùng lại hồ sơ, không ghi đè thông tin định danh.
  Họ tên/ngày sinh/giới tính phải khớp. Hồ sơ mới không cần tài khoản và được cấp thẻ qua
  PatientService như luồng tại quầy. Số nhân viên và giấy tờ không được lặp trong một file.
- Nộp lại cùng nhân viên/mã trả `unchanged`, không chiếm thêm hạn mức. Mã nhân viên trỏ sang
  người khác hoặc một người đổi mã trong cùng gói trả conflict. Ghi danh đã CANCELLED có thể
  ghi danh lại với cùng mã/hồ sơ. Hạn mức tính các ghi danh ENROLLED của từng gói.
- Khóa doanh nghiệp/hợp đồng khi ghi, serialize các lần nhập và xếp lịch trong cùng doanh
  nghiệp. Unique ở DB chặn trùng mã nhân viên/hồ sơ; transaction và khóa bảo vệ hạn mức.
- HR chọn ca/giờ cho từng nhân viên. Xếp tối đa 100 người một request; mỗi người một
  transaction, trả ticket hoặc lỗi riêng. Người thành công vẫn giữ lịch nếu người khác thất bại.
  Không nhận giá/độ ưu tiên từ client. Gửi lại cùng nhân viên/ca/giờ trả ticket hiện có;
  xếp thêm lịch khác cho cùng ghi danh bị chặn. Lịch CANCELLED/EXPIRED cho phép xếp lại.
- Luồng này gọi AppointmentBookingService/AppointmentReservationService hiện có, giữ nguyên
  kiểm tra tuổi/giới tính, chuyên khoa, ca, ô liên tiếp, sức chứa, trùng giờ và hai cơ sở cùng ca.
  Doanh nghiệp không áp giới hạn 30 ngày. Giá lấy `agreed_price`, tạm ứng lấy
  `deposit_required`, source COMPANY, trạng thái CONFIRMED; công nợ/tạm ứng do luồng thanh toán
  xử lý, không tạo phiên thanh toán online khi HR phân lịch.
- Hợp đồng giữ phiên bản gói đã ký khi catalogue ra phiên bản mới. Lịch lưu giá/ưu tiên/
  phiên bản tại lúc tạo; đổi giá catalogue hoặc hạng bệnh nhân không sửa lịch cũ. Đổi lịch
  qua API quản lý lịch hẹn vẫn phải nằm trong thời hạn hợp đồng và hợp đồng còn hiệu lực.
- Muốn hủy ghi danh đã có lịch phải hủy lịch trước. Lịch hoàn thành/no-show vẫn chiếm suất
  của gói; không tái sử dụng cùng suất để khám nhiều lần.

## PAT-06

`NORMAL` đã được migration `V20261110_1000__patient_remove_normal_class.sql` gộp vào PERSONAL.
API giữ ba giá trị hiện hành PERSONAL/VIP/COMPANY, không đưa lại enum cũ.

- PERSONAL: giá niêm yết, ưu tiên 0, tối đa 30 ngày khi đặt cá nhân.
- VIP: giữ hạng VIP cả khi tham gia hợp đồng, ưu tiên mặc định 100. Giá đặt cá nhân được giảm
  theo `app.patient-policy.vip-discount-percent` (0–100, mặc định 0 vì chưa có mức giảm được duyệt).
  ADMIN quản lý hạng PERSONAL/VIP qua API patient hiện có; bệnh nhân không tự đổi hạng.
- COMPANY: PERSONAL có ít nhất một ghi danh trong hợp đồng đang hiệu lực được chuyển COMPANY.
  Khi không còn hợp đồng hiệu lực thì trở lại PERSONAL; VIP không bị ghi đè. Giá đặt theo
  hợp đồng luôn lấy agreed_price, không cộng thêm giảm VIP. Ưu tiên là max(ưu tiên VIP,
  booking_priority hợp đồng). `booking_priority` hợp đồng nằm trong 0–1000.
- Mức ưu tiên được snapshot vào `appointments.booking_priority`; module danh sách chờ có thể
  gọi `CompanyBookingPolicyService.priorityForPatient`. Ưu tiên không giành lại ô đã được đặt.
- Job 00:05 mỗi ngày theo app.timezone đồng bộ hạng khi hợp đồng đến/hết hạn. Đặt lịch cá nhân
  còn kiểm tra hiệu lực trực tiếp, không chờ job để mở lại quyền sau khi hết hợp đồng.

Cấu hình: `app.patient-policy.vip-discount-percent` (0), `app.patient-policy.vip-priority` (100),
`app.company.classification-cron` (`0 5 0 * * *`; đặt `-` để tắt job).

## Endpoint

Prefix `C = /api/v1/companies/{companyId}`; `K = C/contracts/{contractId}`;
`P = K/packages/{packageId}`. companyId/contractId là UUID, packageId/memberId là Long do API trả.

| Method | Path | Quyền / chức năng |
|---|---|---|
| GET/POST | `/api/v1/companies` | HR xem doanh nghiệp mình; ADMIN xem/tạo |
| GET/PUT | `C` | Xem; ADMIN sửa và ngừng hoạt động |
| GET/PUT | `C/representatives` | ADMIN xem HR đã liên kết; liên kết/ngừng: `{principal, active}` |
| POST | `K/hr-account` | ADMIN cấp tài khoản HR: `{email}` |
| GET | `K/handover?userId=` | ADMIN tải biên bản bàn giao (PDF) |
| GET/POST | `C/contracts` | Xem; ADMIN tạo hợp đồng |
| GET/PUT | `K` | Xem; ADMIN sửa/đóng hợp đồng |
| GET/POST | `K/packages` | Xem; ADMIN thêm gói |
| GET/PUT | `P` | Xem; ADMIN sửa gói khi hợp đồng nháp |
| GET | `/api/v1/companies/employee-import-template` | Tải mẫu CSV, hoặc Excel với `?format=xlsx` |
| GET/POST | `P/members` | Xem (lọc `keyword` theo tên hoặc mã, `status`, `scheduled`) / nhập JSON |
| POST | `P/members/import` | multipart/form-data, part `file` |
| DELETE | `P/members/{memberId}` | Hủy ghi danh; 204 |
| GET | `P/members/{memberId}/quote` | Giá, tạm ứng, ưu tiên, thời hạn, phiên bản và thời lượng |
| GET | `P/members/{memberId}/availability` | `fromDate`, `toDate`, optional `clinicId`, `doctorId`; tối đa 366 ngày |
| POST | `P/schedule` | Xếp lịch hàng loạt, kết quả riêng từng nhân viên |

Danh sách dùng `page` từ 1, `size` 1–100 và `sort`. Doanh nghiệp hỗ trợ `keyword`, `status`,
sort code/name/createdAt; hợp đồng code/startsOn/endsOn/createdAt; gói id/createdAt;
nhân viên employeeCode/createdAt (`scheduled=true` là đã có lịch chưa hủy/hết hạn); lịch khả dụng workDate/startAt/createdAt.

Tạo doanh nghiệp, hợp đồng, gói trả 201 + Location. Các bản ghi y tế/hợp đồng được giữ lịch sử,
không xóa vật lý. HR chỉ thấy hồ sơ tối thiểu trong danh sách nhân viên, không được mở tiền sử/kết quả khám.

### Payload

Tạo doanh nghiệp:
```json
{"code":"ACME","name":"ACME","taxCode":"0123456789","address":"TP.HCM","contactName":"HR","contactEmail":"hr@example.com","contactPhone":"0901234567","status":"ACTIVE"}
```

Tạo hợp đồng:
```json
{"code":"HD-2026-01","startsOn":"2026-12-01","endsOn":"2027-02-28","bookingPriority":150,"paymentTerms":"Theo hợp đồng","note":null,"status":"ACTIVE"}
```

Sửa hợp đồng dùng cùng payload và thay toàn bộ hợp đồng, nên gửi kèm `version` của lần đọc gần nhất.
Hợp đồng đã được người khác sửa thì trả 409 `CORPORATE_CONTRACT_CHANGED`, không ghi gì. Không gửi
`version` thì không kiểm tra.

Mỗi nhân viên trong `P/members` có `appointment` (`publicId`, `code`, `status`, `startAt`) là lịch
khám của đúng suất ghi danh đó; `null` khi chưa xếp hoặc lịch đã hủy/hết hạn.

Thêm gói (packagePublicId lấy từ catalogue):
```json
{"packagePublicId":"00000000-0000-0000-0000-000000000001","packageVersion":"v1.0","agreedPrice":90000,"depositRequired":10000,"maxParticipants":100}
```

Nhập JSON; số giấy tờ bên dưới chỉ là dữ liệu minh họa:
```json
{"employees":[{"employeeCode":"NV001","patient":{"fullName":"Nhan vien mau","dateOfBirth":"1990-01-01","gender":"MALE","phone":"0901234567","contactEmail":"employee@example.com","address":"TP.HCM","identityType":"CCCD","identityNumber":"000000000001","identityIssuer":"VN"}}]}
```

CSV cùng dữ liệu:
```csv
employeeCode,fullName,dateOfBirth,gender,phone,contactEmail,address,identityType,identityNumber,identityIssuer
NV001,Nhan vien mau,1990-01-01,MALE,0901234567,employee@example.com,TP.HCM,CCCD,000000000001,VN
```

Xếp lịch (ID lấy từ API nhân viên và availability):
```json
{"employees":[{"memberId":1,"booking":{"schedulePublicId":"00000000-0000-0000-0000-000000000002","clinicId":1,"doctorId":1,"startAt":"2026-12-08T01:00:00Z"}}]}
```

Kết quả `data[]`: `{memberId, ticket, errorCode, message}`. Thành công có ticket và hai trường lỗi null;
thất bại có ticket null. HTTP 200 cho batch hợp lệ có kết quả từng người; lỗi toàn request
(sai quyền, body, memberId lặp) trả 4xx trước khi xếp lịch.

## Mã lỗi

| Code | Status | Ý nghĩa |
|---|---|---|
| AUTH_REQUIRED / FORBIDDEN | 401/403 | Chưa đăng nhập / sai quyền, doanh nghiệp |
| COMPANY_NOT_FOUND / CORPORATE_CONTRACT_NOT_FOUND / CONTRACT_PACKAGE_NOT_FOUND / CONTRACT_MEMBER_NOT_FOUND | 404 | Không tìm thấy tài nguyên trong phạm vi |
| COMPANY_DUPLICATE / CORPORATE_CONTRACT_DUPLICATE / CONTRACT_PACKAGE_DUPLICATE | 409 | Trùng mã/số thuế/gói |
| CORPORATE_CONTRACT_INACTIVE | 409 | Doanh nghiệp, hợp đồng hoặc ghi danh chưa/không còn hiệu lực |
| CORPORATE_CONTRACT_LOCKED | 409 | Không sửa điều khoản đã chốt |
| CORPORATE_CONTRACT_CHANGED | 409 | Hợp đồng đã được sửa sau lần đọc có `version` gửi lên |
| CORPORATE_DATE_OUTSIDE_CONTRACT | 409 | Ngày khám ngoài hợp đồng |
| CONTRACT_CAPACITY_EXCEEDED | 409 | Vượt hạn mức |
| CONTRACT_MEMBER_CONFLICT | 409 | Mã nhân viên và hồ sơ không khớp |
| CONTRACT_MEMBER_ALREADY_BOOKED | 409 | Cần xử lý lịch trước khi hủy ghi danh |
| CORPORATE_BOOKING_EXISTS | 409 | Ghi danh đã có lịch khác |
| CORPORATE_IMPORT_INVALID | 400 | Lỗi CSV/hồ sơ theo dòng; toàn bộ file rollback |
| VALIDATION_ERROR | 400 | Body, ngày, tiền hoặc phân trang không hợp lệ |

Lỗi slot/xung đột/tuổi/giới tính dùng lại [mã lỗi booking](booking-api.md). Lỗi tranh chấp DB
trong batch trả CONFLICT cho đúng nhân viên, không lộ SQL hoặc giá trị giấy tờ.

## Kiểm tra

```powershell
.\gradlew.bat test
.\gradlew.bat integrationTest --tests '*CompanyIntegrationTest'
.\gradlew.bat spotlessCheck
```

Integration test dùng PostgreSQL Testcontainers riêng, chạy toàn bộ migration + Hibernate validate,
kiểm tra HTTP/role/ownership, rollback file, nhập/xếp lịch đồng thời, giá/phiên bản snapshot,
thời hạn và tuổi/giới tính. Listener RabbitMQ được tắt trong test doanh nghiệp; test này không
cần RabbitMQ hay cổng thanh toán thật. Dữ liệu test được tạo mới theo UUID, không dùng DB dev.
