package com.se100.clinic.doctor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.se100.clinic.auth.AvatarService;
import com.se100.clinic.doctor.DoctorDtos.DoctorResponse;
import com.se100.clinic.shared.error.NotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DoctorPhotoServiceTest {

  private static final byte[] IMAGE = {1, 2, 3};

  @Mock private DoctorService doctorService;
  @Mock private AvatarService avatars;
  @InjectMocks private DoctorPhotoService photoService;

  @Test
  void upload_shouldReplaceTheDoctorsAccountPhoto_thenReturnTheFreshProfile() {
    DoctorResponse fresh = mock(DoctorResponse.class);
    when(doctorService.userIdOf(3L)).thenReturn(9L);
    when(doctorService.getById(3L)).thenReturn(fresh);

    assertThat(photoService.upload(3L, IMAGE)).isSameAs(fresh);

    var order = inOrder(avatars, doctorService);
    order.verify(avatars).upload(9L, IMAGE);
    order.verify(doctorService).getById(3L);
  }

  @Test
  void upload_whenDoctorMissing_shouldNotUpload() {
    when(doctorService.userIdOf(9L))
        .thenThrow(new NotFoundException(DoctorErrorCode.DOCTOR_NOT_FOUND, "x"));

    assertThatThrownBy(() -> photoService.upload(9L, IMAGE)).isInstanceOf(NotFoundException.class);

    verifyNoInteractions(avatars);
  }
}
