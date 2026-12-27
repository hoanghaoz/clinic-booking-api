package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** An admin records one bank transfer a company made for several invoices of a contract. */
class CompanyInvoicePaymentIntegrationTest extends AbstractPaymentIntegrationTest {

  private record Contract(long id, UUID publicId, long companyId, String path) {}

  @Test
  void payContract_shouldRecordOnePaymentPerInvoiceAndTakeThemOffTheUnpaidList() {
    Contract contract = contract();
    UUID first = invoice(contract, "100000", "ISSUED");
    UUID second = invoice(contract, "250000", "ISSUED");
    UUID third = invoice(contract, "40000", "ISSUED");
    String admin = tokenOf(user("ADMIN"));
    assertThat(unpaid(contract, admin)).containsExactly(first, second, third);

    var response = pay(contract, admin, List.of(first, second), "350000", "FT26123456");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat((List<?>) data(response).get("receiptCodes")).hasSize(2);
    assertThat(unpaid(contract, admin)).containsExactly(third);
    List<Map<String, Object>> payments = payments(contract);
    assertThat(payments).hasSize(2);
    assertThat(payments)
        .allSatisfy(
            p -> {
              assertThat(p.get("method")).isEqualTo("COMPANY_TRANSFER");
              assertThat(p.get("kind")).isEqualTo("SETTLEMENT");
              assertThat(p.get("status")).isEqualTo("SUCCEEDED");
              assertThat(p.get("provider_reference")).isEqualTo("FT26123456");
              assertThat(p.get("paid_at")).isNotNull();
            });
  }

  @Test
  void payContract_shouldRefuseAnAmountOtherThanTheSumOfTheInvoices() {
    Contract contract = contract();
    UUID invoice = invoice(contract, "100000", "ISSUED");
    String admin = tokenOf(user("ADMIN"));

    var response = pay(contract, admin, List.of(invoice), "90000", "FT1");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(response.getBody().get("code")).isEqualTo("AMOUNT_MISMATCH");
    assertThat(payments(contract)).isEmpty();
  }

  @Test
  void payContract_shouldRefuseAnInvoiceAlreadyPaid() {
    Contract contract = contract();
    UUID invoice = invoice(contract, "100000", "ISSUED");
    String admin = tokenOf(user("ADMIN"));
    pay(contract, admin, List.of(invoice), "100000", "FT1");

    var again = pay(contract, admin, List.of(invoice), "100000", "FT1");

    assertThat(again.getBody().get("code")).isEqualTo("INVOICE_ALREADY_PAID");
    assertThat(payments(contract)).hasSize(1);
  }

  @Test
  void payContract_shouldRecordTheMoneyOnce_whenConfirmedTwiceAtTheSameTime() throws Exception {
    Contract contract = contract();
    UUID invoice = invoice(contract, "100000", "ISSUED");
    String admin = tokenOf(user("ADMIN"));
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Callable<Integer> confirm =
          () -> pay(contract, admin, List.of(invoice), "100000", "FT1").getStatusCode().value();
      List<Future<Integer>> both = pool.invokeAll(List.of(confirm, confirm));

      assertThat(List.of(both.get(0).get(), both.get(1).get())).containsExactlyInAnyOrder(201, 409);
      assertThat(payments(contract)).hasSize(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void payContract_shouldRefuseInvoicesThatAreNotIssuedInvoicesOfThisContract() {
    Contract contract = contract();
    Contract other = contract();
    UUID draft = invoice(contract, "100000", "DRAFT");
    UUID foreign = invoice(other, "100000", "ISSUED");
    String admin = tokenOf(user("ADMIN"));

    for (UUID wrong : List.of(draft, foreign)) {
      var response = pay(contract, admin, List.of(wrong), "100000", "FT1");
      assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(response.getBody().get("code")).isEqualTo("INVOICE_NOT_FOUND");
    }
    assertThat(payments(contract)).isEmpty();
    assertThat(payments(other)).isEmpty();
  }

  @Test
  void progress_shouldSayHowMuchOfTheInvoicedAmountIsPaid() {
    Contract contract = contract();
    UUID first = invoice(contract, "100000", "ISSUED");
    invoice(contract, "250000", "ISSUED");
    String admin = tokenOf(user("ADMIN"));
    pay(contract, admin, List.of(first), "100000", "FT1");

    var progress = data(request(HttpMethod.GET, contract.path() + "/progress", admin, null));

    assertThat(new BigDecimal(progress.get("invoicedAmount").toString()))
        .isEqualByComparingTo("350000");
    assertThat(new BigDecimal(progress.get("paidAmount").toString()))
        .isEqualByComparingTo("100000");
    var report =
        data(
            request(
                HttpMethod.GET,
                "/api/v1/reports/REP_05?contractId=" + contract.publicId(),
                admin,
                null));
    Map<?, ?> row = (Map<?, ?>) ((List<?>) report.get("rows")).getFirst();
    assertThat(new BigDecimal(row.get("paidAmount").toString())).isEqualByComparingTo("100000");
  }

  @Test
  void cancelTransfer_shouldPutEveryInvoiceOfItBackOnTheUnpaidList() {
    Contract contract = contract();
    UUID first = invoice(contract, "100000", "ISSUED");
    UUID second = invoice(contract, "250000", "ISSUED");
    long adminId = user("ADMIN");
    String admin = tokenOf(adminId);
    pay(contract, admin, List.of(first, second), "350000", "FT9");
    assertThat(payments(contract))
        .allSatisfy(p -> assertThat(p.get("recorded_by_user_id")).isEqualTo(adminId));

    var response = cancelTransfer(contract, admin, "FT9");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(new BigDecimal(data(response).get("amount").toString()))
        .isEqualByComparingTo("350000");
    assertThat(unpaid(contract, admin)).containsExactly(first, second);
    assertThat(payments(contract))
        .allSatisfy(
            p -> {
              assertThat(p.get("status")).isEqualTo("CANCELLED");
              assertThat(p.get("cancelled_by_user_id")).isEqualTo(adminId);
              assertThat(p.get("cancel_reason")).isEqualTo("Nhập nhầm");
            });
    assertThat(cancelTransfer(contract, admin, "FT9").getBody().get("code"))
        .isEqualTo("TRANSFER_NOT_FOUND");
  }

  @Test
  void payContract_shouldRefuseABankReferenceAlreadyRecordedForTheContract() {
    Contract contract = contract();
    UUID first = invoice(contract, "100000", "ISSUED");
    UUID second = invoice(contract, "100000", "ISSUED");
    String admin = tokenOf(user("ADMIN"));
    pay(contract, admin, List.of(first), "100000", "FT7");

    var response = pay(contract, admin, List.of(second), "100000", "FT7");

    assertThat(response.getBody().get("code")).isEqualTo("BANK_REFERENCE_USED");
    assertThat(payments(contract)).hasSize(1);
  }

  private ResponseEntity<Map<String, Object>> cancelTransfer(
      Contract contract, String token, String reference) {
    return request(
        HttpMethod.POST,
        contract.path() + "/payments/cancel",
        token,
        Map.of("bankReference", reference, "reason", "Nhập nhầm"));
  }

  @Test
  void payments_shouldBeForAdminsOnly() {
    Contract contract = contract();
    UUID invoice = invoice(contract, "100000", "ISSUED");

    for (String role : List.of("COMPANY", "MEDICAL_STAFF", "PATIENT")) {
      String token = tokenOf(user(role));
      assertThat(pay(contract, token, List.of(invoice), "100000", "FT1").getStatusCode().value())
          .isEqualTo(403);
      assertThat(
              request(HttpMethod.GET, contract.path() + "/unpaid-invoices", token, null)
                  .getStatusCode()
                  .value())
          .isEqualTo(403);
    }
    assertThat(payments(contract)).isEmpty();
  }

  private Contract contract() {
    String tag = UUID.randomUUID().toString().substring(0, 12);
    UUID companyPublicId = UUID.randomUUID();
    long company =
        jdbc.queryForObject(
            """
            insert into companies (public_id, code, tax_code, name, address)
            values (?, ?, ?, 'Công ty thử', 'Địa chỉ') returning id
            """,
            Long.class,
            companyPublicId,
            "CO-" + tag,
            "TAX-" + tag);
    UUID publicId = UUID.randomUUID();
    long id =
        jdbc.queryForObject(
            """
            insert into corporate_contracts (public_id, code, company_id, starts_on, ends_on,
              status, created_by_user_id)
            values (?, ?, ?, current_date, current_date + 30, 'ACTIVE', ?) returning id
            """,
            Long.class,
            publicId,
            "HDKD-" + tag,
            company,
            user("ADMIN"));
    return new Contract(
        id, publicId, company, "/api/v1/companies/" + companyPublicId + "/contracts/" + publicId);
  }

  private UUID invoice(Contract contract, String total, String status) {
    Booked booked = book(100000);
    UUID publicId = UUID.randomUUID();
    jdbc.update(
        """
        insert into invoices (public_id, code, appointment_id, payer, company_id, contract_id,
          buyer_name_snapshot, subtotal, total_amount, status, issued_at)
        values (?, ?, ?, 'COMPANY', ?, ?, 'Công ty thử', ?, ?, ?,
          case when ? = 'ISSUED' then now() end)
        """,
        publicId,
        "HD-" + publicId.toString().replace("-", ""),
        booked.id(),
        contract.companyId(),
        contract.id(),
        new BigDecimal(total),
        new BigDecimal(total),
        status,
        status);
    return publicId;
  }

  private ResponseEntity<Map<String, Object>> pay(
      Contract contract, String token, List<UUID> invoices, String amount, String reference) {
    return request(
        HttpMethod.POST,
        contract.path() + "/payments",
        token,
        Map.of(
            "invoicePublicIds",
            invoices,
            "amount",
            new BigDecimal(amount),
            "bankReference",
            reference));
  }

  private List<UUID> unpaid(Contract contract, String token) {
    var response = request(HttpMethod.GET, contract.path() + "/unpaid-invoices", token, null);
    List<UUID> ids = new ArrayList<>();
    for (Object row : (List<?>) response.getBody().get("data")) {
      ids.add(UUID.fromString((String) ((Map<?, ?>) row).get("publicId")));
    }
    return ids;
  }

  private List<Map<String, Object>> payments(Contract contract) {
    return jdbc.queryForList(
        """
        select p.* from payments p join invoices v on v.id = p.invoice_id
        where v.contract_id = ? order by p.id
        """,
        contract.id());
  }
}
