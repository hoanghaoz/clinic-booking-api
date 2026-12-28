package com.se100.clinic.doctor;

import com.se100.clinic.doctor.DoctorDtos.DoctorResponse;
import com.se100.clinic.shared.error.BusinessException;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Replaces a doctor's photo. Deliberately not transactional: the upload is a slow network call and
 * must not hold a database connection, so only the two {@link DoctorService} calls open one.
 */
@Service
class DoctorPhotoService {

  private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
  private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
  private static final byte[] RIFF = {'R', 'I', 'F', 'F'};
  private static final byte[] WEBP = {'W', 'E', 'B', 'P'};

  private final DoctorService doctorService;
  private final DoctorPhotoStorage storage;

  DoctorPhotoService(DoctorService doctorService, DoctorPhotoStorage storage) {
    this.doctorService = doctorService;
    this.storage = storage;
  }

  DoctorResponse upload(Long doctorId, byte[] image) {
    requireImage(image);
    UUID publicId = doctorService.publicIdOf(doctorId);
    String url = storage.upload("doctors/" + publicId, image);
    return doctorService.changePhoto(doctorId, url);
  }

  /** Looks at the file's first bytes: the declared content type comes from the client. */
  private static void requireImage(byte[] file) {
    boolean accepted =
        matches(file, 0, JPEG)
            || matches(file, 0, PNG)
            || (matches(file, 0, RIFF) && matches(file, 8, WEBP));
    if (!accepted) {
      throw new BusinessException(
          DoctorErrorCode.DOCTOR_PHOTO_INVALID, "Ảnh phải là tệp JPG, PNG hoặc WebP");
    }
  }

  private static boolean matches(byte[] file, int offset, byte[] signature) {
    int end = offset + signature.length;
    return file.length >= end && Arrays.equals(file, offset, end, signature, 0, signature.length);
  }
}
