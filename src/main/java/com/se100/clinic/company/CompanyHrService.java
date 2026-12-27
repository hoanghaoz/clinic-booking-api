package com.se100.clinic.company;

import com.se100.clinic.auth.AccountProvisioningService;
import com.se100.clinic.auth.AuthDtos.ProvisionedAccount;
import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.company.CompanyDtos.Actor;
import com.se100.clinic.company.CompanyDtos.CompanyResponse;
import com.se100.clinic.company.CompanyDtos.ContractResponse;
import com.se100.clinic.company.CompanyDtos.HrAccount;
import com.se100.clinic.company.CompanyDtos.RepresentativeRequest;
import com.se100.clinic.company.enums.CompanyStatus;
import com.se100.clinic.company.enums.CorporateContractStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The HR accounts an admin opens for a company once a contract is signed. */
@Service
class CompanyHrService {

  private final CompanyService companies;
  private final CompanyRepository repository;
  private final CompanyUserRepository links;
  private final AccountProvisioningService accounts;
  private final Clock clock;
  private final String webUrl;

  CompanyHrService(
      CompanyService companies,
      CompanyRepository repository,
      CompanyUserRepository links,
      AccountProvisioningService accounts,
      Clock clock,
      @Value("${app.web.base-url}") String webUrl) {
    this.companies = companies;
    this.repository = repository;
    this.links = links;
    this.accounts = accounts;
    this.clock = clock;
    this.webUrl = webUrl;
  }

  /** Opens the HR account, or finds it again for a later contract, and links it to the company. */
  @Transactional
  ProvisionedAccount open(UUID companyId, UUID contractId, String email, Actor actor) {
    requireAdmin(actor);
    requireSigned(
        companies.get(companyId, actor), companies.contract(companyId, contractId, actor));
    ProvisionedAccount account = accounts.companyAccount(email);
    companies.representative(companyId, new RepresentativeRequest(account.username(), true), actor);
    return account;
  }

  @Transactional(readOnly = true)
  List<HrAccount> list(UUID companyId, Actor actor) {
    requireAdmin(actor);
    companies.get(companyId, actor);
    Map<Long, Boolean> active =
        links.findByIdCompanyId(internalId(companyId)).stream()
            .collect(Collectors.toMap(link -> link.getId().getUserId(), CompanyUser::isActive));
    return accounts.describe(active.keySet()).stream()
        .map(
            a ->
                new HrAccount(
                    a.userId(), a.username(), a.email(), a.emailVerified(), active.get(a.userId())))
        .toList();
  }

  @Transactional(readOnly = true)
  byte[] handover(UUID companyId, UUID contractId, Long userId, Actor actor) {
    requireAdmin(actor);
    CompanyResponse company = companies.get(companyId, actor);
    ContractResponse contract = companies.contract(companyId, contractId, actor);
    requireSigned(company, contract);
    HrAccount account =
        list(companyId, actor).stream()
            .filter(a -> a.userId().equals(userId) && a.active())
            .findFirst()
            .orElseThrow(
                () ->
                    new NotFoundException(
                        CompanyErrorCode.COMPANY_HR_ACCOUNT_NOT_FOUND,
                        "Tài khoản này không phải tài khoản HR đang liên kết với doanh nghiệp"));
    return HandoverPdf.render(
        new HandoverPdf.Handover(
            company.name(),
            company.taxCode(),
            company.address(),
            company.contactName(),
            contract.code(),
            contract.startsOn(),
            contract.endsOn(),
            account.username(),
            account.email(),
            webUrl,
            LocalDate.now(clock)));
  }

  private Long internalId(UUID companyId) {
    return repository.findByPublicId(companyId).orElseThrow().getId();
  }

  /** Signed and not over; the contract does not have to have started yet. */
  private void requireSigned(CompanyResponse company, ContractResponse contract) {
    if (company.status() != CompanyStatus.ACTIVE
        || contract.status() != CorporateContractStatus.ACTIVE
        || contract.endsOn().isBefore(LocalDate.now(clock))) {
      throw new ConflictException(
          CompanyErrorCode.CORPORATE_CONTRACT_INACTIVE,
          "Chỉ cấp và bàn giao tài khoản cho hợp đồng đang hiệu lực");
    }
  }

  private static void requireAdmin(Actor actor) {
    if (actor.role() != UserRole.ADMIN) {
      throw new BusinessException(
          CommonErrorCode.FORBIDDEN, "Không có quyền quản lý tài khoản doanh nghiệp");
    }
  }
}
