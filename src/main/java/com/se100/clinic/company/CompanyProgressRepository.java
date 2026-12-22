package com.se100.clinic.company;

import com.se100.clinic.reporting.ReportFilter;
import java.math.BigDecimal;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class CompanyProgressRepository {
  private final NamedParameterJdbcTemplate jdbc;

  record Member(
      Long patientId,
      UUID publicId,
      String employeeCode,
      String fullName,
      boolean scheduled,
      Set<Long> appointments) {}

  List<Member> members(Long contractId) {
    return jdbc.query(
        """
        select p.id, p.public_id, p.full_name,
               string_agg(distinct m.employee_code, ', ' order by m.employee_code) as employee_code,
               coalesce(bool_or(a.status in ('HELD','CONFIRMED','CHECKED_IN','COMPLETED')), false) as scheduled,
               string_agg(distinct cast(a.id as text), ',') as appointment_ids
        from contract_members m
        join contract_packages cp on cp.id = m.contract_package_id
        join patients p on p.id = m.patient_id
        left join appointments a on a.contract_member_id = m.id
        where cp.contract_id = :id and m.status = 'ENROLLED'
        group by p.id, p.public_id, p.full_name
        order by employee_code, p.id limit 5001
        """,
        Map.of("id", contractId),
        (rs, n) -> {
          String ids = rs.getString("appointment_ids");
          Set<Long> appointments = new HashSet<>();
          if (ids != null) for (String id : ids.split(",")) appointments.add(Long.valueOf(id));
          return new Member(
              rs.getLong("id"),
              rs.getObject("public_id", UUID.class),
              rs.getString("employee_code"),
              rs.getString("full_name"),
              rs.getBoolean("scheduled"),
              appointments);
        });
  }

  BigDecimal value(Long contractId) {
    return jdbc.queryForObject(
        """
        select coalesce(sum(cp.agreed_price), 0) from contract_members m
        join contract_packages cp on cp.id = m.contract_package_id
        where cp.contract_id = :id and m.status = 'ENROLLED'
        """,
        Map.of("id", contractId),
        BigDecimal.class);
  }

  List<UUID> contracts(ReportFilter filters) {
    Map<String, Object> params = new HashMap<>();
    String where = " where 1=1";
    if (filters.companyId() != null) {
      where += " and c.public_id = :company";
      params.put("company", filters.companyId());
    }
    if (filters.contractId() != null) {
      where += " and cc.public_id = :contract";
      params.put("contract", filters.contractId());
    }
    return jdbc.queryForList(
        "select cc.public_id from corporate_contracts cc join companies c on c.id=cc.company_id"
            + where
            + " order by cc.code limit 5001",
        params,
        UUID.class);
  }
}
