package com.se100.clinic.company;

import com.se100.clinic.payment.CompanyInvoiceDtos.CancelTransferRequest;
import com.se100.clinic.payment.CompanyInvoiceDtos.CompanyTransfer;
import com.se100.clinic.payment.CompanyInvoiceDtos.CompanyTransferRequest;
import com.se100.clinic.payment.CompanyInvoiceDtos.UnpaidInvoice;
import com.se100.clinic.payment.CompanyInvoiceService;
import com.se100.clinic.shared.PageParams;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Sort;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/companies/{companyId}/contracts/{contractId}")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Doanh nghiệp thanh toán hóa đơn")
@RequiredArgsConstructor
class CompanyPaymentController {
  private final CompanyService companies;
  private final CorporateContractRepository contracts;
  private final CompanyInvoiceService invoices;

  @GetMapping("/unpaid-invoices")
  @Operation(summary = "Hóa đơn đã phát hành mà doanh nghiệp chưa trả, cũ trước")
  ResponseEntity<ApiResult<List<UnpaidInvoice>>> unpaid(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @ParameterObject PageParams page,
      Authentication auth) {
    Long contract = contract(companyId, contractId, auth);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(invoices.unpaid(contract, page.toPageable(Set.of(), Sort.unsorted()))));
  }

  @PostMapping("/payments")
  @Operation(
      summary = "Ghi nhận một lần chuyển khoản của doanh nghiệp cho nhiều hóa đơn",
      description = "Số tiền phải đúng bằng tổng các hóa đơn đã chọn.")
  ResponseEntity<ApiResult<CompanyTransfer>> pay(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @Valid @RequestBody CompanyTransferRequest request,
      Authentication auth) {
    Long contract = contract(companyId, contractId, auth);
    CompanyTransfer transfer =
        invoices.recordTransfer(contract, request, companies.actor(auth.getName()).userId());
    return ResponseEntity.created(
            URI.create("/api/v1/companies/" + companyId + "/contracts/" + contractId + "/progress"))
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(transfer));
  }

  @PostMapping("/payments/cancel")
  @Operation(
      summary = "Hủy một lần chuyển khoản ghi nhầm theo mã giao dịch",
      description = "Mọi hóa đơn của lần đó trở lại chưa trả; người hủy và lý do được lưu.")
  ResponseEntity<ApiResult<CompanyTransfer>> cancel(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @Valid @RequestBody CancelTransferRequest request,
      Authentication auth) {
    Long contract = contract(companyId, contractId, auth);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(
            ApiResult.of(
                invoices.cancelTransfer(
                    contract, request, companies.actor(auth.getName()).userId())));
  }

  /** The internal id of the contract, after checking it belongs to the company. */
  private Long contract(UUID companyId, UUID contractId, Authentication auth) {
    companies.contract(companyId, contractId, companies.actor(auth.getName()));
    return contracts.findByPublicId(contractId).orElseThrow().getId();
  }
}
