package com.se100.clinic.company;

import com.se100.clinic.appointment.AppointmentDepositService;
import com.se100.clinic.examination.VisitCompleted;
import com.se100.clinic.payment.InvoiceChargeService;
import com.se100.clinic.payment.InvoiceChargeService.CompanyBuyer;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Bills the company for a visit its contract covers (CORP-04). It runs inside the transaction that
 * closes the visit, so a visit is never closed without its company invoice.
 */
@Component
@RequiredArgsConstructor
class CorporateVisitBilling {

  private final AppointmentDepositService appointments;
  private final ContractMemberRepository members;
  private final InvoiceChargeService invoices;

  @EventListener
  void on(VisitCompleted visit) {
    appointments
        .corporatePrice(visit.appointmentId())
        .ifPresent(
            visitPrice -> {
              CorporateContract contract =
                  members
                      .findById(visitPrice.contractMemberId())
                      .orElseThrow()
                      .getContractPackage()
                      .getContract();
              Company company = contract.getCompany();
              invoices.issueCompanyInvoice(
                  visit.appointmentId(),
                  new CompanyBuyer(
                      company.getId(),
                      contract.getId(),
                      company.getName(),
                      company.getAddress(),
                      company.getTaxCode()),
                  visitPrice.price(),
                  visit.completedAt());
            });
  }
}
