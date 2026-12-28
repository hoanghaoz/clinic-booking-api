package com.se100.clinic.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AvatarServiceTest {

  private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01};
  private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
  private static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};

  @Mock private UserRepository users;
  @Mock private AvatarStorage storage;
  @InjectMocks private AvatarService avatars;

  private static User user(long id, String avatarUrl) {
    User user = new User();
    user.setId(id);
    user.setAvatarUrl(avatarUrl);
    return user;
  }

  private static void assertFailsWith(ErrorCode expected, ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOf(BusinessException.class)
        .extracting(e -> ((BusinessException) e).getErrorCode())
        .isEqualTo(expected);
  }

  @Test
  void upload_shouldStoreTheUrlOfEveryAcceptedFormat() {
    User user = user(7, null);
    when(users.findById(7L)).thenReturn(Optional.of(user));

    for (byte[] image : List.of(JPEG, PNG, WEBP)) {
      when(storage.upload("avatars/" + user.getPublicId(), image)).thenReturn("https://img/1");

      assertThat(avatars.upload(7L, image)).isEqualTo("https://img/1");
    }
    verify(users, org.mockito.Mockito.times(3)).updateAvatarUrl(7L, "https://img/1");
  }

  @Test
  void upload_whenNotAnAcceptedImage_shouldRejectBeforeUploading() {
    byte[] gif = {'G', 'I', 'F', '8', '9', 'a'};
    for (byte[] file : List.of(gif, new byte[0], new byte[] {'R', 'I', 'F', 'F'})) {
      assertFailsWith(AuthErrorCode.PHOTO_INVALID, () -> avatars.upload(7L, file));
    }
    verifyNoInteractions(storage, users);
  }

  @Test
  void upload_whenAccountMissing_shouldNotUpload() {
    when(users.findById(7L)).thenReturn(Optional.empty());

    assertFailsWith(AuthErrorCode.ACCOUNT_NOT_FOUND, () -> avatars.upload(7L, JPEG));
    verifyNoInteractions(storage);
  }

  @Test
  void upload_whenTheImageHostFails_shouldKeepTheOldPhoto() {
    when(users.findById(7L)).thenReturn(Optional.of(user(7, "https://img/old")));
    when(storage.upload(any(), any()))
        .thenThrow(new BusinessException(AuthErrorCode.PHOTO_UPLOAD_FAILED, "x"));

    assertFailsWith(AuthErrorCode.PHOTO_UPLOAD_FAILED, () -> avatars.upload(7L, JPEG));
    verify(users, never()).updateAvatarUrl(any(), any());
  }

  @Test
  void urls_shouldOnlyContainAccountsThatHaveAPhoto() {
    when(users.findAllById(List.of(1L, 2L)))
        .thenReturn(List.of(user(1, "https://img/1"), user(2, null)));
    when(users.findById(2L)).thenReturn(Optional.of(user(2, null)));

    assertThat(avatars.urlsOf(List.of(1L, 2L))).isEqualTo(Map.of(1L, "https://img/1"));
    assertThat(avatars.urlOf(2L)).isEmpty();
  }
}
