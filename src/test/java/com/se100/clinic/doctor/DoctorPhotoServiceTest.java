package com.se100.clinic.doctor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.se100.clinic.doctor.DoctorDtos.DoctorResponse;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.NotFoundException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DoctorPhotoServiceTest {

  private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01};
  private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
  private static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};

  @Mock private DoctorService doctorService;
  @Mock private DoctorPhotoStorage storage;
  @InjectMocks private DoctorPhotoService photoService;

  @Test
  void upload_shouldStoreTheUrlOfEveryAcceptedFormat() {
    UUID publicId = UUID.randomUUID();
    DoctorResponse saved = org.mockito.Mockito.mock(DoctorResponse.class);
    when(doctorService.publicIdOf(3L)).thenReturn(publicId);
    when(doctorService.changePhoto(3L, "https://img/1")).thenReturn(saved);

    for (byte[] image : List.of(JPEG, PNG, WEBP)) {
      when(storage.upload("doctors/" + publicId, image)).thenReturn("https://img/1");

      assertThat(photoService.upload(3L, image)).isSameAs(saved);
    }
  }

  @Test
  void upload_whenNotAnAcceptedImage_shouldRejectBeforeUploading() {
    byte[] gif = {'G', 'I', 'F', '8', '9', 'a'};
    for (byte[] file : List.of(gif, new byte[0], new byte[] {'R', 'I', 'F', 'F'})) {
      assertThatThrownBy(() -> photoService.upload(3L, file))
          .isInstanceOf(BusinessException.class)
          .extracting(e -> ((BusinessException) e).getErrorCode())
          .isEqualTo(DoctorErrorCode.DOCTOR_PHOTO_INVALID);
    }
    verifyNoInteractions(storage, doctorService);
  }

  @Test
  void upload_whenDoctorMissing_shouldNotUpload() {
    when(doctorService.publicIdOf(9L))
        .thenThrow(new NotFoundException(DoctorErrorCode.DOCTOR_NOT_FOUND, "x"));

    assertThatThrownBy(() -> photoService.upload(9L, JPEG)).isInstanceOf(NotFoundException.class);

    verify(doctorService).publicIdOf(9L);
    verifyNoInteractions(storage);
  }
}
