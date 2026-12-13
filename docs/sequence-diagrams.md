# Sequence diagram: đặt lịch và khám bệnh

Các sơ đồ dưới đây vẽ theo **code đang chạy** (không phải thiết kế dự kiến như
[`patient-flow.md`](patient-flow.md)). Tên trong ngoặc là class hoặc endpoint thật để dễ đối chiếu.
Phần chưa nối vào luồng được ghi riêng ở [mục 9](#9-chưa-nối-vào-luồng).

Cách đọc: mũi tên liền là gọi đồng bộ trong cùng transaction, mũi tên đứt là kết quả trả về hoặc
việc chạy nền. Module chỉ gọi nhau qua `Service` công khai, hoặc qua event/outbox, đúng quy tắc ở
[README](../README.md#kiến-trúc--quy-tắc-module).

| # | Luồng | Ai bắt đầu |
|---|---|---|
| 1 | [Tìm giờ và đặt lịch online](#1-tìm-giờ-và-đặt-lịch-online) | Bệnh nhân |
| 2 | [Trả tiền cọc qua VNPAY](#2-trả-tiền-cọc-qua-vnpay) | Bệnh nhân, VNPAY |
| 3 | [Hết hạn giữ chỗ](#3-hết-hạn-giữ-chỗ-khi-chưa-trả-cọc) | Job nền |
| 4 | [Hủy và đổi lịch](#4-hủy-và-đổi-lịch) | Bệnh nhân hoặc nhân viên quầy |
| 5 | [Gửi thông báo qua outbox](#5-gửi-thông-báo-xác-nhận-qua-outbox) | Hệ thống |
| 6 | [Tiếp nhận tại quầy](#6-tiếp-nhận-tại-quầy) | Nhân viên y tế |
| 7 | [Bác sĩ khám](#7-bác-sĩ-khám-chỉ-định-kết-quả-đơn-thuốc) | Bác sĩ, phòng chức năng |
| 8 | [Bệnh nhân xem kết quả](#8-bệnh-nhân-xem-kết-quả) | Bệnh nhân |

## 1. Tìm giờ và đặt lịch online

`GET /appointments/availability`, `POST /appointments` (`AppointmentBookingService`). Một transaction
duy nhất: khóa ghi trên ca khám rồi mới ghi giữ chỗ, nên hai người đặt cùng một khung giờ thì chỉ
một người thành công (unique index `appointment_slots(slot_id) WHERE released_at IS NULL`).

```mermaid
sequenceDiagram
    autonumber
    actor BN as Bệnh nhân (FE)
    participant BK as AppointmentBookingService
    participant PT as patient
    participant VI as violation
    participant CA as catalog
    participant SC as schedule
    participant RS as AppointmentReservationService
    participant DB as PostgreSQL
    participant OB as OutboxService

    BN->>BK: GET availability (cơ sở, ngày, chuyên khoa, gói hoặc dịch vụ)
    BK->>PT: forUser: lấy hồ sơ, hạng bệnh nhân
    BK->>VI: restrictedUntil: có đang bị khóa đặt lịch không
    BK->>SC: findForSpecialties: ca OPEN và khung giờ còn trống
    BK-->>BN: Danh sách ca, khung giờ, giá theo hạng bệnh nhân

    BN->>BK: POST /appointments (ca, bác sĩ, startAt, gói + phiên bản hoặc dịch vụ)
    BK->>PT: lockForUser: khóa hồ sơ bệnh nhân
    BK->>CA: lockPackageForBooking hoặc lockServiceForBooking
    BK->>SC: lockForBooking: khóa ghi ca khám
    Note over BK: Kiểm tra: không bị khóa, giờ chưa qua, tối đa 30 ngày với hạng PERSONAL,<br/>đúng chuyên khoa, giới tính và tuổi hợp lệ, không trùng giờ,<br/>không có lịch ở cơ sở khác trong cùng ca
    BK->>BK: Tạo Appointment (mã AP-..., băm QR, chốt giá và chính sách hủy)
    alt Tỷ lệ cọc lớn hơn 0 và số cọc sau làm tròn lớn hơn 0
        BK->>BK: status = HELD, holdExpiresAt = hạn giữ chỗ
    else Không cần cọc
        BK->>BK: status = CONFIRMED
    end
    BK->>DB: save appointment
    BK->>RS: reserve(appointmentId)
    RS->>SC: lockSlotsForBooking: khóa các slot phủ khoảng giờ
    RS->>DB: insert appointment_slots
    alt Slot đã có người giữ (unique violation)
        RS-->>BK: 409 SLOT_OCCUPIED, rollback toàn bộ
        BK-->>BN: 409 SLOT_OCCUPIED
    else Giữ chỗ thành công
        BK->>DB: ghi appointment_histories (CREATED)
        opt Lịch đã CONFIRMED
            BK->>OB: createOutboxMessage(APPOINTMENT_CONFIRMED)
        end
        BK-->>BN: 201 Ticket (status, QR, depositRequired, holdExpiresAt)
    end
```

Đặt tại quầy (`POST /appointments/manage`, `MEDICAL_STAFF`) đi cùng đường `book(...)` nhưng bỏ qua
kiểm tra khóa đặt lịch online và **không bao giờ giữ cọc**: lịch luôn `CONFIRMED` ngay. Lịch doanh
nghiệp (`bookCorporate`) cũng vậy, giá và cọc lấy theo hợp đồng.

## 2. Trả tiền cọc qua VNPAY

Chỉ có khi `DEPOSIT_PERCENT` lớn hơn 0 (mặc định 0). Tiền chỉ được tin khi **VNPAY gọi IPN có chữ
ký** hoặc khi job hỏi lại VNPAY. Trang return của FE chỉ đọc trạng thái đã ghi.

```mermaid
sequenceDiagram
    autonumber
    actor BN as Bệnh nhân (FE)
    participant PY as PaymentService
    participant DP as AppointmentDepositService
    participant VN as VNPAY
    participant IPN as VnpayIpnService
    participant ST as VnpaySettlementService
    participant RQ as RefundQueue
    participant OB as OutboxService
    participant JB as PaymentQueryJob

    BN->>PY: POST /payments/vnpay (appointmentPublicId)
    PY->>DP: lockForDeposit: khóa lịch, tính hạn trả cọc
    DP-->>PY: DepositRequest (giá, cọc, payBefore)
    PY->>PY: Còn phải trả = cọc - đã nhận + đã hoàn
    alt Đã trả đủ
        PY-->>BN: 409 DEPOSIT_ALREADY_PAID
    else Còn thiếu
        PY->>PY: Lưu Invoice (nếu chưa có) và Payment PENDING, hạn tối đa 15 phút
        PY-->>BN: 201 paymentUrl (đã ký), amount, expiresAt
        BN->>VN: Chuyển trình duyệt tới paymentUrl và thanh toán
    end

    VN->>IPN: GET /payments/vnpay/ipn (vnp_*, máy chủ gọi máy chủ)
    IPN->>IPN: Kiểm chữ ký, tìm giao dịch, so số tiền
    IPN->>ST: settle(payment, result)
    alt Kết quả thành công
        ST->>DP: lockForSettlement: khóa bệnh nhân rồi lịch
        alt Lịch đã CANCELLED hoặc EXPIRED, hoặc giờ không còn trống
            ST->>RQ: Hoàn toàn bộ (tiền về khi lịch không còn nhận)
        else Đã có đủ cọc từ trước
            ST->>RQ: Hoàn toàn bộ (OVERPAYMENT)
        else Đủ cọc sau lần này
            ST->>DP: confirmPaidHold: HELD thành CONFIRMED, xóa holdExpiresAt
            DP->>OB: createOutboxMessage(APPOINTMENT_CONFIRMED)
        end
    else Thất bại
        ST->>ST: Payment PENDING thành FAILED, hoặc giữ PENDING nếu đáng ngờ
    end
    IPN-->>VN: RspCode, Message

    VN-->>BN: Chuyển về VNP_RETURN_URL của FE
    BN->>PY: GET /payments/vnpay/return (nguyên query vnp_*)
    PY-->>BN: status, amount, refund đã ghi trong DB (không ghi gì thêm)

    Note over JB,VN: Dự phòng khi IPN không tới
    JB->>VN: Hỏi kết quả các Payment PENDING (lần đầu sau 5 phút, thưa dần tới 24 giờ)
    JB->>ST: settle, hoặc cancelUnpaid nếu VNPAY không thấy khoản nào
```

## 3. Hết hạn giữ chỗ khi chưa trả cọc

`HoldExpiryJob` chạy mỗi phút. Slot chỉ được nhả sau `holdExpiresAt` cộng thời gian ân hạn
(`holdGrace`), để một khoản cọc trả sát hạn kịp về.

```mermaid
sequenceDiagram
    autonumber
    participant JB as HoldExpiryJob
    participant HS as AppointmentHoldService
    participant SC as ScheduleService
    participant DB as PostgreSQL
    participant RS as AppointmentReservationService

    JB->>HS: overdueHolds: lịch HELD quá hạn + ân hạn
    loop Mỗi lịch, một transaction riêng
        JB->>HS: expire(appointmentId)
        HS->>SC: lockForBookingChange: khóa ca trước
        HS->>DB: Khóa dòng appointment (for update)
        alt Không còn là hold quá hạn (vừa được thanh toán)
            HS-->>JB: false, không đổi gì
        else Vẫn quá hạn
            HS->>DB: status = EXPIRED, ghi appointment_histories (EXPIRED)
            HS->>RS: release: released_at cho các slot
            HS-->>JB: true
        end
    end
```

## 4. Hủy và đổi lịch

`PATCH /appointments/me/{id}` (bệnh nhân) và `PATCH /appointments/manage/{id}` (nhân viên quầy), cùng
đi qua `AppointmentManagementService.change`. Hoàn cọc tách ra bằng domain event để module
`appointment` không gọi `payment`.

```mermaid
sequenceDiagram
    autonumber
    actor U as Bệnh nhân hoặc nhân viên
    participant MG as AppointmentManagementService
    participant SC as ScheduleService
    participant RS as AppointmentReservationService
    participant DB as PostgreSQL
    participant EV as ApplicationEventPublisher
    participant PL as AppointmentCancelledListener
    participant RQ as RefundQueue
    participant RJ as RefundJob
    participant VN as VNPAY

    U->>MG: PATCH (action CANCEL, RESCHEDULE hoặc CONFIRM)
    MG->>MG: Kiểm quyền: chủ lịch, hoặc nhân viên thuộc cơ sở
    MG->>SC: lockForBookingChange (ca cũ và ca mới, theo thứ tự id)
    MG->>DB: Khóa dòng appointment
    Note over MG: Chỉ xử lý lịch chưa đến giờ, đang CONFIRMED<br/>hoặc HELD còn hạn. Quá mốc 24 giờ là "muộn"
    alt CANCEL
        MG->>DB: status = CANCELLED, history CANCELLED hoặc LATE_CANCELLED
        MG->>RS: release: nhả slot
        MG->>EV: publish AppointmentCancelled (hoàn 100% nếu phòng khám hủy, 0% nếu bệnh nhân hủy muộn, còn lại theo chính sách)
        EV->>PL: BEFORE_COMMIT: refundDeposits
        PL->>RQ: Ghi yêu cầu hoàn cho từng khoản cọc đã nhận (cùng transaction)
        MG-->>U: 200 Detail
        RJ->>VN: Gửi yêu cầu hoàn tiền (job nền, có hỏi lại kết quả)
    else RESCHEDULE
        alt Bệnh nhân tự đổi nhưng đã quá mốc 24 giờ
            MG-->>U: 409 APPOINTMENT_NOT_BOOKABLE, liên hệ nhân viên
        else Hợp lệ
            MG->>MG: Cùng chuyên khoa, validateMovedBooking
            MG->>RS: move: nhả slot cũ, giữ slot mới
            MG->>DB: history RESCHEDULED
            MG-->>U: 200 Detail
        end
    else CONFIRM (chỉ nhân viên)
        MG->>RS: reserve nếu chưa có slot
        MG->>DB: status = CONFIRMED, history CONFIRMED
        MG->>MG: notifyConfirmed: ghi outbox
        MG-->>U: 200 Detail
    end
```

Vắng hẹn: nhân viên gọi `POST /appointments/manage/{id}/no-show` sau giờ kết thúc của lịch
`CONFIRMED`. Lịch chuyển `NO_SHOW` và `PatientViolationService.recordNoShow` ghi vi phạm. Từ lần
vắng thứ 4 trong 6 tháng, bệnh nhân bị khóa đặt lịch online 3 tháng và nhận thông báo in-app
`BOOKING_RESTRICTED`.

## 5. Gửi thông báo xác nhận qua outbox

Thông báo không gửi trong transaction đặt lịch. Message được ghi cùng transaction vào bảng outbox,
nên đặt lịch xong mà RabbitMQ đang chết thì thông báo vẫn được gửi sau.

```mermaid
sequenceDiagram
    autonumber
    participant AP as appointment
    participant OB as OutboxService
    participant DB as PostgreSQL (outbox)
    participant WK as OutboxWorker
    participant MQ as RabbitMQ
    participant LS as AppointmentConfirmListener
    participant DS as NotificationDispatcher
    participant EM as Email (Mailpit)
    participant IA as In-app

    AP->>OB: createOutboxMessage (cùng transaction với lịch hẹn)
    OB->>DB: insert outbox_messages
    loop Mỗi phút, tối đa 50 message mỗi lô
        WK->>DB: Nhận lô message chưa gửi
        WK->>MQ: send (publisher confirm)
        alt Broker xác nhận
            WK->>DB: Đánh dấu đã gửi
        else Nack, lỗi hoặc không phản hồi sau 5 giây
            WK->>DB: Lên lịch gửi lại
        end
    end
    MQ->>LS: APPOINTMENT_CONFIRMED_QUEUE
    LS->>DS: dispatch(NotificationRequest)
    DS->>EM: Gửi email
    DS->>IA: Ghi thông báo in-app
    Note over DS: Một kênh lỗi thì kênh kia vẫn gửi,<br/>sau đó ném lỗi để message được thử lại.<br/>Kênh đã gửi bỏ qua nhờ dedup key
```

## 6. Tiếp nhận tại quầy

`GET /receptions/lookup` rồi `POST /receptions` (`ReceptionService`, `MEDICAL_STAFF` đang `WORKING`
và được phân công cơ sở). Khóa dòng lịch hẹn cùng `UNIQUE(appointment_id)` trên `medical_visits`
nên bấm hai lần chỉ tạo một phiếu.

```mermaid
sequenceDiagram
    autonumber
    actor LT as Nhân viên quầy
    participant RC as ReceptionService
    participant AP as appointment
    participant PT as patient
    participant DB as PostgreSQL

    LT->>RC: GET lookup (một trong: qr, appointmentCode, phone, identityNumber)
    RC->>AP: findByQr (khi quét QR, kiểm tra đúng cơ sở)
    RC->>PT: Hồ sơ, tiền sử, trạng thái thẻ
    RC-->>LT: Bệnh nhân, lịch hẹn, cảnh báo thẻ, đúng giờ hay trễ

    LT->>RC: POST /receptions (appointmentPublicId, roomAssignments tùy chọn)
    RC->>DB: Khóa dòng appointment (for update)
    alt Đã có phiếu hoặc đã CHECKED_IN
        RC-->>LT: 409 APPOINTMENT_ALREADY_CHECKED_IN
    else Không phải CONFIRMED
        RC-->>LT: 409 APPOINTMENT_NOT_RECEIVABLE
    else Không phải hôm nay, ca đã kết thúc, cơ sở hoặc phòng đóng, thẻ REVOKED
        RC-->>LT: 409 APPOINTMENT_NOT_TODAY, SHIFT_ALREADY_ENDED, CLINIC_NOT_OPEN, PATIENT_CARD_REVOKED
    else Đủ điều kiện (thẻ sắp hết hạn hoặc đã hết hạn vẫn cho vào, kèm cảnh báo)
        RC->>DB: appointment CONFIRMED thành CHECKED_IN
        RC->>DB: insert medical_visits (WAITING, mã PTN-...)
        loop Mỗi hạng mục của gói hoặc dịch vụ, mỗi lần thực hiện
            alt Lần thứ nhất
                RC->>DB: insert medical_orders (WAITING), gán phòng, cấp số thứ tự
            else Các lần sau
                RC->>DB: insert medical_orders (ORDERED), chưa phân phòng
            end
        end
        RC-->>LT: 201 phiếu tiếp nhận, các hạng mục đã phân luồng
    end
```

Hạng mục `CLINICAL` vào phòng khám của ca bác sĩ. Hạng mục cận lâm sàng vào phòng chức năng ít người
chờ nhất, hoặc theo `roomAssignments` do nhân viên chọn, và đổi lại được bằng
`PUT /receptions/{visit}/orders/{order}/routing`.

## 7. Bác sĩ khám, chỉ định, kết quả, đơn thuốc

Module `examination`. Mọi thao tác của bác sĩ đi qua `VisitAccess.requireOwned` (bác sĩ khác nhận
`403 VISIT_NOT_ASSIGNED`) và `requireOpen` (hồ sơ đã đóng nhận `409 VISIT_CLOSED`).

```mermaid
sequenceDiagram
    autonumber
    actor BS as Bác sĩ
    actor PCN as Phòng chức năng
    participant EX as ExaminationService
    participant CO as ClinicalOrderService
    participant IV as InvoiceChargeService
    participant SM as VisitSummaryService
    participant RX as PrescriptionService
    participant DB as PostgreSQL

    BS->>EX: GET /medical-visits/my-queue
    EX-->>BS: Bệnh nhân đã tiếp nhận, theo thứ tự tiếp nhận
    BS->>EX: POST /{visit}/start
    EX->>DB: WAITING thành IN_PROGRESS, gán bác sĩ khám chính
    BS->>EX: GET /{visit}/patient-history
    EX-->>BS: Tiền sử, tối đa 20 lượt khám cũ, kết quả đã duyệt

    BS->>EX: PUT /{visit}/examination (version, triệu chứng, chẩn đoán, sinh hiệu)
    alt version cũ hơn bản đã lưu
        EX-->>BS: 409 VISIT_VERSION_CONFLICT
    else Khớp version
        EX->>DB: Ghi phần khám (optimistic lock)
    end

    opt Cần chỉ định thêm
        BS->>CO: POST /{visit}/orders (itemPublicId)
        CO->>DB: insert medical_orders (nguồn ADDITIONAL)
        CO->>IV: addAdditionalCharge: thêm dòng vào hóa đơn DRAFT, cùng transaction
    end

    PCN->>CO: PUT /medical-orders/{order}/result
    CO->>DB: Kết quả DRAFT, order COMPLETED
    BS->>CO: POST /medical-orders/{order}/result/verify
    CO->>DB: Kết quả DRAFT thành VERIFIED
    opt Bệnh nhân không làm theo dặn chuẩn bị
        BS->>CO: POST /medical-orders/{order}/defer (lý do)
        CO->>DB: order DEFERRED, ghi vi phạm PREPARATION_NOT_FOLLOWED
    end

    BS->>SM: PUT /{visit}/summary (chẩn đoán xác định, kết luận, ngày tái khám)
    BS->>SM: POST /{visit}/summary/issue
    alt Thiếu chẩn đoán hoặc kết luận
        SM-->>BS: 400 SUMMARY_INCOMPLETE
    else Còn hạng mục chưa có kết quả đã duyệt
        SM-->>BS: 409 RESULTS_PENDING (liệt kê hạng mục)
    else Đủ điều kiện
        SM->>DB: Kết quả VERIFIED thành RELEASED, summary ISSUED
    end

    BS->>RX: PUT /{visit}/prescription (danh sách thuốc, kèm dị ứng để đối chiếu)
    BS->>RX: POST /{visit}/prescription/issue
    RX->>DB: prescription ISSUED, ghi prescribedAt
```

Kết quả đã `RELEASED` không bị ghi đè: bác sĩ phụ trách đính chính và nội dung cũ được giữ trong
`result_history`. Nhân viên phòng chức năng chỉ nhập được kết quả của hạng mục thuộc cơ sở mình.

## 8. Bệnh nhân xem kết quả

`GET /medical-visits/me` và `/me/{publicId}` (`PatientVisitService`, `PATIENT`). Bệnh nhân chỉ thấy
những gì bác sĩ đã công bố.

```mermaid
sequenceDiagram
    autonumber
    actor BN as Bệnh nhân (FE)
    participant PV as PatientVisitService
    participant PT as patient
    participant DB as PostgreSQL

    BN->>PV: GET /medical-visits/me
    PV->>PT: forUser: hồ sơ bệnh nhân của tài khoản
    PV->>DB: Lượt khám của chính bệnh nhân, trừ lượt đã hủy
    PV-->>BN: Danh sách (mới nhất trước)

    BN->>PV: GET /medical-visits/me/{publicId}
    alt Không có hoặc không phải của mình
        PV-->>BN: 404 VISIT_NOT_FOUND
    else Của mình
        PV-->>BN: Lượt khám, các chỉ định không bị hủy,<br/>kết quả chỉ khi đã RELEASED,<br/>summary chỉ khi đã ISSUED,<br/>đơn thuốc chỉ khi đã ISSUED
    end
```

## 9. Chưa nối vào luồng

Những bước trong [`patient-flow.md`](patient-flow.md) mà **code chưa làm**, để sơ đồ ở trên không bị
hiểu là đã đủ:

- Lượt khám chưa tự chuyển sang `AWAITING_RESULTS` hoặc `COMPLETED`, và lịch hẹn chưa chuyển sang
  `COMPLETED`. Chỉ `WAITING` sang `IN_PROGRESS` (bác sĩ mở hồ sơ) có code. Khi lập phiếu kết quả
  hồ sơ vẫn `IN_PROGRESS`.
- Chi phí phát sinh chỉ được ghi vào hóa đơn `DRAFT`. Chưa có API thanh toán chi phí khám, quyết
  toán hay xuất hóa đơn.
- Vắng hẹn là thao tác tay của nhân viên (`/no-show`). `NoShowSweepJob` mới là khung, chưa có
  logic tự quét cuối ngày.
- Chưa có danh sách chờ (`AppointmentWaitlist` mới là entity) và chưa có hẹn tái khám tự tạo.
- Tiền cọc chưa chạy thử với sandbox VNPAY, chỉ test với VNPAY giả (xem
  [`FE-guide/payments.md`](FE-guide/payments.md)).
- Hủy lịch chưa gửi thông báo cho bệnh nhân. Chỉ có thông báo xác nhận lịch, nhắc thẻ sắp hết hạn
  và khóa đặt lịch.
