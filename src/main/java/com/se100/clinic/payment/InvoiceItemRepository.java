package com.se100.clinic.payment;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface InvoiceItemRepository extends JpaRepository<InvoiceItem, Long> {

  boolean existsByChargeKey(String chargeKey);

  /** Every line of every invoice of an appointment, oldest first. */
  @Query(
      """
      select i from InvoiceItem i join fetch i.invoice v
      where v.appointmentId = :appointmentId
      order by i.id
      """)
  List<InvoiceItem> findAllOfAppointment(Long appointmentId);
}
