package com.se100.clinic.doctor;

import com.cloudinary.Cloudinary;
import com.se100.clinic.shared.error.BusinessException;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Uploads doctor photos to Cloudinary. The connection URL holds the API secret, so neither it nor
 * an SDK error message is ever logged or returned.
 */
@Component
class DoctorPhotoStorage {

  private static final Logger log = LoggerFactory.getLogger(DoctorPhotoStorage.class);
  private static final int TIMEOUT_SECONDS = 20;

  private final @Nullable Cloudinary cloudinary;

  DoctorPhotoStorage(@Value("${app.cloudinary.url:}") String url) {
    this.cloudinary = connect(url.strip());
  }

  /**
   * Stores the image under {@code publicId}, replacing any earlier one.
   *
   * @return the HTTPS URL of the stored image; it changes on every upload, which busts caches
   */
  String upload(String publicId, byte[] image) {
    if (cloudinary == null) {
      throw new BusinessException(
          DoctorErrorCode.DOCTOR_PHOTO_UPLOAD_UNAVAILABLE, "Chức năng tải ảnh chưa được cấu hình");
    }
    try {
      // The SDK adds entries to this map, so it has to be mutable.
      Map<String, Object> options = new HashMap<>();
      options.put("public_id", publicId);
      options.put("overwrite", true);
      options.put("invalidate", true);
      options.put("resource_type", "image");
      Object url = cloudinary.uploader().upload(image, options).get("secure_url");
      if (url instanceof String secureUrl) {
        return secureUrl;
      }
      log.warn("Photo upload returned no secure_url");
    } catch (IOException | RuntimeException e) {
      log.warn("Photo upload failed: {}", e.getClass().getSimpleName());
    }
    throw new BusinessException(
        DoctorErrorCode.DOCTOR_PHOTO_UPLOAD_FAILED,
        "Tải ảnh lên không thành công, vui lòng thử lại");
  }

  /** A missing or malformed URL only turns uploading off; the application still starts. */
  private static @Nullable Cloudinary connect(String url) {
    if (url.isEmpty()) {
      return null;
    }
    if (url.startsWith("cloudinary://")) {
      try {
        Cloudinary client = new Cloudinary(url);
        client.config.timeout = TIMEOUT_SECONDS;
        return client;
      } catch (RuntimeException e) {
        // Fall through to the warning below.
      }
    }
    log.warn("CLOUDINARY_URL is malformed; photo upload is disabled");
    return null;
  }
}
