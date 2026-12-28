package com.se100.clinic.doctor;

import com.se100.clinic.auth.AvatarService;
import com.se100.clinic.doctor.DoctorDtos.DoctorResponse;
import org.springframework.stereotype.Service;

/**
 * Lets an admin replace a doctor's photo, which is the photo of the doctor's account. Not
 * transactional for the same reason as {@link AvatarService#upload}.
 */
@Service
class DoctorPhotoService {

  private final DoctorService doctorService;
  private final AvatarService avatars;

  DoctorPhotoService(DoctorService doctorService, AvatarService avatars) {
    this.doctorService = doctorService;
    this.avatars = avatars;
  }

  DoctorResponse upload(Long doctorId, byte[] image) {
    avatars.upload(doctorService.userIdOf(doctorId), image);
    return doctorService.getById(doctorId);
  }
}
