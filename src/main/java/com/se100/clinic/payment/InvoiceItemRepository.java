package com.se100.clinic.payment;

import org.springframework.data.jpa.repository.JpaRepository;

interface InvoiceItemRepository extends JpaRepository<InvoiceItem, Long> {

  boolean existsByChargeKey(String chargeKey);
}
