# Sprint 5 — Tiến độ doanh nghiệp và báo cáo (Hải)

Phạm vi: CORP-04, REP-05, REP-06, EXT-09. REP-01–04 có bộ đọc vận hành để mọi báo cáo dùng được bộ xuất file chung. Không thay đổi quy trình đặt lịch, thu tiền hoặc đóng lượt khám.

## Endpoint và quyền

| Method | Endpoint | Quyền |
|---|---|---|
| GET | `/api/v1/companies/{companyId}/contracts/{contractId}/progress` | ADMIN hoặc HR đang liên kết doanh nghiệp |
| GET | `.../progress/members?page=1&size=20` | Cùng quyền với tiến độ hợp đồng |
| GET | `/api/v1/reports/{code}` | ADMIN |
| GET | `/api/v1/reports/{code}/export?format=XLSX` | ADMIN |
| GET | `/api/v1/reports/{code}/export?format=PDF` | ADMIN |

companyId/contractId là UUID. HR doanh nghiệp khác hoặc HR bị ngừng liên kết nhận 403, kể cả với hợp đồng đã kết thúc. Role đọc từ tài khoản đăng nhập; không nhận role/userId từ client. HR không được xem hoặc xuất báo cáo Admin.

Response có `Cache-Control: no-store`. JSON dùng ApiResult; lỗi dùng ProblemDetail/code chung. File có Content-Type thực tế, Content-Disposition attachment, tên chứa mã báo cáo và khoảng ngày. Chưa đăng nhập nhận 401; sai quyền nhận 403 trước khi dựng file.

## CORP-04

Progress trả contractId, contractCode, registered, scheduled, completed, notExamined, contractValue, invoicedAmount, paidAmount, generatedAt.

- registered: số bệnh nhân khác nhau có ghi danh ENROLLED trong hợp đồng. Một người đăng ký nhiều gói vẫn chỉ tính một người.
- scheduled: có ít nhất một lịch HELD/CONFIRMED/CHECKED_IN/COMPLETED. Người chỉ có lịch CANCELLED/EXPIRED/NO_SHOW không được tính.
- completed: có ít nhất một lượt khám `medical_visits.status=COMPLETED`, đọc qua ExaminationReportingService. Không suy ra từ trạng thái lịch hẹn; nhiều lượt hoàn tất chỉ tính một người.
- notExamined = registered - completed, gồm người chưa xếp lịch, đang khám, hủy hoặc no-show.
- contractValue: tổng agreed_price của các ghi danh ENROLLED, tính từng gói đã đăng ký. Đây là giá trị dịch vụ đã ghi danh, không phải hạn mức tối đa hợp đồng.
- invoicedAmount: tổng hóa đơn COMPANY đã ISSUED, gồm điều chỉnh, bỏ DRAFT/VOID; đọc qua PaymentReportingService. Đây là phần đã xuất hóa đơn, không phải tiền đã thu. Hóa đơn COMPANY được tạo và phát hành khi đóng hồ sơ khám của lịch theo hợp đồng, bằng giá gói đã thỏa thuận; phí phát sinh do bệnh nhân trả. Lượt đã đóng trước khi có quy tắc này không được lập bù.
- paidAmount: tổng các khoản đã thu trên hóa đơn COMPANY của hợp đồng (ADMIN ghi nhận qua `POST /companies/{companyId}/contracts/{contractId}/payments`).
- Đọc tiến độ không yêu cầu hợp đồng còn ACTIVE và không cập nhật dữ liệu. Hết thời hạn không làm mất số liệu.

Danh sách members trả patientId (UUID), employeeCode, fullName, scheduled, completed và meta phân trang. Sắp cố định theo mã nhân viên rồi ID; không nhận sort tùy ý. Không trả chẩn đoán, kết quả hoặc đơn thuốc cho HR.

## Hợp đồng báo cáo chung

code là REP_01 đến REP_06. Ví dụ:

```text
GET /api/v1/reports/REP_06?fromDate=2026-12-01&toDate=2026-12-16&clinicId=1
GET /api/v1/reports/REP_06/export?fromDate=2026-12-01&toDate=2026-12-16&clinicId=1&format=XLSX
```

```json
{
  "data": {
    "code": "REP_06",
    "title": "Doanh thu theo cơ sở và hình thức thanh toán",
    "filters": {"fromDate":"2026-12-01","toDate":"2026-12-16","clinicId":1},
    "generatedAt": "2026-12-16T04:00:00Z",
    "columns": [{"key":"netRevenue","label":"Doanh thu thuần","type":"MONEY"}],
    "rows": [{"netRevenue":230000}],
    "totals": {"netRevenue":230000}
  }
}
```

columns là schema có thứ tự; rows dùng key tương ứng. Loại cột: TEXT/NUMBER/MONEY/PERCENT. Không cộng tỷ lệ phần trăm; REP_01 tính tỷ lệ tổng theo tổng phút.

Sơn/Phong có thể thay adapter bằng ReportProvider trong module của mình, trả Report với bộ lọc đã chuẩn hóa. Mỗi mã có đúng một provider; thiếu/trùng provider khiến khởi động thất bại. Không import repository/entity của module khác. Thanh toán và tiến độ được đọc qua service công khai của module sở hữu.

## Bộ lọc và cách tính

| Mã | Nội dung | Bộ lọc riêng ngoài ngày |
|---|---|---|
| REP_01 | Lượt khám, phút đã đặt/khả dụng, tỷ lệ lấp đầy | clinicId, specialtyId, doctorId, groupBy=DAY/WEEK/MONTH/YEAR |
| REP_02 | Gói/dịch vụ đặt nhiều nhất, cơ cấu tiền thực thu | clinicId |
| REP_03 | Hủy trễ, no-show chưa thu hồi, người đang hạn chế | clinicId |
| REP_04 | Thẻ hết hạn/sắp hết hạn tại thời điểm xem | Không |
| REP_05 | Nhân viên đã hoàn tất khám theo hợp đồng | companyId, contractId |
| REP_06 | Thu, hoàn, doanh thu thuần theo cơ sở/hình thức | clinicId |

- fromDate/toDate là ngày Việt Nam, gồm hai đầu. Mặc định hôm nay và 29 ngày trước đó; chỉ truyền toDate thì mặc định 30 ngày kết thúc tại toDate. Tuần bắt đầu thứ Hai.
- Timestamp dùng khoảng `[00:00 ngày đầu UTC+7, 00:00 ngày sau ngày cuối UTC+7)`. Đảo ngày, trên 366 ngày, ID không dương hoặc bộ lọc không áp dụng nhận 400 VALIDATION_ERROR.
- REP_01 cộng thời lượng lịch, gồm no-show và HELD chưa hết hạn, bỏ CANCELLED/EXPIRED; sức chứa là tổng phút ô AVAILABLE trong ca chưa hủy. Sức chứa 0 trả tỷ lệ 0. Lượt 20 và 30 phút có trọng số tương ứng.
- REP_02 đếm lượt đặt trong kỳ, bỏ lịch hủy/hết hạn. Tiền thực thu phân bổ theo tỷ lệ phí gốc/phát sinh chưa void trên từng hóa đơn. Làm tròn phát sinh 2 số lẻ, còn lại thuộc phí gốc để tổng khớp tiền thu. Chưa có dòng phí thì toàn bộ thuộc phí gốc. Phần tổng có thêm `packagePercent`, `servicePercent`, `additionalPercent`: tỷ trọng trên doanh thu thuần của gói khám, dịch vụ đặt lẻ và dịch vụ phát sinh (cộng lại đúng 100); doanh thu thuần từ 0 trở xuống thì cả ba bằng 0.
- REP_03 hủy trễ theo lịch sử LATE_CANCELLED. No-show theo vi phạm chưa thu hồi trong kỳ; danh sách còn gồm người đang hạn chế tại thời điểm xem, kể cả vi phạm trước kỳ. Tổng no-show chỉ trong kỳ; tổng đang hạn chế đếm DISTINCT bệnh nhân.
- REP_04 là snapshot hiện tại, không lọc ngày hết hạn theo khoảng ngày. Dùng chính hàm PAT-05: bỏ REVOKED, hết hạn tại now là EXPIRED, còn hạn tối đa 30 ngày là EXPIRING_SOON. Giữ quy tắc 30 ngày của PAT-05, không tự đổi thành tháng lịch.
- REP_05 chỉ đếm người hoàn tất khám trong khoảng ngày; tiến độ chi tiết CORP-04 là toàn lịch sử. Hợp đồng hết hạn vẫn báo cáo.
- REP_06 chỉ cộng payment SUCCEEDED theo paid_at; chỉ trừ refund SUCCEEDED theo refunded_at, gắn hình thức của lần thu gốc. Bỏ PENDING/FAILED/CANCELLED và hóa đơn VOID. UNION ALL thu/hoàn trước tổng hợp tránh nhân tiền khi thanh toán nhiều lần. Hoàn kỳ khác trừ tại kỳ hoàn; doanh thu thuần có thể âm.

Giới hạn: 5.000 dòng, lấy 5.001 để phát hiện vượt và trả 400, không cắt âm thầm. Một hợp đồng tối đa 5.000 người và 20.000 lịch hẹn; REP_05 tối đa 200 hợp đồng/lần để giới hạn đọc chi tiết. Lọc doanh nghiệp/hợp đồng khi vượt. Transaction read-only REPEATABLE_READ, timeout 30 giây giữ nhất quán truy vấn của cùng response.

## Xuất file

- XLSX có tiêu đề, khoảng ngày, thời điểm xuất, bộ lọc, cột và tổng; tiền là ô số. Text ghi bằng setCellValue, không biến thành công thức.
- PDF A4 ngang nhúng Noto Sans (SIL OFL tại resources/fonts), hỗ trợ tiếng Việt, xuống dòng/phân trang và lặp tiêu đề/cột. Bảng rỗng vẫn có tiêu đề/cột/tổng 0 và ghi chú không có dữ liệu.
- File chạy cùng provider/bộ lọc với JSON. Mỗi request lấy snapshot mới; giao dịch thay đổi sau khi xem có thể làm file mới thay đổi theo.

## Kiểm thử

```powershell
.\gradlew.bat test
.\gradlew.bat integrationTest --tests '*ReportingIntegrationTest'
.\gradlew.bat spotlessCheck
```

PostgreSQL Testcontainers riêng với toàn bộ migration; không dùng DB dev. Test bao phủ quyền JSON/file/HR, distinct người qua nhiều gói, hợp đồng hết hạn, mốc ngày thu/hoàn, nhiều hình thức, bỏ giao dịch lỗi/hóa đơn void, tỷ trọng phí phát sinh, phút lấp đầy hỗn hợp và sức chứa 0. Test đọc XLSX/PDF kiểm tra số, tiếng Việt, font nhúng, bảng rỗng, bộ lọc và phân trang.

Nguồn yêu cầu: [task/API contract của Hải Sprint 5](https://docs.google.com/document/d/1hrcWXEJXAhPNpC1sqj0OOQTztpCP4ww6Reczxog_Xl8/edit?tab=t.nbl6yzfnvfc9).
